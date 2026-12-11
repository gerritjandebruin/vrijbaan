"""De weglijnen van alle rijkswegen uit het Nationaal Wegenbestand (NWB), met hectometrering.

De meetlussen geven op snelwegen elke 300-500 m een punt, genoeg voor een weglijn. Op N-wegen zoals de
N9 liggen de meetpunten 2-7 km uit elkaar, en een rechte lijn daartussen snijdt de bochten honderden
meters af. Het NWB heeft voor elke rijksweg de echte geometrie per wegvak, met de kilometer aan begin
en eind. Hieruit komen alleen de hoofdrijbanen (`bstCode` HR); toe- en afritten hebben een eigen
kilometrering.

Bron: PDOK, WFS `nwbwegen:wegvakken` van Rijkswaterstaat (open data, CC0). Ongeveer 6.100 wegvakken in
7 pagina's, wekelijks ververst en bewaard in `data/nwb-hoofdrijbanen.json`.
"""

from __future__ import annotations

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

log = logging.getLogger(__name__)

WFS_URL = "https://service.pdok.nl/rws/nwbwegen/wfs/v1_0"
_FILTER = (
    "<Filter><And>"
    "<PropertyIsEqualTo><PropertyName>wegbehsrt</PropertyName><Literal>R</Literal></PropertyIsEqualTo>"
    "<PropertyIsEqualTo><PropertyName>bstCode</PropertyName><Literal>HR</Literal></PropertyIsEqualTo>"
    "</And></Filter>"
)
_PAGE = 1000
#: Geometrie vereenvoudigen tot op zoveel meter; GPS wijkt zelf 5-10 m af.
SIMPLIFY_METERS = 3.0


@dataclass(frozen=True)
class RoadLine:
    """Eén wegvak van een hoofdrijbaan: punten (lat, lon, km) in de volgorde van het NWB."""

    #: Het wegnummer zonder letter, zonder voorloopnullen ("9" voor zowel A9 als N9).
    number: str
    #: Zoals op de bebording: A9 of N9.
    name: str
    carriageway: Carriageway
    points: tuple[tuple[float, float, float], ...]
    #: Het wegvak-id van het NWB; daaraan hangen o.a. de maximumsnelheden van RWS (speedlimits.py).
    wvk_id: int = 0


def _carriageway(code: str | None) -> Carriageway:
    """`posTvWol`: aan welke kant van de wegas het wegvak ligt; rechts is oplopende hectometrering."""
    return {"R": Carriageway.RIGHT, "L": Carriageway.LEFT}.get(code or "", Carriageway.UNKNOWN)


def _simplify(points: list[tuple[float, float]], tolerance_m: float) -> list[int]:
    """Douglas-Peucker in een lokaal vlak; geeft de indexen van de punten die blijven."""
    if len(points) <= 2:
        return list(range(len(points)))
    lat0 = points[0][0]
    kx = geo.METERS_PER_DEGREE_LAT * math.cos(math.radians(lat0))
    xy = [((lon - points[0][1]) * kx, (lat - lat0) * geo.METERS_PER_DEGREE_LAT) for lat, lon in points]
    keep = {0, len(points) - 1}
    stack = [(0, len(points) - 1)]
    while stack:
        i, j = stack.pop()
        (ax, ay), (bx, by) = xy[i], xy[j]
        dx, dy = bx - ax, by - ay
        norm = math.hypot(dx, dy)
        worst, worst_d = -1, tolerance_m
        for k in range(i + 1, j):
            px, py = xy[k]
            d = math.hypot(px - ax, py - ay) if norm < 1e-6 else abs(dy * (px - ax) - dx * (py - ay)) / norm
            if d > worst_d:
                worst, worst_d = k, d
        if worst >= 0:
            keep.add(worst)
            stack.extend([(i, worst), (worst, j)])
    return sorted(keep)


def parse_features(features: list[dict[str, Any]]) -> list[RoadLine]:
    """GeoJSON-wegvakken (WGS84) naar weglijnen met de kilometer per punt.

    De kilometer loopt lineair over de lengte van het wegvak van `beginkm` (eerste punt) naar `eindkm`.
    """
    lines = []
    for feature in features:
        p = feature.get("properties") or {}
        begin, end = p.get("beginkm"), p.get("eindkm")
        number = str(p.get("wegnummer") or "").lstrip("0")
        geometry = feature.get("geometry") or {}
        if begin is None or end is None or not number:
            continue
        parts = geometry.get("coordinates") or []
        if geometry.get("type") == "LineString":
            parts = [parts]
        coords = [(lat, lon) for part in parts for lon, lat, *_ in part]
        if len(coords) < 2:
            continue
        cumulative = [0.0]
        for (lat1, lon1), (lat2, lon2) in zip(coords, coords[1:], strict=False):
            cumulative.append(cumulative[-1] + geo.distance_meters(lat1, lon1, lat2, lon2))
        total = cumulative[-1]
        if total <= 0:
            continue
        kept = _simplify(coords, SIMPLIFY_METERS)
        points = tuple(
            (
                round(coords[i][0], 6),
                round(coords[i][1], 6),
                round(begin + (end - begin) * cumulative[i] / total, 4),
            )
            for i in kept
        )
        lines.append(
            RoadLine(
                number,
                str(p.get("wegnrHmp") or number),
                _carriageway(p.get("posTvWol")),
                points,
                int(p.get("wvkId") or 0),
            )
        )
    return lines


def _to_cache(lines: list[RoadLine]) -> list[dict[str, Any]]:
    return [
        {"n": x.number, "h": x.name, "c": x.carriageway.value, "p": x.points, "w": x.wvk_id} for x in lines
    ]


def _from_cache(data: list[dict[str, Any]]) -> list[RoadLine]:
    return [
        RoadLine(d["n"], d["h"], Carriageway(d["c"]), tuple(tuple(pt) for pt in d["p"]), d.get("w", 0))  # type: ignore[misc]
        for d in data
    ]


def _download(client: httpx.Client) -> list[dict[str, Any]]:
    features: list[dict[str, Any]] = []
    start = 0
    while True:
        response = client.get(
            WFS_URL,
            params={
                "service": "WFS",
                "version": "2.0.0",
                "request": "GetFeature",
                "typeNames": "nwbwegen:wegvakken",
                "outputFormat": "application/json",
                "srsName": "EPSG:4326",
                "propertyName": "wvkId,wegnummer,wegnrHmp,posTvWol,beginkm,eindkm,geom",
                "sortBy": "objectid",
                "count": _PAGE,
                "startIndex": start,
                "FILTER": _FILTER,
            },
        )
        response.raise_for_status()
        page = response.json().get("features") or []
        features.extend(page)
        if len(page) < _PAGE:
            return features
        start += _PAGE


def fetch_network(cache: Path, max_age_seconds: float, client: httpx.Client | None = None) -> list[RoadLine]:
    """Uit de cache als die vers genoeg is, anders van PDOK; mislukt dat, dan de oude cache."""
    if cache.exists() and time.time() - cache.stat().st_mtime < max_age_seconds:
        return _from_cache(json.loads(cache.read_text("utf-8")))
    try:
        own = client is None
        client = client or httpx.Client(timeout=180, headers={"User-Agent": "vrijbaan-server"})
        try:
            features = _download(client)
        finally:
            if own:
                client.close()
        lines = parse_features(features)
        if len(lines) < 1000:
            raise ValueError(f"NWB gaf maar {len(lines)} hoofdrijbaanwegvakken terug")
        cache.parent.mkdir(parents=True, exist_ok=True)
        tmp = cache.with_suffix(".tmp")
        tmp.write_text(json.dumps(_to_cache(lines), separators=(",", ":")), "utf-8")
        tmp.replace(cache)
        return lines
    except Exception:
        if cache.exists():
            log.warning("NWB ophalen mislukt; de vorige kopie blijft in gebruik", exc_info=True)
            return _from_cache(json.loads(cache.read_text("utf-8")))
        raise
