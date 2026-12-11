"""Van GPS-positie naar weg, rijbaan en hectometrering."""

from __future__ import annotations

import math
from collections import defaultdict
from dataclasses import dataclass, replace
from typing import Any

from . import geo
from .jams import TrafficJam
from .model import Carriageway, ClosedLane, LocationTable, PositionedSite
from .roads import RoadLine


@dataclass(frozen=True)
class RoadPosition:
    """Waar je rijdt. `distance_to_road_meters` is een ruwe betrouwbaarheidsmaat."""

    road: str
    carriageway: Carriageway
    kilometer: float
    distance_to_road_meters: float

    def with_carriageway(self, carriageway: Carriageway) -> RoadPosition:
        return replace(self, carriageway=carriageway)


_GRID_DEGREES = 0.02
#: Gat tussen twee opeenvolgende snelweglussen (MONIBAS) dat nog één lijnstuk is.
_DENSE_MAX_GAP_KM = 2.0
#: Op N-wegen liggen meetpunten van andere bronnen 2-7 km uit elkaar (N9: 75,4 → 77,7 → 80,1 → 82,3 → 87,8).
#: Rijkswegen hebben de NWB-geometrie (roads.py); dit is voor provinciale wegen.
_SPARSE_MAX_GAP_KM = 8.0
#: Extra ruimte naast een lang lijnstuk, waar de koorde van een bocht afsnijdt: per km boven de eerste.
_SLACK_METERS_PER_KM = 50.0
_MAX_SLACK_METERS = 300.0
#: Een lang lijnstuk telt alleen als je er ongeveer langs rijdt, zodat een kruisende weg niet wint.
_SPARSE_MAX_HEADING_DEGREES = 45.0
#: Wijkt je rijrichting meer dan dit af van de weglijn, dan telt elke graad als 2 m extra afstand.
_HEADING_FREE_DEGREES = 30.0
_HEADING_PENALTY_METERS_PER_DEGREE = 2.0
#: Voorsprong van de weg waar je al op zat: bij knooppunten liggen twee wegen soms op een paar meter.
_CURRENT_ROAD_BONUS_METERS = 30.0


def _line_source(site_id: str) -> str:
    """Welke meetpunten samen een weglijn vormen.

    De snelweglussen (MONIBAS) hebben een eigen, dichte kilometrering uit hun id. De andere bronnen
    (`GEO0B_R…`, `GEO0K_K…`, provincies) halen weg en kilometer uit de tabelnaam, dus de
    hectometrering, en vormen samen één lijn: per bron apart is er op een N-weg vaak maar één punt.
    """
    return "monibas" if "_MONIBAS_" in site_id else "overig"


@dataclass(frozen=True, slots=True)
class _Segment:
    """Een lijnstuk van a (lage kilometer) naar b (hoge kilometer)."""

    road: str
    carriageway: Carriageway
    lat_a: float
    lon_a: float
    km_a: float
    lat_b: float
    lon_b: float
    km_b: float
    #: Kompasrichting van a naar b, dus van oplopende kilometer.
    bearing: float
    length_meters: float

    @staticmethod
    def between(
        road: str, carriageway: Carriageway, a: tuple[float, float, float], b: tuple[float, float, float]
    ) -> _Segment | None:
        if b[2] < a[2]:
            a, b = b, a
        length = geo.distance_meters(a[0], a[1], b[0], b[1])
        if length < 1.0:
            return None
        bearing = geo.bearing_degrees(a[0], a[1], b[0], b[1])
        return _Segment(road, carriageway, *a, *b, bearing, length)

    @property
    def sparse(self) -> bool:
        return self.km_b - self.km_a > _DENSE_MAX_GAP_KM

    @property
    def slack_meters(self) -> float:
        extra_km = max(self.length_meters / 1000.0 - 1.0, 0.0)
        return min(extra_km * _SLACK_METERS_PER_KM, _MAX_SLACK_METERS) if self.sparse else 0.0


@dataclass(frozen=True)
class _Match:
    road: str
    carriageway: Carriageway
    kilometer: float
    distance_meters: float
    cost: float
    #: Richting van oplopende kilometer, als die er betrouwbaar uit volgt.
    km_increasing_bearing: float | None


class RoadMatcher:
    """Koppelt een GPS-positie aan de weg met de dichtstbijzijnde weglijn.

    De weglijn bestaat uit lijnstukken tussen opeenvolgende meetpunten van één weg, rijbaan en bron.
    Alleen hoofdrijbaanpunten tellen: punten zonder rijbaan liggen op toe-, af- en verbindingswegen,
    en een lijn erdoorheen zigzagt van de ene boog naar de andere (bij Holendrecht lag zo'n lijn
    precies over de A9 heen). Een weg die alleen zulke punten heeft (veel provinciale N-wegen), krijgt
    ze wel.

    Welke weg wint: de kleinste afstand, met een straf als je rijrichting dwars op de weglijn staat en
    een voorsprong voor `current_road`, de weg uit het vorige antwoord. Dat houdt je bij een
    knooppunt op één weg in plaats van elke aanvraag te wisselen.

    :param max_distance_to_road_meters: hoe ver je hooguit van de weglijn mag zijn; houdt parallelwegen
        en kruisende wegen buiten. Naast een lang lijnstuk op een N-weg komt er wat bij (koorde van een
        bocht).

    De lijnstukken staan één keer in een rooster van 0,02°, zodat een aanvraag alleen de lijnen in de
    buurt langsloopt.
    """

    def __init__(
        self,
        table: LocationTable,
        max_distance_to_road_meters: float = 100.0,
        network: list[RoadLine] | None = None,
    ):
        self.max_distance_to_road_meters = max_distance_to_road_meters
        self._segments: dict[tuple[int, int], list[_Segment]] = defaultdict(list)
        self._points: dict[tuple[int, int], list[PositionedSite]] = defaultdict(list)
        by_road: dict[str, list[PositionedSite]] = defaultdict(list)
        for site in table.positioned:
            by_road[site.road].append(site)
        covered = self._add_network(network or [], set(by_road))
        for road, sites in by_road.items():
            if road in covered:
                continue
            main = [s for s in sites if s.carriageway != Carriageway.UNKNOWN]
            usable = main or sites
            lines: dict[tuple[Carriageway, str], list[PositionedSite]] = defaultdict(list)
            for site in usable:
                lines[(site.carriageway, _line_source(site.site_id))].append(site)
            on_a_line: set[int] = set()
            for (carriageway, source), line in lines.items():
                max_gap = _DENSE_MAX_GAP_KM if source == "monibas" else _SPARSE_MAX_GAP_KM
                line.sort(key=lambda s: s.kilometer)
                for a, b in zip(line, line[1:], strict=False):
                    if not 0.05 <= b.kilometer - a.kilometer <= max_gap:
                        continue
                    segment = _Segment.between(
                        road,
                        carriageway,
                        (a.latitude, a.longitude, a.kilometer),
                        (b.latitude, b.longitude, b.kilometer),
                    )
                    if segment is not None:
                        self._add_segment(segment)
                        on_a_line.update((id(a), id(b)))
            # Een los punt alleen waar geen lijn is: een lijnstuk weet ook de rijrichting.
            for site in usable:
                if id(site) not in on_a_line:
                    self._points[self._cell(site.latitude, site.longitude)].append(site)

    def _add_network(self, network: list[RoadLine], table_roads: set[str]) -> set[str]:
        """De NWB-hoofdrijbanen, onder de wegnaam die de configuratietabel gebruikt.

        De tabel noemt de N9 "A9" (één wegnummer, doorlopende hectometrering); borden en meetpunten
        vinden we alleen onder die naam terug. Heeft de tabel meer namen voor één nummer (A18 en N18),
        dan geldt de naam uit het NWB. Geeft de wegen terug die nu een NWB-weglijn hebben.
        """
        names_by_number: dict[str, set[str]] = defaultdict(set)
        for road in table_roads:
            digits = "".join(ch for ch in road if ch.isdigit()).lstrip("0")
            if digits:
                names_by_number[digits].add(road)
        covered = set()
        for line in network:
            known = names_by_number.get(line.number, set())
            road = line.name if line.name in known or len(known) != 1 else next(iter(known))
            covered.add(road)
            for a, b in zip(line.points, line.points[1:], strict=False):
                self._add_segment(_Segment.between(road, line.carriageway, a, b))
        return covered

    @staticmethod
    def _cell(latitude: float, longitude: float) -> tuple[int, int]:
        return math.floor(latitude / _GRID_DEGREES), math.floor(longitude / _GRID_DEGREES)

    def _add_segment(self, segment: _Segment | None) -> None:
        if segment is None:
            return
        i0, j0 = self._cell(min(segment.lat_a, segment.lat_b), min(segment.lon_a, segment.lon_b))
        i1, j1 = self._cell(max(segment.lat_a, segment.lat_b), max(segment.lon_a, segment.lon_b))
        for i in range(i0, i1 + 1):
            for j in range(j0, j1 + 1):
                self._segments[(i, j)].append(segment)

    def _near(self, grid: dict, latitude: float, longitude: float) -> list:
        """Alles in de eigen cel en de cellen eromheen (een cel is ≥ 1,3 km, de zoekafstand < 400 m)."""
        ci, cj = self._cell(latitude, longitude)
        seen: dict[int, Any] = {}
        for i in (ci - 1, ci, ci + 1):
            for j in (cj - 1, cj, cj + 1):
                for item in grid.get((i, j), ()):
                    seen.setdefault(id(item), item)
        return list(seen.values())

    def match(
        self,
        latitude: float,
        longitude: float,
        bearing_degrees: float | None = None,
        current_road: str | None = None,
    ) -> RoadPosition | None:
        """:param bearing_degrees: kompasrichting waarin het toestel beweegt; None als onbekend.
        :param current_road: de weg waar je volgens het vorige antwoord op zat.
        """
        best: _Match | None = None
        for candidate in self._segment_matches(latitude, longitude, bearing_degrees, current_road):
            if best is None or candidate.cost < best.cost:
                best = candidate
        for candidate in self._point_matches(latitude, longitude, current_road):
            if best is None or candidate.cost < best.cost:
                best = candidate
        if best is None:
            return None
        carriageway = best.carriageway
        if bearing_degrees is not None and best.km_increasing_bearing is not None:
            within = geo.angle_difference(bearing_degrees, best.km_increasing_bearing) <= 90.0
            carriageway = Carriageway.RIGHT if within else Carriageway.LEFT
        return RoadPosition(best.road, carriageway, best.kilometer, best.distance_meters)

    def _segment_matches(
        self, latitude: float, longitude: float, bearing: float | None, current_road: str | None
    ) -> list[_Match]:
        meters_per_degree_lon = geo.METERS_PER_DEGREE_LAT * math.cos(math.radians(latitude))
        reach = (self.max_distance_to_road_meters + _MAX_SLACK_METERS) / geo.METERS_PER_DEGREE_LAT
        reach_lon = reach * geo.METERS_PER_DEGREE_LAT / meters_per_degree_lon
        result = []
        for s in self._near(self._segments, latitude, longitude):
            if (
                latitude < min(s.lat_a, s.lat_b) - reach
                or latitude > max(s.lat_a, s.lat_b) + reach
                or longitude < min(s.lon_a, s.lon_b) - reach_lon
                or longitude > max(s.lon_a, s.lon_b) + reach_lon
            ):
                continue
            bx = (s.lon_b - s.lon_a) * meters_per_degree_lon
            by = (s.lat_b - s.lat_a) * geo.METERS_PER_DEGREE_LAT
            px = (longitude - s.lon_a) * meters_per_degree_lon
            py = (latitude - s.lat_a) * geo.METERS_PER_DEGREE_LAT
            t = min(max((px * bx + py * by) / (bx * bx + by * by), 0.0), 1.0)
            distance = math.hypot(px - t * bx, py - t * by)
            slack = s.slack_meters
            if distance > self.max_distance_to_road_meters + slack:
                continue
            # De ruimte naast een lang lijnstuk maakt het alleen geldig, niet aantrekkelijker.
            cost = distance
            if bearing is not None:
                off_axis = geo.angle_difference(bearing, s.bearing)
                off_axis = min(off_axis, 180.0 - off_axis)
                if s.sparse and off_axis > _SPARSE_MAX_HEADING_DEGREES:
                    continue
                cost += max(off_axis - _HEADING_FREE_DEGREES, 0.0) * _HEADING_PENALTY_METERS_PER_DEGREE
            if current_road is not None and s.road.upper() == current_road.upper():
                cost -= _CURRENT_ROAD_BONUS_METERS
            kilometer = s.km_a + t * (s.km_b - s.km_a)
            # Zonder oplopende kilometer of op een paar meter lijn geen betrouwbare richting.
            km_bearing = s.bearing if s.length_meters >= 20.0 and s.km_b - s.km_a > 0.005 else None
            result.append(_Match(s.road, s.carriageway, kilometer, distance, cost, km_bearing))
        return result

    def _point_matches(self, latitude: float, longitude: float, current_road: str | None) -> list[_Match]:
        """Losse meetpunten, voor waar geen lijnstuk is (een weg met één meetpunt in de buurt)."""
        result = []
        for site in self._near(self._points, latitude, longitude):
            distance = geo.distance_meters(latitude, longitude, site.latitude, site.longitude)
            if distance > self.max_distance_to_road_meters:
                continue
            cost = distance
            if current_road is not None and site.road.upper() == current_road.upper():
                cost -= _CURRENT_ROAD_BONUS_METERS
            result.append(_Match(site.road, site.carriageway, site.kilometer, distance, cost, None))
        return result


class DirectionTracker:
    """Rijrichting uit het verloop van de hectometrering: oplopend = rechts, aflopend = links.

    Betrouwbaarder dan het kompas, dat in bochten en bij lage snelheid alle kanten op wijst. De server
    is stateless: de client stuurt de toestand (`road`, `anchor_km`, `direction`) bij elke aanvraag
    mee en krijgt de nieuwe terug.
    """

    MAX_JUMP_KM = 10.0

    def __init__(
        self,
        min_km_change: float = 0.3,
        road: str | None = None,
        anchor_km: float = 0.0,
        direction: Carriageway = Carriageway.UNKNOWN,
    ):
        self.min_km_change = min_km_change
        self.road = road
        self.anchor_km = anchor_km
        self.direction = direction

    def update(self, position: RoadPosition) -> Carriageway:
        # Een korte onderbreking (tunnel, een stuk N-weg zonder meetpunt) houdt de toestand vast; een
        # sprong van meer dan MAX_JUMP_KM is een nieuwe rit.
        if position.road != self.road or abs(position.kilometer - self.anchor_km) > self.MAX_JUMP_KM:
            self.road = position.road
            self.anchor_km = position.kilometer
            self.direction = Carriageway.UNKNOWN
            return self.direction
        delta = position.kilometer - self.anchor_km
        if abs(delta) >= self.min_km_change:
            self.direction = Carriageway.RIGHT if delta > 0 else Carriageway.LEFT
            self.anchor_km = position.kilometer
        return self.direction

    def reset(self) -> None:
        self.road = None
        self.direction = Carriageway.UNKNOWN


@dataclass(frozen=True)
class AheadClosure:
    closure: ClosedLane
    distance_km: float


@dataclass(frozen=True)
class AheadJam:
    jam: TrafficJam
    distance_km: float

    @property
    def is_already_in_jam(self) -> bool:
        return self.distance_km <= 0.0


class AheadFinder:
    """Afsluitingen en files vóór een positie; bij onbekende rijrichting beide kanten op."""

    def __init__(self, lookahead_km: float = 10.0):
        self.lookahead_km = lookahead_km

    def closures_ahead(self, position: RoadPosition, closures: list[ClosedLane]) -> list[AheadClosure]:
        result = []
        for c in closures:
            if (c.location.road or "").upper() != position.road.upper():
                continue
            if not _matches(c.location.carriageway, position.carriageway) or c.location.kilometer is None:
                continue
            distance = self._signed_distance(position, c.location.kilometer)
            if distance is not None:
                result.append(AheadClosure(c, distance))
        return sorted(result, key=lambda a: a.distance_km)

    def jams_ahead(self, position: RoadPosition, jams: list[TrafficJam]) -> list[AheadJam]:
        result = []
        for jam in jams:
            if jam.road.upper() != position.road.upper() or not _matches(
                jam.carriageway, position.carriageway
            ):
                continue
            if jam.km_from <= position.kilometer <= jam.km_to:
                result.append(AheadJam(jam, 0.0))
                continue
            near_edge = jam.km_to if position.carriageway == Carriageway.LEFT else jam.km_from
            distance = self._signed_distance(position, near_edge)
            if distance is not None:
                result.append(AheadJam(jam, distance))
        return sorted(result, key=lambda a: a.distance_km)

    def _signed_distance(self, position: RoadPosition, kilometer: float) -> float | None:
        if position.carriageway == Carriageway.RIGHT:
            delta = kilometer - position.kilometer
        elif position.carriageway == Carriageway.LEFT:
            delta = position.kilometer - kilometer
        else:
            d = abs(kilometer - position.kilometer)
            return d if d <= self.lookahead_km else None
        return delta if 0.0 <= delta <= self.lookahead_km else None


def _matches(candidate: Carriageway, own: Carriageway) -> bool:
    return candidate == Carriageway.UNKNOWN or own == Carriageway.UNKNOWN or candidate == own
