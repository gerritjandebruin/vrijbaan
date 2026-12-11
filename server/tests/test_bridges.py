"""Brugopeningen: per brug groeperen, aan de weg koppelen en vóór je tonen."""

from vrijbaan.bridges import HORIZON_SECONDS, Bridge, Opening, bridges_ahead, resolve_bridges
from vrijbaan.model import Carriageway, LocationTable, SiteLocation
from vrijbaan.ndw.situations import Situation
from vrijbaan.position import RoadMatcher, RoadPosition

R, L = Carriageway.RIGHT, Carriageway.LEFT
SITES = {
    f"RWS01_MONIBAS_0021hrr{int(km * 10):04d}ra": SiteLocation("A2", R, km, 52.0, 5.0 + i * 0.01)
    for i, km in enumerate([10.0, 10.7, 11.4, 12.1, 12.8, 13.5])
}


def opening(lat, lon, start, end, code="NLX001"):
    return Situation(
        "x",
        "GeneralNetworkManagement",
        "bridgeSwingInOperation",
        None,
        start,
        end,
        ((lat, lon),),
        None,
        True,
        code,
    )


def test_groepeert_per_brug_en_laat_bruggen_naast_de_weg_weg():
    matcher = RoadMatcher(LocationTable(SITES))
    bridges = resolve_bridges(
        [
            opening(52.0, 5.025, 200.0, 260.0),
            opening(52.0, 5.025, 100.0, 160.0),
            opening(52.0006, 5.03, 100.0, 160.0, code="NLX002"),  # ~70 m naast de weg
        ],
        matcher,
    )
    (bridge,) = bridges
    assert (bridge.code, bridge.road) == ("NLX001", "A2")
    assert [o.start for o in bridge.openings] == [100.0, 200.0]


def test_voor_je_als_hij_open_is_of_binnenkort_opengaat():
    bridge = Bridge("NLX001", "A2", 15.0, (Opening(1000.0, 1360.0), Opening(5000.0, 5360.0)))
    here = RoadPosition("A2", R, 10.0, 5.0)
    (soon,) = bridges_ahead([bridge], here, 20.0, now=1000.0 - HORIZON_SECONDS + 60)
    assert (soon.distance_km, soon.is_open, soon.opens_at) == (5.0, False, 1000.0)
    (now,) = bridges_ahead([bridge], here, 20.0, now=1100.0)
    assert now.is_open and now.closes_at == 1360.0
    # Ruim voor de volgende opening, achter je, of verder dan de lookahead: niet.
    assert bridges_ahead([bridge], here, 20.0, now=2000.0) == []
    assert bridges_ahead([bridge], RoadPosition("A2", L, 10.0, 5.0), 20.0, now=1100.0) == []
    assert bridges_ahead([bridge], here, 4.0, now=1100.0) == []
