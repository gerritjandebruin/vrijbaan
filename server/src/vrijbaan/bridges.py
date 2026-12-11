"""Brugopeningen uit de NDW-planningsfeed, op de weg vóór je.

NDW publiceert per beweegbare brug de geplande openingen voor ongeveer een etmaal vooruit
(`planningsfeed_brugopeningen`, DATEX II 3: `GeneralNetworkManagement` met `bridgeSwingInOperation`, een
punt met coördinaten en de RIS-index van de brug). De meeste liggen in provinciale en gemeentelijke wegen;
op wegen die Vrijbaan kent, gaat het om een handvol, zoals de N9 bij Koedijk en Burgervlotbrug.

Een brug telt alleen als zijn punt binnen [MAX_DISTANCE_M] van een weglijn ligt; verder weg is het
meestal een brug in een weg ernaast. Hij geldt dan voor beide rijrichtingen. Vóór je staat hij als hij
nu open is, of binnen [HORIZON_SECONDS] opengaat.
"""

from __future__ import annotations

from dataclasses import dataclass

from .model import Carriageway
from .ndw.situations import Situation
from .position import RoadMatcher, RoadPosition

#: Een brugpunt ligt in de weg; de NWB-weglijn wijkt hooguit een paar tientallen meters af.
MAX_DISTANCE_M = 40.0
#: Een opening die binnen zoveel seconden begint, staat al in de lijst.
HORIZON_SECONDS = 30 * 60


@dataclass(frozen=True)
class Opening:
    start: float
    end: float


@dataclass(frozen=True)
class Bridge:
    code: str
    road: str
    kilometer: float
    openings: tuple[Opening, ...]  # op begintijd


@dataclass(frozen=True)
class BridgeAhead:
    distance_km: float
    kilometer: float
    is_open: bool
    opens_at: float
    closes_at: float


def resolve_bridges(situations: list[Situation], matcher: RoadMatcher | None) -> list[Bridge]:
    """Groepeert de openingen per brug en koppelt de brug aan een weg; bruggen ernaast vallen weg."""
    if matcher is None:
        return []
    by_bridge: dict[tuple[str, tuple[float, float]], list[Opening]] = {}
    for s in situations:
        if s.detail != "bridgeSwingInOperation" or s.start is None or s.end is None:
            continue
        by_bridge.setdefault((s.location_code or "", s.points[0]), []).append(Opening(s.start, s.end))
    result = []
    for (code, (lat, lon)), openings in by_bridge.items():
        matched = matcher.match(lat, lon)
        if matched is None or matched.distance_to_road_meters > MAX_DISTANCE_M:
            continue
        ordered = tuple(sorted(set(openings), key=lambda o: o.start))
        result.append(Bridge(code, matched.road, matched.kilometer, ordered))
    return result


def bridges_ahead(
    bridges: list[Bridge], position: RoadPosition, lookahead_km: float, now: float
) -> list[BridgeAhead]:
    """Bruggen op jouw weg binnen `lookahead_km` die nu open zijn of binnenkort opengaan."""
    if position.carriageway == Carriageway.UNKNOWN:
        return []
    result = []
    for bridge in bridges:
        if bridge.road.upper() != position.road.upper():
            continue
        delta = bridge.kilometer - position.kilometer
        distance = -delta if position.carriageway == Carriageway.LEFT else delta
        if not 0.0 <= distance <= lookahead_km:
            continue
        opening = next(
            (o for o in bridge.openings if o.end >= now and o.start <= now + HORIZON_SECONDS), None
        )
        if opening is not None:
            result.append(
                BridgeAhead(distance, bridge.kilometer, opening.start <= now, opening.start, opening.end)
            )
    return sorted(result, key=lambda b: b.distance_km)
