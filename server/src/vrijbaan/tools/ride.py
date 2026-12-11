"""Een rit nalopen: wat zag de app, en wat zou de huidige code ervan maken?

    uv run vrijbaan-rit rit-2026-12-10-081903.jsonl          # opname uit de diagnosemodus van de app
    uv run vrijbaan-rit addon.log --van "2026-12-09 08:15" --tot "2026-12-09 09:30"
    uv run vrijbaan-rit rit.jsonl --opnieuw                  # opnieuw koppelen met de code van nu
    uv run vrijbaan-rit rit.jsonl --alles                    # elke aanvraag, niet alleen de wissels

Invoer is een opname van de app (JSON Lines, zie `RideRecorder` in de app) of de log van de
add-on: uvicorn logt elke `/api/ahead` met de query, dus GPS-positie, richting en tracker, maar zonder
antwoord en zonder eigen tijd (de tijd komt van de laatste regel van de server ervoor).

De tijdlijn toont alleen wat verandert: een andere weg, rijbaan of status (`on_road`/`off_road`), een
onbekende rijrichting, fouten, waarschuwingen en markeringen. Daarna een samenvatting: hoe lang
`off_road` en hoe vaak er van weg gewisseld werd, GPS-nauwkeurigheid en duur van de aanvragen.

`--opnieuw` koppelt elke positie opnieuw met de configuratietabel en de NWB-weglijnen uit `data/`
(dezelfde als de server), met de tracker zoals de app hem doorgeeft. Zo zie je of een wijziging aan de
koppeling een rit verbetert.
"""

from __future__ import annotations

import argparse
import json
import re
import statistics
import sys
from collections import Counter
from dataclasses import dataclass, field
from datetime import datetime
from pathlib import Path
from urllib.parse import parse_qs, urlsplit

_LOG_TIME = re.compile(r"^(\d{4}-\d\d-\d\d \d\d:\d\d:\d\d)")
_LOG_AHEAD = re.compile(r'"GET (/api/ahead\?[^ ]+) HTTP')


@dataclass
class Request:
    """Eén aanvraag aan /api/ahead, met het antwoord als dat bekend is."""

    at: datetime
    query: dict[str, str]
    response: dict | None = None
    duration_ms: float | None = None
    error: str | None = None

    @property
    def lat(self) -> float:
        return float(self.query["lat"])

    @property
    def lon(self) -> float:
        return float(self.query["lon"])

    @property
    def bearing(self) -> float | None:
        return float(self.query["bearing"]) if "bearing" in self.query else None


@dataclass
class Ride:
    requests: list[Request] = field(default_factory=list)
    fixes: list[dict] = field(default_factory=list)
    events: list[tuple[datetime, str]] = field(default_factory=list)
    start: dict | None = None


def _query(path_and_query: str) -> dict[str, str]:
    return {k: v[0] for k, v in parse_qs(urlsplit(path_and_query).query).items()}


def _ms(value: float) -> datetime:
    return datetime.fromtimestamp(value / 1000)


def read_recording(path: Path) -> Ride:
    ride = Ride()
    for line in path.read_text("utf-8").splitlines():
        if not line.strip():
            continue
        e = json.loads(line)
        at = _ms(e["ms"])
        kind = e.get("t")
        if kind == "start":
            ride.start = e
        elif kind == "fix":
            ride.fixes.append(e)
        elif kind == "ahead":
            response = e.get("response")
            ride.requests.append(
                Request(
                    at,
                    _query(e["query"]),
                    response if isinstance(response, dict) else None,
                    e.get("duration_ms"),
                )
            )
        elif kind == "error":
            if e.get("query"):
                ride.requests.append(Request(at, _query(e["query"]), error=e.get("message")))
            ride.events.append((at, f"FOUT {e.get('message')}"))
        elif kind == "alert":
            ride.events.append((at, f"waarschuwing: {e.get('text')}"))
        elif kind == "mark":
            ride.events.append((at, "*** MARKERING ***"))
    return ride


def read_addon_log(path: Path) -> Ride:
    ride = Ride()
    now: datetime | None = None
    for line in path.read_text("utf-8", errors="replace").splitlines():
        if m := _LOG_TIME.match(line):
            now = datetime.strptime(m.group(1), "%Y-%m-%d %H:%M:%S")
        elif (m := _LOG_AHEAD.search(line)) and now is not None:
            ride.requests.append(Request(now, _query(m.group(1))))
    return ride


def _state(response: dict | None, error: str | None) -> str:
    if error:
        return "fout"
    if response is None:
        return "?"
    if response.get("status") != "on_road":
        return response.get("status", "?")
    p = response["position"]
    known = "" if response.get("direction_known", True) else " (richting onbekend)"
    return f"{p['road']} {p['carriageway']}{known}"


def _describe(response: dict | None) -> str:
    if not response or response.get("status") != "on_road":
        return ""
    p, place = response["position"], response.get("place") or {}
    items = response.get("items") or []
    first = items[0] if items else None
    what = ""
    if first:
        kind = "portaal" if first["type"] == "gantry" else first.get("level", first["type"])
        what = f" · eerst: {kind} over {first['distance_km']:.1f} km"
    return (
        f"km {p['km']:.2f}, {p['distance_to_road_m']:.0f} m van de weglijn"
        f"{' → ' + place['towards'] if place.get('towards') else ''}"
        f" · {len(items)} items{what}"
    )


def rematch(ride: Ride, data_dir: Path) -> None:
    """Vervangt de antwoorden door een nieuwe koppeling met de code van nu (alleen positie)."""
    from ..ndw import NdwClient
    from ..position import DirectionTracker, RoadMatcher
    from ..roads import fetch_network

    table = NdwClient().fetch_location_table(data_dir / "measurement.xml.gz", float("inf"))
    network_file = data_dir / "nwb-hoofdrijbanen.json"
    network = fetch_network(network_file, float("inf")) if network_file.exists() else None
    matcher = RoadMatcher(table, network=network)
    tracker: dict | None = None
    for r in ride.requests:
        matched = matcher.match(r.lat, r.lon, r.bearing, tracker["road"] if tracker else None)
        if matched is None:
            r.response = {"status": "off_road", "tracker": tracker}
            continue
        t = DirectionTracker(
            road=tracker["road"] if tracker else None,
            anchor_km=tracker["anchor_km"] if tracker else 0.0,
            direction=tracker["direction"] if tracker else DirectionTracker().direction,
        )
        direction = t.update(matched)
        tracker = {"road": t.road, "anchor_km": t.anchor_km, "direction": t.direction}
        shown = direction if direction.value != "?" else matched.carriageway
        r.response = {
            "status": "on_road",
            "direction_known": direction.value != "?",
            "position": {
                "road": matched.road,
                "carriageway": shown.value,
                "km": matched.kilometer,
                "distance_to_road_m": matched.distance_to_road_meters,
            },
        }
        r.error = None


def report(ride: Ride, show_all: bool, out=sys.stdout) -> None:
    def p(text: str = "") -> None:
        print(text, file=out)

    if ride.start:
        s = ride.start
        p(f"Build {s.get('build')} ({s.get('version')}), {s.get('device')}, Android {s.get('android')}")
        p(f"Server {s.get('server')}, vooruit {s.get('lookahead_km')} km")
    if not ride.requests:
        p("Geen aanvragen in deze rit.")
        return
    timeline = [(r.at, "req", r) for r in ride.requests] + [(at, "event", text) for at, text in ride.events]
    timeline.sort(key=lambda x: x[0])
    previous = None
    for at, kind, item in timeline:
        stamp = at.strftime("%H:%M:%S")
        if kind == "event":
            p(f"{stamp}  {item}")
            continue
        state = _state(item.response, item.error)
        if show_all or state != previous:
            where = f"{item.lat:.5f},{item.lon:.5f} koers {item.query.get('bearing', '–')}"
            p(f"{stamp}  {state:28} {where}  {_describe(item.response)}")
        previous = state

    states = [_state(r.response, r.error) for r in ride.requests]
    known = [s for s in states if s != "?"]
    p()
    p(f"{len(ride.requests)} aanvragen, {ride.requests[0].at:%H:%M}–{ride.requests[-1].at:%H:%M}")
    if known:
        counts = Counter(s.split(" (")[0] for s in known)
        p("Status: " + ", ".join(f"{k} {v}" for k, v in counts.most_common()))
        roads = [s.split()[0] for s in known if s not in ("off_road", "fout", "awaiting_data")]
        switches = sum(1 for a, b in zip(roads, roads[1:], strict=False) if a != b)
        p(f"Wegwissels: {switches}; richting onbekend: {sum('onbekend' in s for s in known)}")
    durations = [r.duration_ms for r in ride.requests if r.duration_ms is not None]
    if durations:
        p(
            f"Aanvraagduur: mediaan {statistics.median(durations):.0f} ms, "
            f"max {max(durations):.0f} ms; fouten {sum(r.error is not None for r in ride.requests)}"
        )
    if ride.fixes:
        accuracy = [f["accuracy_m"] for f in ride.fixes if "accuracy_m" in f]
        skipped = Counter(f.get("skip") for f in ride.fixes if not f.get("used"))
        providers = Counter(f.get("provider") for f in ride.fixes)
        p(
            f"GPS: {len(ride.fixes)} posities ({dict(providers)}), nauwkeurigheid mediaan "
            f"{statistics.median(accuracy):.0f} m, overgeslagen {dict(skipped) or 0}"
            if accuracy
            else f"GPS: {len(ride.fixes)} posities"
        )


def main(argv: list[str] | None = None) -> None:
    parser = argparse.ArgumentParser(description="Een rit nalopen (opname van de app of add-onlog).")
    parser.add_argument("bestand", type=Path)
    parser.add_argument("--van", help="vanaf (bijv. '2026-12-09 08:15'), voor de add-onlog")
    parser.add_argument("--tot", help="tot en met")
    parser.add_argument("--opnieuw", action="store_true", help="opnieuw koppelen met de code van nu")
    parser.add_argument("--alles", action="store_true", help="elke aanvraag tonen")
    parser.add_argument("--data", type=Path, default=None, help="map met measurement.xml.gz en NWB")
    args = parser.parse_args(argv)
    sys.stdout.reconfigure(encoding="utf-8")  # type: ignore[union-attr]

    text_start = args.bestand.read_text("utf-8", errors="replace")[:1]
    ride = read_recording(args.bestand) if text_start == "{" else read_addon_log(args.bestand)
    if args.van or args.tot:
        lo = datetime.fromisoformat(args.van) if args.van else datetime.min
        hi = datetime.fromisoformat(args.tot) if args.tot else datetime.max
        ride.requests = [r for r in ride.requests if lo <= r.at <= hi]
        ride.events = [(at, e) for at, e in ride.events if lo <= at <= hi]
    if args.opnieuw:
        from ..settings import Settings

        rematch(ride, args.data or Settings().data_dir)
    report(ride, args.alles)


if __name__ == "__main__":
    main()
