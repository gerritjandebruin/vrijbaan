from pytest import approx

from vrijbaan.model import Carriageway
from vrijbaan.position import RoadPosition
from vrijbaan.sections import load_sections, parse_sections, sections_ahead

R, L, U = Carriageway.RIGHT, Carriageway.LEFT, Carriageway.UNKNOWN
SECTIONS = parse_sections(
    """# commentaar
weg;rijbaan;van_km;tot_km;naam
A2;*;35.8;56.6;A2 Holendrecht - Maarssen
A7;L;19.0;28.1;A7 Hoorn - Purmerend
"""
)


def test_traject_voor_je_op_de_rechterrijbaan():
    (section,) = sections_ahead(SECTIONS, RoadPosition("A2", R, 30.0, 5.0), 20.0)
    assert (section.distance_km, section.until_distance_km) == (approx(5.8), approx(26.6))
    assert not section.is_here


def test_in_het_traject_op_de_linkerrijbaan_telt_de_rest_tot_het_eind():
    (section,) = sections_ahead(SECTIONS, RoadPosition("A2", L, 40.0, 5.0), 20.0)
    assert section.is_here
    assert section.until_distance_km == approx(4.2)


def test_traject_in_een_richting_geldt_niet_voor_de_andere():
    assert sections_ahead(SECTIONS, RoadPosition("A7", R, 18.0, 5.0), 20.0) == []
    assert len(sections_ahead(SECTIONS, RoadPosition("A7", L, 30.0, 5.0), 20.0)) == 1


def test_achter_je_te_ver_weg_of_onbekende_richting_telt_niet():
    assert sections_ahead(SECTIONS, RoadPosition("A2", R, 60.0, 5.0), 20.0) == []
    assert sections_ahead(SECTIONS, RoadPosition("A2", R, 10.0, 5.0), 20.0) == []
    assert sections_ahead(SECTIONS, RoadPosition("A2", U, 40.0, 5.0), 20.0) == []


def test_de_meegeleverde_lijst_is_leesbaar():
    sections = load_sections()
    assert len(sections) >= 10
    assert all(s.from_km < s.to_km for s in sections)
