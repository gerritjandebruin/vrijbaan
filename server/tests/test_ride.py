import io
import json

from vrijbaan.tools.ride import read_addon_log, read_recording, report


def _on_road(road, side, km):
    return {
        "status": "on_road",
        "direction_known": True,
        "position": {"road": road, "carriageway": side, "km": km, "distance_to_road_m": 3},
        "place": {"towards": "Amsterdam"},
        "items": [],
    }


def test_opname_van_de_app_wordt_een_tijdlijn_met_wissels_en_markering(tmp_path):
    lines = [
        {"t": "start", "ms": 1_765_000_000_000, "build": 42, "version": "0.2.0", "device": "Pixel"},
        {"t": "fix", "ms": 1_765_000_001_000, "lat": 52.0, "lon": 5.0, "accuracy_m": 4, "used": True},
        {
            "t": "ahead",
            "ms": 1_765_000_002_000,
            "query": "/api/ahead?lat=52.0&lon=5.0&bearing=0",
            "duration_ms": 80,
            "response": _on_road("A2", "L", 36.4),
        },
        {"t": "mark", "ms": 1_765_000_002_500},
        {
            "t": "ahead",
            "ms": 1_765_000_005_000,
            "query": "/api/ahead?lat=52.01&lon=4.99&bearing=270",
            "duration_ms": 120,
            "response": _on_road("A9", "R", 21.4),
        },
        {
            "t": "error",
            "ms": 1_765_000_008_000,
            "query": "/api/ahead?lat=52.02&lon=4.98",
            "message": "timeout",
        },
    ]
    path = tmp_path / "rit.jsonl"
    path.write_text("\n".join(json.dumps(x) for x in lines), "utf-8")
    out = io.StringIO()
    report(read_recording(path), show_all=False, out=out)
    text = out.getvalue()
    assert "Build 42" in text
    assert "MARKERING" in text
    assert "A2 L" in text and "A9 R" in text
    assert "Wegwissels: 1" in text
    assert "mediaan 100 ms" in text
    assert "fouten 1" in text


def test_addonlog_neemt_de_tijd_van_de_regel_ervoor(tmp_path):
    path = tmp_path / "addon.log"
    path.write_text(
        "2026-12-09 08:34:18,000 INFO vrijbaan.state: Ronde in 6.0 s\n"
        'INFO:     172.30.32.2:1 - "GET /api/ahead?lat=52.28607&lon=4.94923&bearing=269&road=A2&anchor_km=36.4'
        '&direction=%3F HTTP/1.1" 200 OK\n',
        "utf-8",
    )
    (request,) = read_addon_log(path).requests
    assert request.at.minute == 34
    assert request.query["road"] == "A2"
    assert request.bearing == 269.0
