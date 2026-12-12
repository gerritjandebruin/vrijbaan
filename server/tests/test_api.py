"""De API tegen een vaste stand, zonder netwerk."""

import time

from fastapi.testclient import TestClient

from vrijbaan.api import create_app
from vrijbaan.model import (
    Carriageway,
    LocationTable,
    MatrixSignal,
    SignalAspect,
    SignalLocation,
    SiteLocation,
    SpeedMeasurement,
    detect_closures,
)
from vrijbaan.places import PlaceIndex
from vrijbaan.settings import Settings
from vrijbaan.state import FeedState

R = Carriageway.RIGHT

# De A2 van west naar oost, km 10.0 tot 13.5 om de 700 m; oplopend naar het oosten.
SITES = {
    f"RWS01_MONIBAS_0021hrr{int(km * 10):04d}ra": SiteLocation("A2", R, km, 52.0, 5.0 + i * 0.01)
    for i, km in enumerate([10.0, 10.7, 11.4, 12.1, 12.8, 13.5])
}
PLACES = """\
S;1;A2;Amsterdam;Utrecht;1
P;A2;9.000;EXIT;5;Breukelen;1
P;A2;14.000;JUNCTION;;Oudenrijn;1
"""


def make_client():
    state = FeedState(Settings())
    state.places = PlaceIndex.parse(PLACES.splitlines())
    state.set_location_table(LocationTable(SITES))
    signals = [
        MatrixSignal("bord-1", SignalAspect.RED_CROSS, location=SignalLocation("A2", 12.5, 1, R)),
        MatrixSignal("bord-2", SignalAspect.SPEED_LIMIT, 50, location=SignalLocation("A2", 12.5, 2, R)),
    ]
    measurements = [
        SpeedMeasurement("RWS01_MONIBAS_0021hrr0121ra", 30.0, 600),
        SpeedMeasurement("RWS01_MONIBAS_0021hrr0128ra", 20.0, 500),
        SpeedMeasurement("RWS01_MONIBAS_0021hrr0107ra", 100.0, 900),
    ]
    from dataclasses import replace

    state.snapshot = replace(
        state.snapshot, signals=signals, closures=detect_closures(signals), updated_at=time.time()
    ).with_measurements(measurements)
    return TestClient(create_app(state, background=False))


def test_health_meldt_de_stand():
    with make_client() as client:
        body = client.get("/api/health").json()
    assert body["ready"]
    assert body["location_table_size"] == 6
    assert body["signals"] == 2


def test_ahead_geeft_positie_plaats_en_wat_er_aankomt():
    with make_client() as client:
        # Op km ~10.7, rijdend naar het oosten (oplopende km = rechterrijbaan).
        body = client.get("/api/ahead", params={"lat": 52.0, "lon": 5.01, "bearing": 90}).json()
    assert body["status"] == "on_road"
    assert body["position"]["road"] == "A2"
    assert body["position"]["carriageway"] == "R"
    assert body["place"]["towards"] == "Utrecht"
    assert body["place"]["label"] == "tussen afrit 5 Breukelen en knp. Oudenrijn"
    assert body["speed_here_kmh"] == 100
    assert body["speed_points"] and all(set(p) == {"km", "kmh"} for p in body["speed_points"])
    assert [p["km"] for p in body["speed_points"]] == sorted(p["km"] for p in body["speed_points"])
    types = [i["type"] for i in body["items"]]
    assert types == ["slow", "gantry"]
    gantry = body["items"][1]
    assert gantry["has_closure"]
    assert [lane["aspect"] for lane in gantry["lanes"]] == ["red_cross", "speed_limit"]
    assert gantry["km"] == 12.5
    assert body["tracker"] == {"road": "A2", "anchor_km": 10.7, "direction": "?"}


def test_de_tracker_van_de_client_bepaalt_de_rijrichting():
    with make_client() as client:
        # Zonder kompas, maar de vorige positie lag op km 10.0: de km loopt op, dus rechts.
        params = {"lat": 52.0, "lon": 5.01, "road": "A2", "anchor_km": 10.0, "direction": "?"}
        body = client.get("/api/ahead", params=params).json()
    assert body["tracker"]["direction"] == "R"
    assert body["position"]["carriageway"] == "R"


def test_naast_de_weg_is_off_road():
    with make_client() as client:
        assert client.get("/api/ahead", params={"lat": 52.1, "lon": 5.01}).json()["status"] == "off_road"


def test_naast_de_weg_blijft_de_tracker_staan():
    # Een tunnel of verbindingsboog mag de rijrichting niet wissen.
    with make_client() as client:
        params = {"lat": 52.1, "lon": 5.01, "road": "A2", "anchor_km": 10.4, "direction": "R"}
        body = client.get("/api/ahead", params=params).json()
    assert body["status"] == "off_road"
    assert body["tracker"] == {"road": "A2", "anchor_km": 10.4, "direction": "R"}


def test_alle_trajectcontroles_als_geojson():
    from vrijbaan.sections import Section

    client = make_client()
    state = client.app.state.feed
    state.sections = [
        Section(7, "Trajectcontrole A2 rechts", "A2", 100, None, ((52.0, 5.0), (52.0, 5.01)), (0.0, 685.6))
    ]
    body = client.get("/api/section_controls").json()
    assert body["type"] == "FeatureCollection"
    (feature,) = body["features"]
    assert feature["geometry"]["coordinates"] == [[5.0, 52.0], [5.01, 52.0]]
    assert feature["properties"]["max_speed_kmh"] == 100
    assert "OpenStreetMap" in body["attribution"]


def test_zonder_gegevens_wacht_de_server():
    state = FeedState(Settings())
    with TestClient(create_app(state, background=False)) as client:
        assert client.get("/api/ahead", params={"lat": 52.0, "lon": 5.0}).json()["status"] == "awaiting_data"


def test_overview_koppelt_files_aan_afsluitingen():
    with make_client() as client:
        body = client.get("/api/overview", params={"road": "a2"}).json()
    (jam,) = body["jams"]
    assert (jam["km_from"], jam["km_to"]) == (12.1, 12.8)
    assert jam["towards"] == "Utrecht"
    assert [c["sign_id"] for c in jam["closures"]] == ["bord-1"]
    assert [c["sign_id"] for c in body["closures"]] == ["bord-1"]
    # Oudenrijn ligt op km 14.0, precies 1,5 km verderop: nog net "bij".
    assert body["closures"][0]["near"]["label"] == "knp. Oudenrijn"


def test_route_geeft_meetpunten_in_rijrichting():
    with make_client() as client:
        up = client.get(
            "/api/route", params={"road": "A2", "carriageway": "R", "from_km": 10.5, "to_km": 13}
        ).json()
        down = client.get(
            "/api/route", params={"road": "A2", "carriageway": "R", "from_km": 13, "to_km": 10.5}
        ).json()
    assert [p["km"] for p in up["points"]] == [10.7, 11.4, 12.1, 12.8]
    assert [p["km"] for p in down["points"]] == [12.8, 12.1, 11.4, 10.7]


def test_afwijkende_matrixborden_in_een_traject():
    from vrijbaan.ahead import GantryAhead, LaneSign, RoadAhead
    from vrijbaan.api import _matrix_speeds
    from vrijbaan.position import RoadPosition
    from vrijbaan.sections import Section, SectionAhead

    section = Section(7, "A2", "A2", 100, None, ((52.0, 5.0), (52.0, 5.01)), (0.0, 3000.0))

    def gantry(at: float, speed: int | None) -> GantryAhead:
        aspect = SignalAspect.SPEED_LIMIT if speed else SignalAspect.BLANK
        return GantryAhead(at, at, 1, (LaneSign(1, aspect, speed),))

    def ahead(sign_here: int | None, *gantries: GantryAhead) -> RoadAhead:
        position = RoadPosition("A2", Carriageway.RIGHT, 50.0, 5.0)
        return RoadAhead(position, 5.0, None, sign_here, [], list(gantries))

    inside = SectionAhead(section, 0.0, 2.0, 3.0)
    # Alleen afwijkend en binnen het traject; een portaal ná het eind telt niet.
    road = ahead(None, gantry(0.5, 100), gantry(1.0, 70), gantry(1.5, None), gantry(2.5, 50))
    assert _matrix_speeds(inside, 100, road) == [70]
    # Het portaal achter je geldt nog als je erin zit.
    assert _matrix_speeds(inside, 100, ahead(90)) == [90]
    # Vóór het traject telt het portaal achter je niet.
    assert _matrix_speeds(SectionAhead(section, 1.0, 4.0, 3.0), 100, ahead(90)) == []
    assert _matrix_speeds(inside, 100, None) == []


def test_ahead_geeft_reden_bij_de_file_en_losse_incidenten():
    from dataclasses import replace

    from vrijbaan.incidents import IncidentKind, RoadIncident

    with make_client() as client:
        state = client.app.state.feed
        state.snapshot = replace(
            state.snapshot,
            incidents=[
                RoadIncident("A2", R, 13.0, 13.0, IncidentKind.ACCIDENT),
                RoadIncident("A2", R, 16.0, 16.0, IncidentKind.BREAKDOWN),
            ],
        )
        body = client.get("/api/ahead", params={"lat": 52.0, "lon": 5.005, "bearing": 90}).json()
    (stretch,) = [i for i in body["items"] if i["type"] == "slow"]
    assert (stretch["cause"], stretch["cause_label"]) == ("accident", "ongeval")
    assert [(i["kind"], i["label"]) for i in body["incidents"]] == [("breakdown", "pechgeval")]


def test_ahead_en_overzicht_geven_geplande_afsluitingen():
    from vrijbaan.planned import PlannedClosure

    with make_client() as client:
        state = client.app.state.feed
        now = time.time()
        state.planned = [
            PlannedClosure("A2", R, 13.0, 15.0, now + 3600, now + 7200, "carriagewayClosures"),
            PlannedClosure("A2", R, 30.0, 31.0, now + 20 * 3600, now + 22 * 3600, "roadClosed"),
        ]
        body = client.get("/api/ahead", params={"lat": 52.0, "lon": 5.005, "bearing": 90}).json()
        overview = client.get("/api/overview").json()
    (planned,) = body["planned"]
    assert planned["type"] == "planned" and not planned["active"]
    assert (planned["km"], planned["label"]) == (13.0, "rijbaan dicht")
    assert [(p["km_from"], p["label"]) for p in overview["planned"]] == [
        (13.0, "rijbaan dicht"),
        (30.0, "weg dicht"),
    ]


def test_ahead_geeft_bruggen_die_open_zijn():
    from vrijbaan.bridges import Bridge, Opening

    with make_client() as client:
        state = client.app.state.feed
        now = time.time()
        state.bridges = [Bridge("NLX001", "A2", 13.0, (Opening(now - 60, now + 300),))]
        body = client.get("/api/ahead", params={"lat": 52.0, "lon": 5.005, "bearing": 90}).json()
    (bridge,) = body["bridges"]
    assert bridge["type"] == "bridge" and bridge["is_open"]
    assert bridge["km"] == 13.0


def test_ahead_geeft_vertraging_per_file_en_in_totaal():
    with make_client() as client:
        body = client.get("/api/ahead", params={"lat": 52.0, "lon": 5.005, "bearing": 90}).json()
    (jam,) = [i for i in body["items"] if i["type"] == "slow"]
    # 700 m tegen gemiddeld 25 km/u in plaats van 100: 1,3 min.
    assert jam["delay_minutes"] == 1.3
    assert body["delay_minutes"] == 1.3


def test_ahead_geeft_de_wettelijke_maximumsnelheid():
    from vrijbaan.roads import RoadLine
    from vrijbaan.speedlimits import SpeedLimitIndex, build_rules

    with make_client() as client:
        state = client.app.state.feed
        lines = [RoadLine("2", "A2", R, ((52.0, 5.0, 10.0), (52.0, 5.05, 13.5)), 7)]
        record = {"wvk_id": 7, "maxshd": "100", "van": 0, "naar": 3500, "lengte": 3500, "kenm_richt": "B"}
        state.speed_limits = SpeedLimitIndex(build_rules([record], lines))
        body = client.get("/api/ahead", params={"lat": 52.0, "lon": 5.005, "bearing": 90}).json()
    assert (body["legal_speed_kmh"], body["legal_speed_note"]) == (100, None)
