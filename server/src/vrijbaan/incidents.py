"""Incidenten en werk in uitvoering uit `actueel_beeld`, gekoppeld aan weg, rijbaan en kilometer.

Het doel is één woord bij een file of een rood kruis: waarom het daar vaststaat. Een ongeval of pechgeval
vóór je zonder file staat er ook los bij, want dat is nieuws voordat de lussen het zien. Werk in uitvoering
alleen als reden: lange werkvakken (soms een jaar) staan anders altijd in beeld.

Een spookrijder gaat altijd voor: hij staat los in de lijst, ook midden in een file, en als de rijbaan
niet vast te stellen is op beide rijbanen.

Een spitsstrook die open is, een file zelf (`AbnormalTraffic`) en een omleiding zonder werk zijn geen
reden. Brugopeningen komen uit de eigen planningsfeed.
"""

from __future__ import annotations

from dataclasses import dataclass
from enum import StrEnum

from . import geo
from .model import Carriageway
from .ndw.situations import Situation
from .position import RoadMatcher


class IncidentKind(StrEnum):
    WRONG_WAY = "wrong_way"
    ACCIDENT = "accident"
    BREAKDOWN = "breakdown"
    VEHICLE = "vehicle"
    OBSTRUCTION = "obstruction"
    ROADWORKS = "roadworks"

    @property
    def label(self) -> str:
        return _LABELS[self]


_LABELS = {
    IncidentKind.WRONG_WAY: "spookrijder",
    IncidentKind.ACCIDENT: "ongeval",
    IncidentKind.BREAKDOWN: "pechgeval",
    IncidentKind.VEHICLE: "stilstaand voertuig",
    IncidentKind.OBSTRUCTION: "voorwerp op de weg",
    IncidentKind.ROADWORKS: "werkzaamheden",
}
#: Bij meer dan één kandidaat wint de eerste: een ongeval zegt meer dan het werkvak eromheen.
PRIORITY = list(IncidentKind)
#: Deze staan ook los in de lijst, zonder file of afsluiting.
STANDALONE = frozenset(
    {
        IncidentKind.WRONG_WAY,
        IncidentKind.ACCIDENT,
        IncidentKind.BREAKDOWN,
        IncidentKind.VEHICLE,
        IncidentKind.OBSTRUCTION,
    }
)


def kind_of(situation: Situation) -> IncidentKind | None:
    t, detail, cause = situation.record_type, situation.detail, situation.cause
    if t == "Accident":
        return IncidentKind.ACCIDENT
    if t == "VehicleObstruction":
        if detail == "vehicleOnWrongCarriageway":
            return IncidentKind.WRONG_WAY
        return IncidentKind.BREAKDOWN if detail == "brokenDownVehicle" else IncidentKind.VEHICLE
    if t == "GeneralObstruction":
        return IncidentKind.OBSTRUCTION
    if t == "MaintenanceWorks":
        return IncidentKind.ROADWORKS
    if t in ("RoadOrCarriagewayOrLaneManagement", "SpeedManagement", "ReroutingManagement"):
        return IncidentKind.ROADWORKS if cause == "roadMaintenance" else None
    return None


@dataclass(frozen=True)
class RoadIncident:
    road: str
    carriageway: Carriageway
    #: Van laag naar hoog; gelijk bij een punt.
    km_low: float
    km_high: float
    kind: IncidentKind


def _match_end(
    matcher: RoadMatcher, points: tuple[tuple[float, float], ...], index: int, bearing: float | None
):
    lat, lon = points[index]
    if bearing is None and len(points) >= 2:
        a, b = (points[index], points[index + 1]) if index == 0 else (points[index - 1], points[index])
        bearing = geo.bearing_degrees(a[0], a[1], b[0], b[1])
    matched = matcher.match(lat, lon, bearing)
    if matched is None or matched.carriageway == Carriageway.UNKNOWN:
        return None
    return matched


def resolve_incidents(
    situations: list[Situation], matcher: RoadMatcher | None, now: float
) -> list[RoadIncident]:
    """Wat nu geldt, op een hoofdrijbaan ligt en aan een weg met bekende rijbaan te koppelen is."""
    if matcher is None:
        return []
    result = []
    for s in situations:
        kind = kind_of(s)
        if kind is None or not s.valid_at(now):
            continue
        # Een spookrijder op een afrit is over een paar seconden op de hoofdrijbaan.
        if not s.main_carriageway and kind != IncidentKind.WRONG_WAY:
            continue
        if kind == IncidentKind.WRONG_WAY and len(s.points) == 1 and s.bearing is None:
            # Zonder richting kiest de koppeling de dichtstbijzijnde rijbaan, en dat kan de verkeerde zijn:
            # liever op beide rijbanen dan geen waarschuwing.
            matched = matcher.match(*s.points[0])
            if matched is not None:
                for side in (Carriageway.RIGHT, Carriageway.LEFT):
                    result.append(
                        RoadIncident(matched.road, side, matched.kilometer, matched.kilometer, kind)
                    )
            continue
        ends = [_match_end(matcher, s.points, 0, s.bearing if len(s.points) == 1 else None)]
        if len(s.points) >= 2:
            ends.append(_match_end(matcher, s.points, len(s.points) - 1, None))
        found = [e for e in ends if e is not None]
        if not found:
            continue
        first = found[0]
        same = [e for e in found if e.road == first.road and e.carriageway == first.carriageway]
        kms = [e.kilometer for e in same]
        result.append(RoadIncident(first.road, first.carriageway, min(kms), max(kms), kind))
    return result
