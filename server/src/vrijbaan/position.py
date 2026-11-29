"""Van GPS-positie naar weg, rijbaan en hectometrering."""

from __future__ import annotations

import math
from collections import defaultdict
from dataclasses import dataclass, replace

from . import geo
from .jams import TrafficJam
from .model import Carriageway, ClosedLane, LocationTable, PositionedSite


@dataclass(frozen=True)
class RoadPosition:
    """Waar je rijdt. `distance_to_road_meters` is een ruwe betrouwbaarheidsmaat."""

    road: str
    carriageway: Carriageway
    kilometer: float
    distance_to_road_meters: float

    def with_carriageway(self, carriageway: Carriageway) -> RoadPosition:
        return replace(self, carriageway=carriageway)


@dataclass(frozen=True)
class _Candidate:
    site: PositionedSite
    distance_meters: float


_MAIN_CARRIAGEWAY_PREFERENCE_METERS = 75.0
_GRID_DEGREES = 0.02


def _source_of(site_id: str) -> str:
    """De bron van een meetpunt (bijv. `RWS01_MONIBAS`); meetpunten uit één bron delen hun kilometrering."""
    parts = site_id.split("_")
    return "" if len(parts) < 3 else f"{parts[0]}_{parts[1]}"


class RoadMatcher:
    """Koppelt een GPS-positie aan de weg met de dichtstbijzijnde weglijn.

    :param max_distance_meters: zoekstraal voor meetpunten (lussen staan tot ruim 1 km uit elkaar).
    :param max_distance_to_road_meters: hoe ver je hooguit van de weglijn mag zijn; houdt parallelwegen
        en kruisende wegen buiten.

    Anders dan op de telefoon wordt de tabel hier één keer in een rooster van 0,02° gezet, zodat een
    aanvraag alleen de meetpunten in de buurt langsloopt in plaats van alle ruim 100.000.
    """

    def __init__(
        self,
        table: LocationTable,
        max_distance_meters: float = 2_000.0,
        max_distance_to_road_meters: float = 100.0,
    ):
        self.max_distance_meters = max_distance_meters
        self.max_distance_to_road_meters = max_distance_to_road_meters
        self._grid: dict[tuple[int, int], list[PositionedSite]] = defaultdict(list)
        for site in table.positioned:
            self._grid[self._cell(site.latitude, site.longitude)].append(site)

    @staticmethod
    def _cell(latitude: float, longitude: float) -> tuple[int, int]:
        return math.floor(latitude / _GRID_DEGREES), math.floor(longitude / _GRID_DEGREES)

    def match(
        self, latitude: float, longitude: float, bearing_degrees: float | None = None
    ) -> RoadPosition | None:
        """:param bearing_degrees: kompasrichting waarin het toestel beweegt; None als onbekend."""
        candidates = self._candidates_near(latitude, longitude)
        best = None
        for road in dict.fromkeys(c.site.road for c in candidates):
            on_road = [c for c in candidates if c.site.road == road]
            nearest_any = min(on_road, key=lambda c: c.distance_meters)
            # Meetpunten zonder bekende rijbaan liggen vaak op toe- en afritten met een eigen
            # kilometrering; een hoofdrijbaanpunt dat bijna even dichtbij ligt, is een betere referentie.
            main = [c for c in on_road if c.site.carriageway != Carriageway.UNKNOWN]
            nearest = nearest_any
            if main:
                closest_main = min(main, key=lambda c: c.distance_meters)
                if (
                    closest_main.distance_meters
                    <= nearest_any.distance_meters + _MAIN_CARRIAGEWAY_PREFERENCE_METERS
                ):
                    nearest = closest_main
            pool = main if len(main) >= 2 else on_road
            kilometer, distance = self._project_on_road(latitude, longitude, nearest, on_road)
            if best is None or distance < best[4]:
                best = (road, nearest, pool, kilometer, distance)
        if best is None:
            return None
        road, nearest, pool, kilometer, distance = best
        if distance > self.max_distance_to_road_meters:
            return None
        return RoadPosition(road, self._carriageway_for(pool, nearest, bearing_degrees), kilometer, distance)

    def _candidates_near(self, latitude: float, longitude: float) -> list[_Candidate]:
        lat_delta = self.max_distance_meters / geo.METERS_PER_DEGREE_LAT
        lon_delta = lat_delta / max(math.cos(math.radians(latitude)), 0.1)
        lat_lo, lon_lo = self._cell(latitude - lat_delta, longitude - lon_delta)
        lat_hi, lon_hi = self._cell(latitude + lat_delta, longitude + lon_delta)
        result = []
        for i in range(lat_lo, lat_hi + 1):
            for j in range(lon_lo, lon_hi + 1):
                for site in self._grid.get((i, j), ()):
                    if (
                        abs(site.latitude - latitude) > lat_delta
                        or abs(site.longitude - longitude) > lon_delta
                    ):
                        continue
                    d = geo.distance_meters(latitude, longitude, site.latitude, site.longitude)
                    if d <= self.max_distance_meters:
                        result.append(_Candidate(site, d))
        return result

    @staticmethod
    def _project_on_road(
        latitude: float, longitude: float, nearest: _Candidate, on_road: list[_Candidate]
    ) -> tuple[float, float]:
        """Projecteert op de lijnstukken tussen opeenvolgende meetpunten van dezelfde bron en rijbaan.

        Levert de geïnterpoleerde kilometer en de afstand tot de weg.
        """
        meters_per_degree_lon = geo.METERS_PER_DEGREE_LAT * math.cos(math.radians(latitude))
        lines: dict[tuple[str, Carriageway], list[_Candidate]] = defaultdict(list)
        for c in on_road:
            lines[(_source_of(c.site.site_id), c.site.carriageway)].append(c)
        best_km, best_distance = nearest.site.kilometer, nearest.distance_meters
        for line in lines.values():
            line.sort(key=lambda c: c.site.kilometer)
            for a, b in zip(line, line[1:], strict=False):
                if not 0.05 <= b.site.kilometer - a.site.kilometer <= 2.0:
                    continue
                bx = (b.site.longitude - a.site.longitude) * meters_per_degree_lon
                by = (b.site.latitude - a.site.latitude) * geo.METERS_PER_DEGREE_LAT
                px = (longitude - a.site.longitude) * meters_per_degree_lon
                py = (latitude - a.site.latitude) * geo.METERS_PER_DEGREE_LAT
                length_squared = bx * bx + by * by
                if length_squared < 1.0:
                    continue
                t = min(max((px * bx + py * by) / length_squared, 0.0), 1.0)
                distance = math.hypot(px - t * bx, py - t * by)
                if distance < best_distance:
                    best_km = a.site.kilometer + t * (b.site.kilometer - a.site.kilometer)
                    best_distance = distance
        return best_km, best_distance

    @staticmethod
    def _carriageway_for(pool: list[_Candidate], nearest: _Candidate, bearing: float | None) -> Carriageway:
        if bearing is None:
            return nearest.site.carriageway
        ordered = sorted(pool, key=lambda c: c.site.kilometer)
        low, high = ordered[0].site, ordered[-1].site
        # Te weinig spreiding om een betrouwbare richting uit af te leiden.
        if high.kilometer - low.kilometer < 0.2:
            return nearest.site.carriageway
        if geo.distance_meters(low.latitude, low.longitude, high.latitude, high.longitude) < 100.0:
            return nearest.site.carriageway
        km_increasing = geo.bearing_degrees(low.latitude, low.longitude, high.latitude, high.longitude)
        return Carriageway.RIGHT if geo.angle_difference(bearing, km_increasing) <= 90.0 else Carriageway.LEFT


class DirectionTracker:
    """Rijrichting uit het verloop van de hectometrering: oplopend = rechts, aflopend = links.

    Betrouwbaarder dan het kompas, dat in bochten en bij lage snelheid alle kanten op wijst. De server
    is stateless: de client stuurt de toestand (`road`, `anchor_km`, `direction`) bij elke aanvraag
    mee en krijgt de nieuwe terug.
    """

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
        if position.road != self.road:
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
