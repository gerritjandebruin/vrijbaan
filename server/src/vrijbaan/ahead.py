"""De lijst "wat komt er aan": portalen en langzame wegvakken vóór je, op je eigen rijbaan."""

from __future__ import annotations

import math
from collections.abc import Callable, Iterable
from dataclasses import dataclass, replace
from enum import StrEnum

from .incidents import PRIORITY, STANDALONE, IncidentKind, RoadIncident
from .model import CLOSURE_ASPECTS, Carriageway, LocationTable, MatrixSignal, SignalAspect, SpeedMeasurement
from .position import RoadPosition


@dataclass(frozen=True)
class RoadSpeed:
    """Een meetpunt met bruikbare snelheid, al gekoppeld aan weg, rijbaan en km."""

    road: str
    carriageway: Carriageway
    kilometer: float
    speed_kmh: float
    # (strook, km/u), 1 = linkerstrook; leeg als de tabel de stroken niet kent.
    lane_speeds: tuple[tuple[int, float], ...] = ()


def resolve_road_speeds(measurements: list[SpeedMeasurement], table: LocationTable) -> list[RoadSpeed]:
    """Koppelt metingen aan locaties; zonder snelheid, locatie of verkeer vallen ze af."""
    result = []
    for m in measurements:
        if m.average_speed_kmh is None or m.flow_vehicles_per_hour == 0:
            continue
        location = table.resolve(m.site_id)
        if location is not None:
            result.append(
                RoadSpeed(
                    location.road,
                    location.carriageway,
                    location.kilometer,
                    m.average_speed_kmh,
                    m.lane_speeds(table.get(m.site_id)),
                )
            )
    return result


@dataclass(frozen=True)
class LaneSign:
    """Wat één bord boven één strook toont. Strook 1 is de linkerstrook."""

    lane: int | None
    aspect: SignalAspect
    speed_limit_kmh: int | None


class SpeedLevel(StrEnum):
    FREE = "free"
    SLOW = "slow"
    JAM = "jam"


@dataclass(frozen=True)
class GantryAhead:
    """Een portaal, of een reeks opeenvolgende portalen die hetzelfde tonen."""

    distance_km: float
    until_distance_km: float
    gantry_count: int
    lanes: tuple[LaneSign, ...]
    #: Waarom er een strook dicht is (ongeval, werkzaamheden), als NDW dat meldt.
    cause: IncidentKind | None = None

    @property
    def has_closure(self) -> bool:
        return any(lane.aspect in CLOSURE_ASPECTS for lane in self.lanes)

    @property
    def speed_limit_kmh(self) -> int | None:
        limits = [lane.speed_limit_kmh for lane in self.lanes if lane.speed_limit_kmh is not None]
        return min(limits) if limits else None

    def is_blank(self) -> bool:
        return all(lane.aspect in (SignalAspect.BLANK, SignalAspect.UNKNOWN) for lane in self.lanes)

    def shown(self) -> tuple[LaneSign, ...]:
        """Wat het portaal laat zien zonder lege borden (een extra lege strook bij een op- of afrit)."""
        return tuple(lane for lane in self.lanes if lane.aspect != SignalAspect.BLANK)


@dataclass(frozen=True)
class SlowStretch:
    """Een wegvak vóór je waar het verkeer langzaam rijdt of stilstaat."""

    distance_km: float
    until_distance_km: float
    average_speed_kmh: float
    min_speed_kmh: float
    level: SpeedLevel
    # Gemiddelde per rijstrook over het wegvak, (strook, km/u); leeg als de stroken onbekend zijn.
    lane_speeds: tuple[tuple[int, float], ...] = ()
    #: Waarom het hier vaststaat, als NDW een incident of werk in uitvoering meldt.
    cause: IncidentKind | None = None
    #: Hoeveel langer je erover doet dan met [REFERENCE_SPEED_KMH], vanaf je positie.
    delay_minutes: float = 0.0

    @property
    def length_km(self) -> float:
        return self.until_distance_km - self.distance_km

    @property
    def is_here(self) -> bool:
        return self.distance_km <= 0.0


@dataclass(frozen=True)
class IncidentAhead:
    """Een ongeval, pechgeval of voorwerp vóór je dat (nog) geen file of afsluiting verklaart."""

    distance_km: float
    until_distance_km: float
    kind: IncidentKind


AheadItem = GantryAhead | SlowStretch

#: Een incident tot zo ver voorbij het eind van een file is de oorzaak: de kop van de file staat
#: ervóór, en meetlussen en meldingen liggen niet op dezelfde meter.
CAUSE_BEYOND_STRETCH_KM = 1.0
CAUSE_BEFORE_STRETCH_KM = 0.3
#: Een rood kruis staat vóór de plek waar de strook dicht is, tot een paar km ervoor.
CAUSE_BEYOND_CLOSURE_KM = 2.0
#: Waarmee de vertraging vergeleken wordt als de maximumsnelheid van het verkeersbord niet bekend is: de
#: maximumsnelheid overdag op de meeste snelwegen.
REFERENCE_SPEED_KMH = 100.0
#: Onder deze snelheid rekent de reistijd met deze snelheid: één stilstaande lus is geen uur vertraging.
MIN_SPEED_KMH = 5.0


def delay_minutes(points: list[tuple[float, float]], references: list[float | None] | None = None) -> float:
    """Extra reistijd over een reeks (afstand km, km/u) vanaf je positie (afstand 0).

    Tussen twee meetpunten geldt het gemiddelde van beide; een stuk achter je telt niet. `references`
    geeft per stuk (tussen punt i en i+1) de maximumsnelheid; zonder, of bij None, [REFERENCE_SPEED_KMH].
    """
    total = 0.0
    for n, ((d1, v1), (d2, v2)) in enumerate(zip(points, points[1:], strict=False)):
        start, end = max(d1, 0.0), d2
        if end <= start:
            continue
        reference = (references[n] if references else None) or REFERENCE_SPEED_KMH
        speed = max((v1 + v2) / 2, MIN_SPEED_KMH)
        if speed < reference:
            total += (end - start) * (60.0 / speed - 60.0 / reference)
    return total


@dataclass(frozen=True)
class SpeedBucket:
    from_km: float
    to_km: float
    average_speed_kmh: float | None


@dataclass(frozen=True)
class RoadAhead:
    """Het complete beeld vooruit vanaf één positie."""

    position: RoadPosition
    lookahead_km: float
    speed_here_kmh: float | None
    sign_here_kmh: int | None
    profile: list[SpeedBucket]
    items: list[AheadItem]
    lane_speeds_here: tuple[tuple[int, float], ...] = ()
    #: Elk meetpunt vóór je als (afstand km, snelheid km/u), op volgorde; het laatste punt achter je
    #: (tot `max_gap_km`) staat erbij, zodat de app ook het stuk vanaf je positie kan kleuren.
    points: tuple[tuple[float, float], ...] = ()
    #: Losse incidenten vóór je, die geen reden bij een file of afsluiting zijn geworden.
    incidents: tuple[IncidentAhead, ...] = ()

    @property
    def delay_minutes(self) -> float:
        """Opgeteld over alle files en langzame stukken vóór je."""
        return sum(i.delay_minutes for i in self.items if isinstance(i, SlowStretch))

    @property
    def direction_known(self) -> bool:
        return self.position.carriageway != Carriageway.UNKNOWN

    def kilometer_at(self, distance_km: float) -> float:
        """Hectometrering op `distance_km` vóór je."""
        if self.position.carriageway == Carriageway.LEFT:
            return self.position.kilometer - distance_km
        return self.position.kilometer + distance_km


def _lane_averages(points: Iterable[RoadSpeed]) -> tuple[tuple[int, float], ...]:
    """Gemiddelde snelheid per rijstrook over een reeks meetpunten; alleen bij meer dan één strook."""
    per_lane: dict[int, list[float]] = {}
    for point in points:
        for lane, speed in point.lane_speeds:
            per_lane.setdefault(lane, []).append(speed)
    if len(per_lane) < 2:
        return ()
    return tuple((lane, sum(v) / len(v)) for lane, v in sorted(per_lane.items()))


def _round_half_up(x: float) -> int:
    return math.floor(x + 0.5)


class RoadAheadBuilder:
    """Bouwt de lijst voor één positie. Alleen gegevens van je eigen rijbaan tellen mee.

    Meetpunten zonder bekende rijbaan worden genegeerd: een file aan de overkant als "vóór je" tonen is
    precies de fout die de app niet mag maken. Is je rijrichting nog onbekend, dan blijft de lijst leeg.
    """

    def __init__(
        self,
        lookahead_km: float = 20.0,
        slow_below_kmh: float = 80.0,
        jam_below_kmh: float = 50.0,
        max_gap_km: float = 1.5,
        profile_buckets: int = 10,
    ):
        self.lookahead_km = lookahead_km
        self.slow_below_kmh = slow_below_kmh
        self.jam_below_kmh = jam_below_kmh
        self.max_gap_km = max_gap_km
        self.profile_buckets = profile_buckets

    def build(
        self,
        position: RoadPosition,
        signals: list[MatrixSignal],
        speeds: list[RoadSpeed],
        incidents: Iterable[RoadIncident] = (),
        limit_at: Callable[[float], float | None] | None = None,
    ) -> RoadAhead:
        """:param limit_at: de maximumsnelheid (verkeersbord) op een kilometer van jouw rijbaan, voor de
        vertraging; None of een onbekende kilometer rekent met [REFERENCE_SPEED_KMH].
        """
        if position.carriageway == Carriageway.UNKNOWN:
            return RoadAhead(position, self.lookahead_km, None, None, [], [])
        road = position.road.upper()
        own_speeds = [
            (s, self._distance(position, s.kilometer))
            for s in speeds
            if s.road.upper() == road and s.carriageway == position.carriageway
        ]
        own_signs = [
            (s, self._distance(position, s.location.kilometer))
            for s in signals
            if s.location is not None
            and (s.location.road or "").upper() == road
            and s.location.carriageway == position.carriageway
            and s.location.kilometer is not None
        ]

        near = [p for p in own_speeds if abs(p[1]) <= 1.0]
        nearest = min(near, key=lambda p: abs(p[1]))[0] if near else None
        speed_here = nearest.speed_kmh if nearest else None

        gantries = self._gantries(own_signs)
        behind = [g for g in gantries if -3.0 <= g.distance_km <= 0.0]
        sign_here = max(behind, key=lambda g: g.distance_km).speed_limit_kmh if behind else None

        speeds_ahead = sorted(
            (p for p in own_speeds if -self.max_gap_km <= p[1] <= self.lookahead_km), key=lambda p: p[1]
        )
        items: list[AheadItem] = [
            *self._collapse([g for g in gantries if 0.0 <= g.distance_km <= self.lookahead_km]),
            *self._stretches(speeds_ahead, limit_at),
        ]
        items.sort(key=lambda i: i.distance_km)
        own_incidents = [
            (i, *sorted((self._distance(position, i.km_low), self._distance(position, i.km_high))))
            for i in incidents
            if i.road.upper() == road and i.carriageway == position.carriageway
        ]
        items, loose = self._with_causes(items, own_incidents)
        return RoadAhead(
            position,
            self.lookahead_km,
            speed_here,
            sign_here,
            self._profile(speeds_ahead),
            items,
            nearest.lane_speeds if nearest else (),
            self._points(speeds_ahead),
            loose,
        )

    def _with_causes(
        self, items: list[AheadItem], incidents: list[tuple[RoadIncident, float, float]]
    ) -> tuple[list[AheadItem], tuple[IncidentAhead, ...]]:
        """Geeft files en afsluitingen hun reden; wat overblijft en nieuws is, komt los terug."""
        used: set[int] = set()

        def cause(low: float, high: float) -> IncidentKind | None:
            # Een spookrijder is nooit alleen de reden van een file: hij moet los in beeld blijven.
            hits = [
                n
                for n, (incident, a, b) in enumerate(incidents)
                if a <= high and b >= low and incident.kind != IncidentKind.WRONG_WAY
            ]
            if not hits:
                return None
            used.update(hits)
            return min((incidents[n][0].kind for n in hits), key=PRIORITY.index)

        result: list[AheadItem] = []
        for item in items:
            if isinstance(item, SlowStretch):
                low = item.distance_km - CAUSE_BEFORE_STRETCH_KM
                item = replace(item, cause=cause(low, item.until_distance_km + CAUSE_BEYOND_STRETCH_KM))
            elif item.has_closure:
                item = replace(
                    item, cause=cause(item.distance_km, item.until_distance_km + CAUSE_BEYOND_CLOSURE_KM)
                )
            result.append(item)
        loose = tuple(
            IncidentAhead(max(a, 0.0), b, incident.kind)
            for n, (incident, a, b) in enumerate(incidents)
            if n not in used and incident.kind in STANDALONE and b >= 0.0 and a <= self.lookahead_km
        )
        return result, tuple(sorted(loose, key=lambda i: i.distance_km))

    @staticmethod
    def _distance(position: RoadPosition, kilometer: float) -> float:
        """Afstand in rijrichting; negatief = achter je."""
        if position.carriageway == Carriageway.LEFT:
            return position.kilometer - kilometer
        return kilometer - position.kilometer

    @staticmethod
    def _gantries(signs: list[tuple[MatrixSignal, float]]) -> list[GantryAhead]:
        """Borden binnen 50 m van elkaar horen bij hetzelfde portaal. Lege portalen blijven staan."""
        groups: dict[int, list[tuple[MatrixSignal, float]]] = {}
        for sign in signs:
            groups.setdefault(_round_half_up(sign[1] * 20), []).append(sign)
        result = []
        for group in groups.values():
            lanes: dict[int | None, LaneSign] = {}
            for signal, _ in group:
                lane = signal.location.lane if signal.location else None
                lanes.setdefault(lane, LaneSign(lane, signal.aspect, signal.speed_limit_kmh))
            d = min(g[1] for g in group)
            ordered = sorted(lanes.values(), key=lambda s: s.lane if s.lane is not None else math.inf)
            result.append(GantryAhead(d, d, 1, tuple(ordered)))
        return sorted(result, key=lambda g: g.distance_km)

    @staticmethod
    def _uniform_limit(gantry: GantryAhead) -> int | None:
        """De snelheid als elk bord van het portaal dezelfde maximumsnelheid toont, anders None."""
        shown = gantry.shown()
        limits = {lane.speed_limit_kmh for lane in shown if lane.aspect == SignalAspect.SPEED_LIMIT}
        if not shown or len(limits) != 1 or any(lane.aspect != SignalAspect.SPEED_LIMIT for lane in shown):
            return None
        return limits.pop()

    @staticmethod
    def _same_picture(a: GantryAhead, b: GantryAhead) -> bool:
        """Hetzelfde beeld: dezelfde borden per strook, of overal dezelfde snelheid.

        Dat laatste ook bij een ander aantal stroken (een invoegstrook erbij, een strook eraf): zes keer
        "80" onder elkaar zegt niets wat één regel "80 t/m ..." niet zegt.
        """
        if a.shown() == b.shown():
            return True
        limit = RoadAheadBuilder._uniform_limit(a)
        return limit is not None and limit == RoadAheadBuilder._uniform_limit(b)

    @staticmethod
    def _collapse(gantries: list[GantryAhead]) -> list[GantryAhead]:
        """Opeenvolgende portalen met hetzelfde beeld worden één regel; een leeg portaal onderbreekt.

        De regel toont de borden van het eerste portaal van de reeks.
        """
        result: list[GantryAhead] = []
        run: GantryAhead | None = None
        for gantry in gantries:
            if gantry.is_blank():
                if run is not None:
                    result.append(run)
                run = None
            elif run is not None and RoadAheadBuilder._same_picture(run, gantry):
                run = replace(run, until_distance_km=gantry.distance_km, gantry_count=run.gantry_count + 1)
            else:
                if run is not None:
                    result.append(run)
                run = gantry
        if run is not None:
            result.append(run)
        return result

    def _level(self, speed: float) -> SpeedLevel:
        if speed < self.jam_below_kmh:
            return SpeedLevel.JAM
        if speed < self.slow_below_kmh:
            return SpeedLevel.SLOW
        return SpeedLevel.FREE

    def _stretches(
        self, ordered: list[tuple[RoadSpeed, float]], limit_at: Callable[[float], float | None] | None = None
    ) -> list[SlowStretch]:
        """Aaneengesloten langzame wegvakken; een wegvak dat vlak achter je begint, krijgt afstand 0."""
        result: list[SlowStretch] = []
        group: list[tuple[RoadSpeed, float]] = []
        group_level = SpeedLevel.FREE

        def flush() -> None:
            # Eén afwijkend meetpunt is vaak ruis van een enkele lus.
            if group_level != SpeedLevel.FREE and len(group) >= 2:
                speeds = [p[0].speed_kmh for p in group]
                result.append(
                    SlowStretch(
                        distance_km=max(group[0][1], 0.0),
                        until_distance_km=group[-1][1],
                        average_speed_kmh=sum(speeds) / len(speeds),
                        min_speed_kmh=min(speeds),
                        level=group_level,
                        lane_speeds=_lane_averages(p[0] for p in group),
                        delay_minutes=delay_minutes(
                            [(p[1], p[0].speed_kmh) for p in group],
                            [
                                limit_at((a[0].kilometer + b[0].kilometer) / 2) if limit_at else None
                                for a, b in zip(group, group[1:], strict=False)
                            ],
                        ),
                    )
                )
            group.clear()

        for point in ordered:
            level = self._level(point[0].speed_kmh)
            if not group or level != group_level or point[1] - group[-1][1] > self.max_gap_km:
                flush()
                group_level = level
            group.append(point)
        flush()
        return [s for s in result if s.until_distance_km >= 0.0]

    @staticmethod
    def _points(ordered: list[tuple[RoadSpeed, float]]) -> tuple[tuple[float, float], ...]:
        """Alle punten vóór je, plus alleen het dichtstbijzijnde punt achter je."""
        behind = [p for p in ordered if p[1] < 0.0]
        ahead = [p for p in ordered if p[1] >= 0.0]
        return tuple((d, s.speed_kmh) for s, d in behind[-1:] + ahead)

    def _profile(self, ordered: list[tuple[RoadSpeed, float]]) -> list[SpeedBucket]:
        size = self.lookahead_km / self.profile_buckets
        buckets = []
        for i in range(self.profile_buckets):
            lo, hi = i * size, i * size + size
            inside = [p[0].speed_kmh for p in ordered if lo <= p[1] < hi]
            buckets.append(SpeedBucket(lo, hi, sum(inside) / len(inside) if inside else None))
        return buckets
