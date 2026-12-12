"""Trajectcontroles uit OpenStreetMap: welke liggen er vóór je, en zit je er al in.

NDW publiceert geen open dataset met trajectcontroles en het OM alleen een lijst met namen. In
OpenStreetMap staat elke trajectcontrole als relatie (`type=enforcement`, `enforcement=average_speed`)
met het begin (`from`), het eind (`to`) en de wegdelen ertussen (`section`), per rijrichting. Daaruit
bouwt deze module per traject de route van begin tot eind, met de maximumsnelheid erbij.

Twee manieren om een traject te vinden:

- **Erin**: je GPS-positie ligt binnen [MAX_OFFSET_M] van de route en je rijdt in de richting van het
  traject. Dat werkt op elke weg, ook waar geen meetlussen liggen.
- **Vóór je**: begin en eind zijn gekoppeld aan weg en hectometrering (via dezelfde meetlussen als de
  rest van Vrijbaan), zodat de afstand tot het begin langs de weg bekend is. Alleen op wegen met
  meetlussen.

Of een controle op dit moment meet, staat nergens. Gegevens © OpenStreetMap-bijdragers (ODbL).
"""

from __future__ import annotations

import heapq
import json
import logging
import math
import time
from dataclasses import dataclass
from pathlib import Path
from typing import Any

import httpx

from . import geo
from .model import Carriageway
from .position import RoadMatcher, RoadPosition

log = logging.getLogger(__name__)

#: De wekelijkse kopie die GitHub Actions bij Overpass ophaalt (workflow trajectcontroles.yml). Zo vraagt
#: de server zelf niets aan Overpass, dat een thuis-IP na te veel zware vragen kan blokkeren.
SNAPSHOT_URL = "https://github.com/gerritjandebruin/vrijbaan/releases/download/data-trajectcontroles/trajectcontroles.json"
#: Minder dan dit is een half antwoord (een time-out van Overpass), geen echte lijst.
MIN_SECTIONS = 20
#: Openbare Overpass-servers; de eerste die antwoordt wint. De hoofdserver geeft bij drukte een 504.
OVERPASS_URLS = (
    "https://overpass-api.de/api/interpreter",
    "https://overpass.private.coffee/api/interpreter",
    "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
)
OVERPASS_QUERY = """[out:json][timeout:120];
area["ISO3166-1"="NL"][admin_level=2]->.nl;
relation(area.nl)["type"="enforcement"]["enforcement"="average_speed"]->.r;
.r out body;
way(r.r:"section");out geom;
node(r.r);out;"""
ATTRIBUTION = "© OpenStreetMap-bijdragers"

#: Hoe ver je van de route mag zitten om "erin" te tellen. Rijbanen van een snelweg liggen 20-50 m
#: uit elkaar; de rijrichting beslist welke van de twee het is.
MAX_OFFSET_M = 40.0
#: Hoeveel de kompasrichting mag afwijken van de richting van de route.
MAX_BEARING_DIFF = 60.0


@dataclass(frozen=True)
class Section:
    """Eén trajectcontrole in één rijrichting, met de route van begin naar eind."""

    osm_id: int
    name: str
    road: str | None
    max_speed_kmh: int | None
    max_speed_conditional: str | None
    points: tuple[tuple[float, float], ...]  # (lat, lon), van begin naar eind
    cumulative_m: tuple[float, ...]  # afstand vanaf het begin, per punt

    @property
    def length_km(self) -> float:
        return self.cumulative_m[-1] / 1000.0


@dataclass(frozen=True)
class SectionAhead:
    """Een traject vóór je of waar je in zit; aaneensluitende secties samen (zie [merge_chain])."""

    section: Section  # de eerste (of huidige) sectie
    distance_km: float  # tot het begin; 0 als je er al in zit
    until_distance_km: float  # tot het eind van de laatste aansluitende sectie
    length_km: float = 0.0  # lengte van het hele traject
    section_count: int = 1
    #: Tot het eind van de huidige (of eerste) sectie. Het OM meet het gemiddelde per sectie, dus
    #: hierover rekent de client de toegestane snelheid uit.
    section_until_km: float | None = None

    @property
    def is_here(self) -> bool:
        return self.distance_km <= 0.0


#: Secties die op hooguit zoveel km van elkaar beginnen en eindigen, horen bij hetzelfde traject.
CHAIN_GAP_KM = 0.3


def merge_chain(found: list[SectionAhead]) -> list[SectionAhead]:
    """Voegt aaneensluitende secties samen tot één traject, gesorteerd op afstand.

    Het OM handhaaft per sectie, maar voor de bestuurder is "trajectcontrole, nog 14 km" de informatie.
    Overlappende secties (dezelfde weg, een andere rijstrookindeling in OpenStreetMap) tellen één keer.
    """
    result: list[SectionAhead] = []
    for item in sorted(found, key=lambda s: (s.distance_km, -s.until_distance_km)):
        own = item.section.length_km if not item.is_here else item.until_distance_km
        if result and item.distance_km <= result[-1].until_distance_km + CHAIN_GAP_KM:
            last = result[-1]
            if item.until_distance_km > last.until_distance_km + CHAIN_GAP_KM:
                extra = item.until_distance_km - max(last.until_distance_km, item.distance_km)
                result[-1] = SectionAhead(
                    last.section,
                    last.distance_km,
                    item.until_distance_km,
                    last.length_km + extra,
                    last.section_count + 1,
                    last.section_until_km,
                )
            continue
        total = item.section.length_km if item.is_here else own
        result.append(
            SectionAhead(
                item.section, item.distance_km, item.until_distance_km, total, 1, item.until_distance_km
            )
        )
    return result


# -- inlezen ----------------------------------------------------------------------------------------


def _speed(value: str | None) -> int | None:
    if value is None:
        return None
    digits = value.strip().split(" ")[0]
    return int(digits) if digits.isdigit() else None


def _shortest_path(
    edges: dict[int, list[tuple[int, float]]], sources: list[int], targets: set[int]
) -> list[int] | None:
    """Dijkstra van een van de begin- naar het dichtstbijzijnde eindpunt over de wegdelen."""
    dist = {s: 0.0 for s in sources}
    previous: dict[int, int] = {}
    queue = [(0.0, s) for s in sources]
    heapq.heapify(queue)
    while queue:
        d, node = heapq.heappop(queue)
        if d > dist.get(node, math.inf):
            continue
        if node in targets:
            path = [node]
            while path[-1] in previous:
                path.append(previous[path[-1]])
            return path[::-1]
        for neighbour, length in edges.get(node, ()):
            nd = d + length
            if nd < dist.get(neighbour, math.inf):
                dist[neighbour] = nd
                previous[neighbour] = node
                heapq.heappush(queue, (nd, neighbour))
    return None


def _nearest_node(
    coords: dict[int, tuple[float, float]], candidates: set[int], lat: float, lon: float
) -> int:
    return min(candidates, key=lambda n: geo.distance_meters(lat, lon, *coords[n]))


def parse_sections(data: dict[str, Any]) -> list[Section]:
    """Overpass-JSON (relaties, wegdelen met geometrie, knopen) → trajecten met hun route."""
    nodes: dict[int, tuple[float, float]] = {}
    ways: dict[int, dict[str, Any]] = {}
    relations = []
    for element in data.get("elements", []):
        kind = element["type"]
        if kind == "node":
            nodes[element["id"]] = (element["lat"], element["lon"])
        elif kind == "way":
            ways[element["id"]] = element
        elif kind == "relation":
            relations.append(element)

    sections = []
    for relation in relations:
        tags = relation.get("tags", {})
        members = relation.get("members", [])
        starts = [
            m["ref"] for m in members if m["type"] == "node" and m["role"] == "from" and m["ref"] in nodes
        ]
        ends = [m["ref"] for m in members if m["type"] == "node" and m["role"] == "to" and m["ref"] in nodes]
        if not starts or not ends:
            continue
        coords: dict[int, tuple[float, float]] = {}
        edges: dict[int, list[tuple[int, float]]] = {}
        refs: list[str] = []
        for m in members:
            way = ways.get(m["ref"]) if m["type"] == "way" and m["role"] == "section" else None
            if way is None:
                continue
            if ref := way.get("tags", {}).get("ref"):
                refs.append(ref.split(";")[0].replace(" ", "").upper())
            ids, geometry = way.get("nodes", []), way.get("geometry", [])
            for node_id, point in zip(ids, geometry, strict=False):
                coords[node_id] = (point["lat"], point["lon"])
            for a, b in zip(ids, ids[1:], strict=False):
                if a in coords and b in coords:
                    length = geo.distance_meters(*coords[a], *coords[b])
                    edges.setdefault(a, []).append((b, length))
                    edges.setdefault(b, []).append((a, length))

        if coords:
            # Begin en eind liggen niet altijd op de weg zelf (een paal ernaast);
            # neem dan de dichtstbijzijnde knoop.
            graph = set(coords)
            sources = [s if s in graph else _nearest_node(coords, graph, *nodes[s]) for s in starts]
            targets = {t if t in graph else _nearest_node(coords, graph, *nodes[t]) for t in ends}
            route = _shortest_path(edges, sources, targets)
            points = [coords[n] for n in route] if route and len(route) > 1 else []
        else:
            points = []
        if not points:
            # Geen (samenhangende) wegdelen: dan een rechte lijn van begin naar eind.
            points = [nodes[starts[0]], nodes[ends[0]]]
        cumulative = [0.0]
        for a, b in zip(points, points[1:], strict=False):
            cumulative.append(cumulative[-1] + geo.distance_meters(*a, *b))
        if cumulative[-1] < 100.0:
            continue
        road = max(set(refs), key=refs.count) if refs else None
        sections.append(
            Section(
                osm_id=relation["id"],
                name=tags.get("name") or (f"Trajectcontrole {road}" if road else "Trajectcontrole"),
                road=road,
                max_speed_kmh=_speed(tags.get("maxspeed")),
                max_speed_conditional=tags.get("maxspeed:conditional"),
                points=tuple(points),
                cumulative_m=tuple(cumulative),
            )
        )
    return sections


# -- ophalen en bewaren ------------------------------------------------------------------------------


def download_overpass(client: httpx.Client) -> dict[str, Any]:
    """De ruwe Overpass-JSON van de eerste server die antwoordt."""
    last: Exception = ValueError("geen Overpass-servers")
    for url in OVERPASS_URLS:
        try:
            response = client.post(url, data={"data": OVERPASS_QUERY})
            response.raise_for_status()
            return response.json()
        except (httpx.HTTPError, ValueError) as e:
            log.info("Overpass %s: %s", url, e)
            last = e
    raise last


def download_snapshot(client: httpx.Client) -> dict[str, Any]:
    response = client.get(SNAPSHOT_URL, follow_redirects=True)
    response.raise_for_status()
    return response.json()


def fetch_sections(cache: Path, max_age_seconds: float, client: httpx.Client | None = None) -> list[Section]:
    """Uit de cache als die vers genoeg is, anders de kopie op GitHub, en zonder kopie van Overpass.

    Mislukt alles, dan de oude cache.
    """
    if cache.exists() and time.time() - cache.stat().st_mtime < max_age_seconds:
        return parse_sections(json.loads(cache.read_text("utf-8")))
    try:
        own = client is None
        client = client or httpx.Client(timeout=180, headers={"User-Agent": "vrijbaan-server"})
        try:
            data, sections = None, []
            try:
                data = download_snapshot(client)
                sections = parse_sections(data)
            except (httpx.HTTPError, ValueError) as e:
                log.info("Kopie van de trajectcontroles op GitHub: %s", e)
            if len(sections) < MIN_SECTIONS:
                data = download_overpass(client)
                sections = parse_sections(data)
        finally:
            if own:
                client.close()
        if not sections:
            raise ValueError("Overpass gaf geen trajectcontroles terug")
        cache.parent.mkdir(parents=True, exist_ok=True)
        tmp = cache.with_suffix(".tmp")
        tmp.write_text(json.dumps(data), "utf-8")
        tmp.replace(cache)
        return sections
    except Exception:
        if cache.exists():
            log.warning("Trajectcontroles ophalen mislukt; de vorige kopie blijft in gebruik", exc_info=True)
            return parse_sections(json.loads(cache.read_text("utf-8")))
        raise


def main(argv: list[str] | None = None) -> None:
    """`python -m vrijbaan.sections UIT.json`: haalt de trajectcontroles bij Overpass op voor de kopie."""
    import sys

    out = Path((argv if argv is not None else sys.argv[1:])[0])
    with httpx.Client(timeout=180, headers={"User-Agent": "vrijbaan-server"}) as client:
        data = download_overpass(client)
    count = len(parse_sections(data))
    if count < MIN_SECTIONS:
        raise SystemExit(f"Overpass gaf maar {count} trajectcontroles; de vorige kopie blijft staan")
    out.write_text(json.dumps(data), "utf-8")
    print(f"{count} trajectcontroles naar {out}")


if __name__ == "__main__":
    main()


# -- zoeken ------------------------------------------------------------------------------------------


def _project(section: Section, lat: float, lon: float) -> tuple[float, float, float] | None:
    """(afstand tot de route in m, positie langs de route in m, richting van dat stuk) of None."""
    best: tuple[float, float, float] | None = None
    scale = math.cos(math.radians(lat))
    for i, (a, b) in enumerate(zip(section.points, section.points[1:], strict=False)):
        # Plat vlak rond de positie; op deze afstanden nauwkeurig genoeg.
        ax, ay = (a[1] - lon) * scale * 111_320.0, (a[0] - lat) * 110_540.0
        bx, by = (b[1] - lon) * scale * 111_320.0, (b[0] - lat) * 110_540.0
        dx, dy = bx - ax, by - ay
        length2 = dx * dx + dy * dy
        t = 0.0 if length2 == 0 else max(0.0, min(1.0, -(ax * dx + ay * dy) / length2))
        px, py = ax + t * dx, ay + t * dy
        offset = math.hypot(px, py)
        if best is None or offset < best[0]:
            along = section.cumulative_m[i] + t * math.sqrt(length2)
            best = (offset, along, geo.bearing_degrees(*a, *b))
    return best


def sections_here(
    sections: list[Section], lat: float, lon: float, bearing: float | None
) -> list[SectionAhead]:
    """Trajecten waar je nu in rijdt, op elke weg. Zonder kompasrichting is de rijrichting onbekend."""
    if bearing is None:
        return []
    result = []
    margin = 0.001  # ~100 m, voor een snelle voorselectie op het omsluitende vlak
    for section in sections:
        lats = [p[0] for p in section.points]
        lons = [p[1] for p in section.points]
        if not (
            min(lats) - margin <= lat <= max(lats) + margin
            and min(lons) - margin <= lon <= max(lons) + margin
        ):
            continue
        projected = _project(section, lat, lon)
        if projected is None:
            continue
        offset, along, direction = projected
        if offset > MAX_OFFSET_M or geo.angle_difference(bearing, direction) > MAX_BEARING_DIFF:
            continue
        if along >= section.cumulative_m[-1] - 1.0:
            continue
        result.append(
            SectionAhead(section, 0.0, (section.cumulative_m[-1] - along) / 1000.0, section.length_km)
        )
    return result


@dataclass(frozen=True)
class _OnRoad:
    section: Section
    road: str
    carriageway: Carriageway
    start_km: float
    end_km: float


class SectionIndex:
    """Trajecten, met begin en eind gekoppeld aan weg en hectometrering voor "vóór je"."""

    def __init__(self, sections: list[Section], matcher: RoadMatcher | None):
        self.sections = sections
        self.matcher = matcher
        self._on_road: list[_OnRoad] = []
        if matcher is None:
            return
        for section in sections:
            (a, b) = section.points[0], section.points[-1]
            start_bearing = geo.bearing_degrees(*section.points[0], *section.points[1])
            end_bearing = geo.bearing_degrees(*section.points[-2], *section.points[-1])
            start = matcher.match(a[0], a[1], start_bearing)
            end = matcher.match(b[0], b[1], end_bearing)
            if start is None or end is None or start.road != end.road:
                continue
            if section.road is not None and section.road != start.road.upper():
                continue
            carriageway = Carriageway.RIGHT if end.kilometer > start.kilometer else Carriageway.LEFT
            self._on_road.append(
                _OnRoad(section, start.road.upper(), carriageway, start.kilometer, end.kilometer)
            )

    def __len__(self) -> int:
        return len(self.sections)

    def find(
        self,
        lat: float,
        lon: float,
        bearing: float | None,
        position: RoadPosition | None,
        lookahead_km: float,
    ) -> list[SectionAhead]:
        """Waar je in zit (elke weg), en wat op je weg en rijbaan binnen `lookahead_km` begint."""
        found = {s.section.osm_id: s for s in sections_here(self.sections, lat, lon, bearing)}
        if position is not None and position.carriageway != Carriageway.UNKNOWN:
            for entry in self._on_road:
                if entry.section.osm_id in found:
                    continue
                if entry.road != position.road.upper() or entry.carriageway != position.carriageway:
                    continue
                if position.carriageway == Carriageway.RIGHT:
                    start, end = entry.start_km - position.kilometer, entry.end_km - position.kilometer
                else:
                    start, end = position.kilometer - entry.start_km, position.kilometer - entry.end_km
                # Erin zitten bepaalt de geometrie hierboven; via de hectometrering alleen wat nog komt.
                if 0.0 < start <= lookahead_km and end > start:
                    found[entry.section.osm_id] = SectionAhead(entry.section, start, end, end - start)
        return merge_chain(list(found.values()))
