"""Geplande afsluitingen van rijkswegen uit de NDW-planningsfeed wegwerkzaamheden en evenementen.

De feed (DATEX II 3, ~13 MB gecomprimeerd, ~45.000 records) bevat werk van alle wegbeheerders. Alleen de
records van Rijkswaterstaat (id `RWS…`) tellen: records van gemeenten en provincies over een straat vlak
naast of onder een snelweg koppelt de wegkoppeling anders aan die snelweg. Van die records alleen een
rijbaan of weg die helemaal dicht is (`carriagewayClosures`, `roadClosed`) op de hoofdrijbaan, waarvan
begin én eind binnen [MAX_DISTANCE_M] van dezelfde weg en rijbaan liggen.

Een terugkerend tijdvak (`validPeriod`, bijv. elke nacht) staat er niet in: het begin en eind zijn die van
het hele werk.
"""

from __future__ import annotations

from dataclasses import dataclass
from typing import IO

from .incidents import _match_end
from .model import Carriageway
from .ndw.situations import Situation, parse_situations
from .position import RoadMatcher, RoadPosition

#: Wat dicht is, met de tekst voor de app.
CLOSED = {"carriagewayClosures": "rijbaan dicht", "roadClosed": "weg dicht"}
MAX_DISTANCE_M = 30.0
#: Overzicht: wat nu dicht is of binnen een etmaal dichtgaat.
OVERVIEW_HORIZON_SECONDS = 24 * 3600
#: Onderweg: wat nu dicht is of binnen drie uur dichtgaat.
AHEAD_HORIZON_SECONDS = 3 * 3600


def parse_planned(source: IO[bytes] | bytes) -> list[Situation]:
    """Alleen de afsluitingen van Rijkswaterstaat op de hoofdrijbaan; de rest van de feed valt meteen weg."""
    return [
        s
        for s in parse_situations(source)
        if s.record_id.startswith("RWS") and s.detail in CLOSED and s.main_carriageway and len(s.points) >= 2
    ]


@dataclass(frozen=True)
class PlannedClosure:
    road: str
    carriageway: Carriageway
    km_low: float
    km_high: float
    #: Epoch-seconden; None = open.
    start: float | None
    end: float | None
    #: `carriagewayClosures` of `roadClosed`.
    kind: str

    @property
    def label(self) -> str:
        return CLOSED[self.kind]

    def active_at(self, moment: float) -> bool:
        return (self.start is None or self.start <= moment) and (self.end is None or moment <= self.end)

    def within(self, moment: float, horizon: float) -> bool:
        """Nu dicht, of dicht binnen `horizon` seconden."""
        return (self.end is None or self.end >= moment) and (
            self.start is None or self.start <= moment + horizon
        )


def _end(matcher: RoadMatcher, situation: Situation, index: int) -> RoadPosition | None:
    matched = _match_end(matcher, situation.points, index, None)
    if matched is None or matched.distance_to_road_meters > MAX_DISTANCE_M:
        return None
    return matched


def resolve_planned(situations: list[Situation], matcher: RoadMatcher | None) -> list[PlannedClosure]:
    """Koppelt aan weg, rijbaan en kilometer; overlappende afsluitingen met hetzelfde tijdvak worden één."""
    if matcher is None:
        return []
    found: list[PlannedClosure] = []
    for s in situations:
        a, b = _end(matcher, s, 0), _end(matcher, s, len(s.points) - 1)
        if a is None or b is None or a.road != b.road or a.carriageway != b.carriageway:
            continue
        low, high = sorted((a.kilometer, b.kilometer))
        found.append(PlannedClosure(a.road, a.carriageway, low, high, s.start, s.end, s.detail or ""))
    found.sort(key=lambda c: (c.road, c.carriageway, c.km_low))
    merged: list[PlannedClosure] = []
    for c in found:
        last = merged[-1] if merged else None
        if last is not None and _same_work(last, c):
            kind = "roadClosed" if "roadClosed" in (last.kind, c.kind) else last.kind
            starts = [t for t in (last.start, c.start) if t is not None]
            ends = [t for t in (last.end, c.end) if t is not None]
            merged[-1] = PlannedClosure(
                c.road,
                c.carriageway,
                last.km_low,
                max(last.km_high, c.km_high),
                min(starts) if len(starts) == 2 else None,
                max(ends) if len(ends) == 2 else None,
                kind,
            )
        else:
            merged.append(c)
    return merged


#: Twee records over hetzelfde werk verschillen soms een paar minuten in begin- of eindtijd.
SAME_WORK_SECONDS = 1800


def _same_work(a: PlannedClosure, b: PlannedClosure) -> bool:
    """Zelfde weg en rijbaan, aansluitend of overlappend, en (bijna) hetzelfde tijdvak."""

    def close(x: float | None, y: float | None) -> bool:
        return (x is None and y is None) or (
            x is not None and y is not None and abs(x - y) <= SAME_WORK_SECONDS
        )

    return (
        (a.road, a.carriageway) == (b.road, b.carriageway)
        and b.km_low <= a.km_high + 0.1
        and close(a.start, b.start)
        and close(a.end, b.end)
    )


@dataclass(frozen=True)
class PlannedAhead:
    distance_km: float
    until_distance_km: float
    closure: PlannedClosure


def planned_ahead(
    closures: list[PlannedClosure],
    position: RoadPosition,
    lookahead_km: float,
    now: float,
    horizon: float = AHEAD_HORIZON_SECONDS,
) -> list[PlannedAhead]:
    """Afsluitingen op jouw rijbaan binnen `lookahead_km` die nu gelden of binnen `horizon` beginnen."""
    if position.carriageway == Carriageway.UNKNOWN:
        return []
    result = []
    for c in closures:
        if c.road.upper() != position.road.upper() or c.carriageway != position.carriageway:
            continue
        if not c.within(now, horizon):
            continue
        a, b = (
            (position.kilometer - c.km_high, position.kilometer - c.km_low)
            if position.carriageway == Carriageway.LEFT
            else (c.km_low - position.kilometer, c.km_high - position.kilometer)
        )
        if b < 0.0 or a > lookahead_km:
            continue
        result.append(PlannedAhead(max(a, 0.0), b, c))
    return sorted(result, key=lambda p: p.distance_km)
