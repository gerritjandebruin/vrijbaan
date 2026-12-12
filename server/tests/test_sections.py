import json

import httpx
import pytest
from pytest import approx

from vrijbaan.sections import fetch_sections, parse_sections, sections_here

# Een rechte weg naar het oosten op 52° NB: knopen elke ~0,01° (≈ 685 m), traject van knoop 1 tot 4,
# verdeeld over twee wegdelen, met het begin als losse paal naast de weg.
LAT = 52.0
NODES = {i: (LAT, 5.0 + 0.01 * i) for i in range(1, 6)}


def overpass(**tags):
    way = lambda wid, ids: {  # noqa: E731
        "type": "way",
        "id": wid,
        "nodes": ids,
        "geometry": [{"lat": NODES[i][0], "lon": NODES[i][1]} for i in ids],
        "tags": {"ref": "N333", "oneway": "yes"},
    }
    return {
        "elements": [
            {
                "type": "relation",
                "id": 7,
                "tags": {"type": "enforcement", "enforcement": "average_speed", "maxspeed": "80", **tags},
                "members": [
                    {"type": "node", "ref": 100, "role": "from"},
                    {"type": "way", "ref": 11, "role": "section"},
                    {"type": "way", "ref": 12, "role": "section"},
                    {"type": "node", "ref": 4, "role": "to"},
                ],
            },
            way(11, [1, 2, 3]),
            way(12, [3, 4, 5]),
            {"type": "node", "id": 100, "lat": LAT + 0.0002, "lon": 5.01},
            {"type": "node", "id": 4, "lat": LAT, "lon": 5.04},
        ]
    }


def test_bouwt_de_route_van_begin_tot_eind_met_wegnummer_en_snelheid():
    (section,) = parse_sections(overpass(name="Trajectcontrole N333 rechts"))
    assert section.road == "N333"
    assert section.max_speed_kmh == 80
    assert len(section.points) == 4  # knoop 1 t/m 4; 5 ligt voorbij het eind
    assert section.length_km == approx(3 * 0.6856, rel=0.01)


def test_zonder_naam_heet_hij_naar_de_weg():
    (section,) = parse_sections(overpass())
    assert section.name == "Trajectcontrole N333"


def test_erin_alleen_in_de_rijrichting_van_het_traject():
    sections = parse_sections(overpass())
    (here,) = sections_here(sections, LAT + 0.0001, 5.025, bearing=88.0)
    assert here.is_here
    assert here.until_distance_km == approx(0.015 * 68.56, rel=0.02)
    assert sections_here(sections, LAT + 0.0001, 5.025, bearing=270.0) == []
    assert sections_here(sections, LAT + 0.0001, 5.025, bearing=None) == []


def test_naast_de_route_of_voorbij_het_eind_telt_niet():
    sections = parse_sections(overpass())
    assert sections_here(sections, LAT + 0.002, 5.025, bearing=90.0) == []  # ~220 m ernaast
    assert sections_here(sections, LAT, 5.045, bearing=90.0) == []


class _Failing(httpx.Client):
    def post(self, *args, **kwargs):
        raise httpx.ConnectError("geen netwerk")

    def get(self, *args, **kwargs):
        raise httpx.ConnectError("geen netwerk")


def _client(snapshot=None, overpass_data=None):
    """Een client die de kopie op GitHub (GET) en Overpass (POST) nadoet en bijhoudt wat er gevraagd is."""

    def handle(request: httpx.Request) -> httpx.Response:
        calls.append(request.method)
        data = snapshot if request.method == "GET" else overpass_data
        return httpx.Response(200, json=data) if data is not None else httpx.Response(404)

    calls: list[str] = []
    client = httpx.Client(transport=httpx.MockTransport(handle))
    client.calls = calls
    return client


def test_haalt_de_kopie_van_github_en_vraagt_overpass_niets(tmp_path, monkeypatch):
    monkeypatch.setattr("vrijbaan.sections.MIN_SECTIONS", 1)
    client = _client(snapshot=overpass(), overpass_data=None)
    assert len(fetch_sections(tmp_path / "t.json", max_age_seconds=0, client=client)) == 1
    assert client.calls == ["GET"]


def test_zonder_kopie_op_github_alsnog_overpass(tmp_path):
    client = _client(snapshot=None, overpass_data=overpass())
    assert len(fetch_sections(tmp_path / "t.json", max_age_seconds=0, client=client)) == 1
    assert client.calls == ["GET", "POST"]


def test_valt_terug_op_de_vorige_kopie_als_overpass_faalt(tmp_path):
    cache = tmp_path / "trajectcontroles.json"
    cache.write_text(json.dumps(overpass()), "utf-8")
    assert len(fetch_sections(cache, max_age_seconds=0, client=_Failing())) == 1
    with pytest.raises(httpx.ConnectError):
        fetch_sections(tmp_path / "leeg.json", max_age_seconds=0, client=_Failing())


def test_aaneensluitende_secties_worden_een_traject():
    from vrijbaan.sections import SectionAhead, merge_chain

    (section,) = parse_sections(overpass())  # 2,06 km lang
    merged = merge_chain(
        [
            SectionAhead(section, 0.0, 1.5, 2.06),  # erin, nog 1,5 km
            SectionAhead(section, 1.5, 3.56, 2.06),
            SectionAhead(section, 1.5, 3.5, 2.0),  # overlappend: telt niet mee
            SectionAhead(section, 9.0, 11.06, 2.06),  # verderop, los
        ]
    )
    assert [(m.distance_km, m.until_distance_km, m.section_count) for m in merged] == [
        (0.0, 3.56, 2),
        (9.0, 11.06, 1),
    ]
    assert merged[0].length_km == approx(2.06 + 2.06, rel=0.01)
