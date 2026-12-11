"""De wettelijke maximumsnelheid op rijkswegen, per wegvak, uit het Wegkenmerkenbestand van Rijkswaterstaat.

Een matrixbord zegt wat er nu geldt, maar hangt niet overal. Daartussen geldt het verkeersbord langs de
weg, en dat staat per NWB-wegvak in de open data van RWS: een basissnelheid, eventueel met een tijdvak
(`maxshd` 100 van `begintijd` 6 tot `eindtijd` 19, daarbuiten `maxshd_alt` 130), voor een deel van het
wegvak (`van`-`naar` in meters) en voor een of beide richtingen (`kenm_richt`: B beide, H met de
digitaliseerrichting van het wegvak mee, T ertegenin).

Het wegvak-id koppelt een regel aan de NWB-weglijn (roads.py), en daarmee aan weg, rijbaan en
hectometrering: de server zoekt de snelheid op met dezelfde weg en kilometer als de rest van Vrijbaan.

Bron: Rijkswaterstaat, WFS `maximum_snelheden_wegen:maximum_snelheden_per_wegvak` (open data), alleen
hoofdrijbanen van rijkswegen (~13.400 regels), wekelijks ververst en bewaard in `data/maximumsnelheden.json`.
"""

from __future__ import annotations

import bisect
import json
import logging
import time
from collections import defaultdict
from dataclasses import dataclass
from datetime import datetime
from pathlib import Path
from typing import Any

import httpx

from .model import Carriageway
from .roads import RoadLine
from .speedrules import AMSTERDAM, SpeedNow

log = logging.getLogger(__name__)

WFS_URL = "https://geo.rijkswaterstaat.nl/services/ogc/gdr/maximum_snelheden_wegen/ows"
_FILTER = (
    "<Filter><And>"
    "<PropertyIsEqualTo><PropertyName>wegbehsrt</PropertyName><Literal>R</Literal></PropertyIsEqualTo>"
    "<PropertyIsEqualTo><PropertyName>bst_code</PropertyName><Literal>HR</Literal></PropertyIsEqualTo>"
    "</And></Filter>"
)
_FIELDS = "wvk_id,maxshd,begintijd,eindtijd,maxshd_alt,van,naar,kenm_richt,lengte"
_PAGE = 1000


@dataclass(frozen=True)
class SpeedRule:
    """De maximumsnelheid op een stuk van één rijbaan."""

    number: str
    carriageway: Carriageway
    km_low: float
    km_high: float
    base_kmh: int
    #: Uren (0-24) waarin `base_kmh` geldt; daarbuiten `alt_kmh`. Gelijk = de hele dag `base_kmh`.
    from_hour: int = 0
    until_hour: int = 0
    alt_kmh: int | None = None

    def now(self, moment: datetime) -> SpeedNow:
        if self.alt_kmh is None or self.from_hour == self.until_hour:
            return SpeedNow(self.base_kmh)
        hour = moment.astimezone(AMSTERDAM).hour
        if self.from_hour < self.until_hour:
            inside = self.from_hour <= hour < self.until_hour
        else:
            inside = hour >= self.from_hour or hour < self.until_hour
        note = f"{self.from_hour}-{self.until_hour} u {self.base_kmh}, anders {self.alt_kmh}"
        return SpeedNow(self.base_kmh if inside else self.alt_kmh, note)


def _int(value: Any) -> int | None:
    try:
        return int(str(value).strip())
    except (TypeError, ValueError):
        return None


def build_rules(records: list[dict[str, Any]], network: list[RoadLine]) -> list[SpeedRule]:
    """Koppelt de RWS-regels via het wegvak-id aan de NWB-weglijnen."""
    lines = {line.wvk_id: line for line in network if line.wvk_id}
    rules = []
    for r in records:
        line = lines.get(_int(r.get("wvk_id")) or 0)
        base, length = _int(r.get("maxshd")), _int(r.get("lengte"))
        if line is None or base is None or not length or len(line.points) < 2:
            continue
        begin_km, end_km = line.points[0][2], line.points[-1][2]
        # Met de digitaliseerrichting mee loopt de hectometrering op (rechts) of af (links).
        along = Carriageway.RIGHT if end_km >= begin_km else Carriageway.LEFT
        against = Carriageway.LEFT if along == Carriageway.RIGHT else Carriageway.RIGHT
        direction = r.get("kenm_richt") or "B"
        if direction == "B":
            sides = [line.carriageway] if line.carriageway != Carriageway.UNKNOWN else [along, against]
        else:
            side = along if direction == "H" else against
            if line.carriageway not in (Carriageway.UNKNOWN, side):
                continue
            sides = [side]
        start, end = (_int(r.get("van")) or 0) / length, (_int(r.get("naar")) or length) / length
        km_a, km_b = begin_km + (end_km - begin_km) * start, begin_km + (end_km - begin_km) * min(end, 1.0)
        from_hour, until_hour = _int(r.get("begintijd")) or 0, _int(r.get("eindtijd")) or 0
        alt = _int(r.get("maxshd_alt")) or None
        for side in sides:
            rules.append(
                SpeedRule(
                    line.number, side, min(km_a, km_b), max(km_a, km_b), base, from_hour, until_hour, alt
                )
            )
    return rules


class SpeedLimitIndex:
    """Zoekt de maximumsnelheid op weg, rijbaan en kilometer."""

    def __init__(self, rules: list[SpeedRule]):
        by_key: dict[tuple[str, Carriageway], list[SpeedRule]] = defaultdict(list)
        for rule in rules:
            by_key[(rule.number, rule.carriageway)].append(rule)
        self._rules = {key: sorted(v, key=lambda r: r.km_low) for key, v in by_key.items()}
        self._lows = {key: [r.km_low for r in v] for key, v in self._rules.items()}

    def __len__(self) -> int:
        return sum(len(v) for v in self._rules.values())

    def rule_at(self, road: str, carriageway: Carriageway, km: float) -> SpeedRule | None:
        """De regel die `km` bevat; bij overlap de kortste (een afwijkend stukje binnen een lang wegvak)."""
        key = ("".join(c for c in road if c.isdigit()).lstrip("0"), carriageway)
        rules = self._rules.get(key)
        if not rules:
            return None
        end = bisect.bisect_right(self._lows[key], km)
        hits = [r for r in rules[max(0, end - 50) : end] if r.km_low <= km <= r.km_high]
        return min(hits, key=lambda r: r.km_high - r.km_low) if hits else None

    def at(self, road: str, carriageway: Carriageway, km: float, moment: datetime | None = None) -> SpeedNow:
        rule = self.rule_at(road, carriageway, km)
        if rule is None:
            return SpeedNow(None)
        return rule.now(moment or datetime.now(AMSTERDAM))


def _download(client: httpx.Client) -> list[dict[str, Any]]:
    records: list[dict[str, Any]] = []
    start = 0
    while True:
        response = client.get(
            WFS_URL,
            params={
                "service": "WFS",
                "version": "2.0.0",
                "request": "GetFeature",
                "typeNames": "maximum_snelheden_wegen:maximum_snelheden_per_wegvak",
                "outputFormat": "application/json",
                "propertyName": _FIELDS,
                "sortBy": "wvk_id",
                "count": _PAGE,
                "startIndex": start,
                "filter": _FILTER,
            },
        )
        response.raise_for_status()
        page = [f.get("properties") or {} for f in response.json().get("features") or []]
        records.extend(page)
        if len(page) < _PAGE:
            return records
        start += _PAGE


def fetch_speed_records(
    cache: Path, max_age_seconds: float, client: httpx.Client | None = None
) -> list[dict[str, Any]]:
    """Uit de cache als die vers genoeg is, anders van RWS; mislukt dat, dan de oude cache."""
    if cache.exists() and time.time() - cache.stat().st_mtime < max_age_seconds:
        return json.loads(cache.read_text("utf-8"))
    try:
        own = client is None
        client = client or httpx.Client(timeout=120, headers={"User-Agent": "vrijbaan-server"})
        try:
            records = _download(client)
        finally:
            if own:
                client.close()
        if len(records) < 1000:
            raise ValueError(f"RWS gaf maar {len(records)} maximumsnelheden terug")
        cache.parent.mkdir(parents=True, exist_ok=True)
        tmp = cache.with_suffix(".tmp")
        tmp.write_text(json.dumps(records, separators=(",", ":")), "utf-8")
        tmp.replace(cache)
        return records
    except Exception:
        if cache.exists():
            log.warning("Maximumsnelheden ophalen mislukt; de vorige kopie blijft in gebruik", exc_info=True)
            return json.loads(cache.read_text("utf-8"))
        raise
