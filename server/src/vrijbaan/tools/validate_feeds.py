"""Valideert de parsers en de hele keten tegen de échte NDW-feeds.

    uv run vrijbaan-validate

Print dekkingsgraden, gedetecteerde files en afsluitingen, displaywaarden die de mapping nog niet kent,
hoeveel posities halverwege twee meetlussen goed gekoppeld worden, en een paar gesimuleerde ritten.
Ook de parseertijden: op de server gebeurt dat elke minuut.
"""

from __future__ import annotations

import gzip
import io
import json
import tempfile
import time
from collections import Counter
from pathlib import Path

from ..ahead import GantryAhead, RoadAheadBuilder, resolve_road_speeds
from ..jams import JamDetector
from ..model import Carriageway, SignalAspect, detect_closures
from ..ndw import NdwClient, parse_location_table, parse_matrix_signals, parse_speed_measurements
from ..ndw.client import MATRIX_SIGNALS, MEASUREMENT_SITES, TRAFFIC_SPEED
from ..places import PlaceIndex, places_label
from ..position import DirectionTracker, RoadMatcher
from ..settings import DEFAULT_PLACES_FILE


def _pct(n: int, total: int) -> str:
    return f"{n:,} ({100 * n / max(total, 1):.1f}%)"


def _timed(label: str, fn):
    started = time.perf_counter()
    value = fn()
    print(f"  {label}: {time.perf_counter() - started:.1f} s")
    return value


def main() -> None:
    client = NdwClient()
    raw: dict[str, bytes] = {}

    def fetch(url: str) -> bytes:
        response = client._http.get(url)
        response.raise_for_status()
        raw[url] = response.content
        return response.content

    print("== Downloaden ==")
    for url in (MEASUREMENT_SITES, TRAFFIC_SPEED, MATRIX_SIGNALS):
        _timed(f"{url.rsplit('/', 1)[1]} ({len(fetch(url)) / 1e6:.1f} MB)", lambda: None)

    print("\n== Parsen ==")
    table = _timed(
        "configuratietabel",
        lambda: parse_location_table(gzip.GzipFile(fileobj=io.BytesIO(raw[MEASUREMENT_SITES]))),
    )
    measurements = _timed(
        "snelheden", lambda: parse_speed_measurements(gzip.GzipFile(fileobj=io.BytesIO(raw[TRAFFIC_SPEED])))
    )
    signals = _timed(
        "matrixborden", lambda: parse_matrix_signals(gzip.GzipFile(fileobj=io.BytesIO(raw[MATRIX_SIGNALS])))
    )
    matcher = _timed("GPS-rooster opbouwen", lambda: RoadMatcher(table))

    print(f"\n== Configuratietabel: {len(table):,} meetlocaties ==")
    sites = list(table.by_site_id.values())
    print(f"  met wegnummer:    {_pct(sum(s.road is not None for s in sites), len(sites))}")
    print(f"  met kilometer:    {_pct(sum(s.kilometer is not None for s in sites), len(sites))}")
    print(f"  met rijbaan:      {_pct(sum(s.carriageway != Carriageway.UNKNOWN for s in sites), len(sites))}")
    print(f"  met coördinaten:  {_pct(sum(s.latitude is not None for s in sites), len(sites))}")
    print(f"  bruikbaar voor GPS-koppeling: {len(table.positioned):,}")

    print(f"\n== Snelheden: {len(measurements):,} meetlocaties ==")
    resolved = [m for m in measurements if table.resolve(m.site_id) is not None]
    print(
        f"  met geldige snelheid: {_pct(sum(m.average_speed_kmh is not None for m in measurements), len(measurements))}"
    )
    print(f"  herleidbaar:          {_pct(len(resolved), len(measurements))}")
    speeds = resolve_road_speeds(measurements, table)
    print(
        f"  bruikbaar (snelheid + locatie + verkeer): {len(speeds):,}, rijbaan bekend: "
        f"{sum(s.carriageway != Carriageway.UNKNOWN for s in speeds):,}"
    )
    jams = JamDetector().detect(measurements, table)
    print(f"  {len(jams)} files; langste vijf:")
    for j in sorted(jams, key=lambda j: -j.length_km)[:5]:
        print(
            f"    {j.road} {j.carriageway} km {j.km_from:.1f}-{j.km_to:.1f}, gem. {j.average_speed_kmh:.0f} km/u"
        )

    print(f"\n== Matrixborden: {len(signals):,} ==")
    for aspect, count in Counter(s.aspect.value for s in signals).most_common():
        print(f"    {aspect}: {count:,}")
    unknown = Counter(d for s in signals if s.aspect == SignalAspect.UNKNOWN for d in s.raw_descriptions)
    if unknown:
        print("  onbekende displaywaarden (mapping uitbreiden!):")
        for description, count in unknown.most_common(15):
            print(f"    {description}: {count}")
    located = [s for s in signals if s.location and s.location.road and s.location.kilometer is not None]
    print(f"  met locatie: {_pct(len(located), len(signals))}; {len(detect_closures(signals))} afsluitingen")

    print("\n== GPS-koppeling ==")
    loops = {}
    for site in table.positioned:
        if "MONIBAS" in site.site_id and site.carriageway != Carriageway.UNKNOWN:
            loops.setdefault((site.road, site.carriageway), []).append(site)
    pairs = [
        (a, b)
        for line in loops.values()
        for a, b in zip(
            sorted(line, key=lambda s: s.kilometer), sorted(line, key=lambda s: s.kilometer)[1:], strict=False
        )
        if 0.2 <= b.kilometer - a.kilometer <= 1.2
    ][::10]
    started = time.perf_counter()
    hits = sum(
        (m := matcher.match((a.latitude + b.latitude) / 2, (a.longitude + b.longitude) / 2)) is not None
        and m.road == a.road
        for a, b in pairs
    )
    per_match = (time.perf_counter() - started) / max(len(pairs), 1) * 1000
    print(
        f"  halverwege twee meetlussen goed gekoppeld: {hits:,} van {len(pairs):,} "
        f"({100 * hits / max(len(pairs), 1):.1f}%), {per_match:.1f} ms per positie"
    )

    places = PlaceIndex.load(DEFAULT_PLACES_FILE) if DEFAULT_PLACES_FILE.exists() else PlaceIndex()
    print(f"\n== Ritsimulatie (plaatsnamen: {len(places):,}) ==")
    monibas_roads = {s.road for s in table.positioned if "MONIBAS" in s.site_id}
    builder = RoadAheadBuilder(lookahead_km=20.0)
    for side in (Carriageway.RIGHT, Carriageway.LEFT):
        seen = set()
        for target in located:
            loc = target.location
            if loc.carriageway != side or loc.road not in monibas_roads or loc.road in seen:
                continue
            if target.aspect not in (SignalAspect.RED_CROSS, SignalAspect.SPEED_LIMIT):
                continue
            seen.add(loc.road)
            if len(seen) > 2:
                break
            step = -1 if side == Carriageway.RIGHT else 1
            line = [s for s in table.positioned if s.road == loc.road and s.carriageway == side]

            def site_near(km, line=line):
                best = min(line, key=lambda site: abs(site.kilometer - km), default=None)
                return best if best and abs(best.kilometer - km) < 1.0 else None

            first, second = site_near(loc.kilometer + step * 6), site_near(loc.kilometer + step * 5)
            print(f"\n  rit naar {target.aspect.value} op {loc.road} {side} km {loc.kilometer}:")
            if not first or not second:
                print("    geen meetpunten 5-6 km ervoor")
                continue
            tracker = DirectionTracker()
            positions = [p for s in (first, second) if (p := matcher.match(s.latitude, s.longitude))]
            for p in positions:
                tracker.update(p)
            if not positions:
                print("    GPS-koppeling faalde")
                continue
            position = positions[-1]
            if tracker.direction != Carriageway.UNKNOWN:
                position = position.with_carriageway(tracker.direction)
            print(
                f"    positie: {position.road} {position.carriageway} km {position.kilometer:.2f} "
                f"(verwacht km {second.kilometer:.2f})"
            )
            here = places.describe(position.road, position.kilometer, position.carriageway)
            print(
                f"    in woorden: {position.road} → {here.towards or '?'}, {places_label(here.previous, here.next)}"
            )
            ahead = builder.build(position, signals, speeds)
            print(
                f"    hier: bord {ahead.sign_here_kmh or '-'}, gemeten "
                f"{f'{ahead.speed_here_kmh:.0f}' if ahead.speed_here_kmh else '-'} km/u"
            )
            print(
                "    profiel: "
                + " ".join(
                    f"{b.average_speed_kmh:.0f}" if b.average_speed_kmh else "." for b in ahead.profile
                )
            )
            for item in ahead.items[:8]:
                if isinstance(item, GantryAhead):
                    lanes = " ".join(
                        f"{lane.lane}:{lane.speed_limit_kmh or lane.aspect.value}" for lane in item.lanes
                    )
                    extra = (
                        f"  (t/m {item.until_distance_km:.1f} km, {item.gantry_count}x)"
                        if item.gantry_count > 1
                        else ""
                    )
                    print(f"    {item.distance_km:5.1f} km  portaal {lanes}{extra}")
                else:
                    print(
                        f"    {item.distance_km:5.1f} km  {item.level.value} gem. {item.average_speed_kmh:.0f} km/u "
                        f"over {item.length_km:.1f} km"
                    )
            if not ahead.items:
                print("    (niets vóór je)")

    print("\n== Wat een client kost ==")
    from fastapi.testclient import TestClient

    from ..api import create_app
    from ..settings import Settings
    from ..state import FeedState

    with tempfile.TemporaryDirectory() as tmp:
        state = FeedState(Settings(data_dir=Path(tmp)))
        state.places = places
        state.set_location_table(table)
        state.snapshot = state.snapshot.with_measurements(measurements)
        from dataclasses import replace

        state.snapshot = replace(
            state.snapshot, signals=signals, closures=detect_closures(signals), updated_at=time.time()
        )
        bodies = []
        started = time.perf_counter()
        with TestClient(create_app(state, background=False)) as api:
            for a, b in pairs[:200]:
                lat, lon = (a.latitude + b.latitude) / 2, (a.longitude + b.longitude) / 2
                params = {
                    "lat": lat,
                    "lon": lon,
                    "road": a.road,
                    "anchor_km": a.kilometer,
                    "direction": a.carriageway.value,
                }
                bodies.append(api.get("/api/ahead", params=params).content)
            per_request = (time.perf_counter() - started) / max(len(bodies), 1) * 1000
            overview = api.get("/api/overview").content
    bodies.sort(key=len)
    median = bodies[len(bodies) // 2]
    feeds = len(raw[TRAFFIC_SPEED]) + len(raw[MATRIX_SIGNALS])
    print(
        f"  /api/ahead: mediaan {len(median) / 1000:.1f} kB (gzip {len(gzip.compress(median)) / 1000:.1f} kB), "
        f"max {len(bodies[-1]) / 1000:.1f} kB, {per_request:.0f} ms per aanvraag"
    )
    print(
        f"  /api/overview: {len(overview) / 1000:.0f} kB (gzip {len(gzip.compress(overview)) / 1000:.0f} kB)"
    )
    print(
        f"  ahead-aanvragen met status on_road: {sum(json.loads(b)['status'] == 'on_road' for b in bodies)}"
        f" van {len(bodies)}"
    )
    print(f"  ter vergelijking, beide feeds per ronde: {feeds / 1e6:.1f} MB")


if __name__ == "__main__":
    main()
