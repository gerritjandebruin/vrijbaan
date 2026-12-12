"""Geplande afsluitingen: alleen Rijkswaterstaat, gekoppeld aan de weg, en wat er vóór je dichtgaat."""

from pytest import approx

from vrijbaan.model import Carriageway, LocationTable, SiteLocation
from vrijbaan.ndw.situations import Situation
from vrijbaan.planned import PlannedClosure, parse_planned, planned_ahead, resolve_planned
from vrijbaan.position import RoadMatcher, RoadPosition

R, L = Carriageway.RIGHT, Carriageway.LEFT

# De A2 van west naar oost, km 10 tot 13.5; oplopend naar het oosten.
SITES = {
    f"RWS01_MONIBAS_0021hrr{int(km * 10):04d}ra": SiteLocation("A2", R, km, 52.0, 5.0 + i * 0.01)
    for i, km in enumerate([10.0, 10.7, 11.4, 12.1, 12.8, 13.5])
}


def situation(
    record_id="RWS01_M1_SHUTDOWN_D2", detail="carriagewayClosures", points=None, start=100.0, end=200.0
):
    points = points or ((52.0, 5.01), (52.0, 5.02), (52.0, 5.03))
    return Situation(
        record_id, "RoadOrCarriagewayOrLaneManagement", detail, None, start, end, points, None, True
    )


def test_koppelt_en_voegt_overlappende_samen():
    found = resolve_planned(
        [
            situation(points=((52.0, 5.01), (52.0, 5.02))),
            # Hetzelfde werk, een kwartier later begonnen volgens dit record.
            situation(points=((52.0, 5.02), (52.0, 5.03)), detail="roadClosed", start=1000.0),
            # Ander tijdvak: apart. En een lijn ver van de weg: weg.
            situation(points=((52.0, 5.04), (52.0, 5.05)), start=30_000.0, end=40_000.0),
            situation(points=((52.01, 5.01), (52.01, 5.02))),
        ],
        RoadMatcher(LocationTable(SITES)),
    )
    first, second = found
    assert (first.road, first.carriageway, first.kind) == ("A2", R, "roadClosed")
    assert (first.km_low, first.km_high) == (approx(10.7, abs=0.05), approx(12.1, abs=0.05))
    assert first.label == "weg dicht"
    assert (first.start, first.end) == (100.0, 200.0)
    assert second.start == 30_000.0


def test_alleen_rijkswaterstaat_en_alleen_dicht(monkeypatch):
    records = [
        situation(),
        situation(record_id="NDW03_625317_79a97_RSC_843669_AB"),  # gemeente: valt weg
        situation(detail="laneClosures"),  # een strook, niet de rijbaan
        situation(points=((52.0, 5.01),)),  # één punt: geen begin en eind
    ]
    monkeypatch.setattr("vrijbaan.planned.parse_situations", lambda source: records)
    assert parse_planned(b"") == [records[0]]


def closure(low, high, start, end, side=R):
    return PlannedClosure("A2", side, low, high, start, end, "carriagewayClosures")


def test_vooruit_alleen_binnen_drie_uur_en_op_jouw_rijbaan():
    here = RoadPosition("A2", R, 50.0, 5.0)
    now = 1_000_000.0
    found = planned_ahead(
        [
            closure(55.0, 57.0, now + 3600, now + 7200),  # over een uur dicht
            closure(52.0, 53.0, now - 60, now + 600),  # nu dicht
            closure(60.0, 61.0, now + 5 * 3600, now + 6 * 3600),  # te laat
            closure(54.0, 55.0, now, now + 600, side=L),  # andere rijbaan
            closure(45.0, 48.0, now, now + 600),  # achter je
        ],
        here,
        lookahead_km=20.0,
        now=now,
    )
    assert [(p.distance_km, p.until_distance_km) for p in found] == [(2.0, 3.0), (5.0, 7.0)]
    assert found[0].closure.active_at(now) and not found[1].closure.active_at(now)
    # Op de linkerrijbaan lopen de kilometers af.
    (left,) = planned_ahead(
        [closure(44.0, 46.0, None, None, side=L)], RoadPosition("A2", L, 50.0, 5.0), 20.0, now
    )
    assert (left.distance_km, left.until_distance_km) == (4.0, 6.0)
