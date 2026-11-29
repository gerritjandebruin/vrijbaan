from pytest import approx

from vrijbaan.model import Carriageway
from vrijbaan.ndw.vild import extract
from vrijbaan.places import PlaceIndex, PlaceKind
from vrijbaan.settings import DEFAULT_PLACES_FILE

# Uittreksel zoals generate-places het schrijft (A2 rond Utrecht, VILD 6.14.A).
CSV = """\
# commentaar
S;3105;A2;Utrecht;Amsterdam;-1
P;A2;49.300;EXIT;5;Breukelen;3105
P;A2;56.600;EXIT;6;Maarssen;3105
P;A2;58.275;EXIT;7;Utrecht-Centrum;3105
P;A2;60.650;STRUCTURE;;Leidsche Rijntunnel;3105
P;A2;64.250;JUNCTION;;Oudenrijn;3105
"""
index = PlaceIndex.parse(CSV.splitlines())


def test_labels_zoals_op_de_borden():
    labels = [index.nearest("A2", km).label for km in (49.3, 60.65, 64.25)]
    assert labels == ["afrit 5 Breukelen", "Leidsche Rijntunnel", "knp. Oudenrijn"]


def test_dichtstbijzijnde_punt_binnen_het_bereik():
    assert index.nearest("a2", 57.0).name == "Maarssen"
    assert index.nearest("A2", 70.0, max_km=2.0) is None
    assert index.nearest("A12", 57.0) is None


def test_op_de_linkerrijbaan_rijd_je_richting_amsterdam_van_maarssen_naar_breukelen():
    here = index.describe("A2", 52.0, Carriageway.LEFT)
    assert (here.towards, here.previous.name, here.next.name) == ("Amsterdam", "Maarssen", "Breukelen")


def test_op_de_rechterrijbaan_rijd_je_richting_utrecht():
    here = index.describe("A2", 52.0, Carriageway.RIGHT)
    assert (here.towards, here.previous.name, here.next.name) == ("Utrecht", "Breukelen", "Maarssen")


def test_zonder_rijrichting_geen_richtingnaam():
    assert index.describe("A2", 52.0, Carriageway.UNKNOWN).towards is None


def test_een_wegvak_wordt_omsloten_door_het_punt_ervoor_en_erna():
    before, after = index.between("A2", 57.0, 59.0, Carriageway.RIGHT)
    assert (before.name, after.name) == ("Maarssen", "Leidsche Rijntunnel")


def test_het_uittreksel_van_de_app_laadt():
    places = PlaceIndex.load(DEFAULT_PLACES_FILE)
    assert len(places) > 4000
    assert places.nearest("A2", 58.3).name == "Utrecht-Centrum"


# -- VILD --


def row(**fields):
    return fields


LAND = row(LOC_NR="50", LOC_TYPE="A3.0", FIRST_NAME="Nederland")
BELGIE = row(LOC_NR="51", LOC_TYPE="A3.0", FIRST_NAME="België")
GEMEENTE = row(LOC_NR="60", LOC_TYPE="A8.0", FIRST_NAME="Utrecht", AREA_REF="50")
SEGMENT = row(LOC_NR="3105", LOC_TYPE="L4.0", ROADNUMBER="A2", FIRST_NAME="Utrecht", SECND_NAME="Amsterdam")


def point(id_, type_, name, hecto, pos_off="0", exit_="", area="60", hecto_char=""):
    return row(
        LOC_NR=id_,
        LOC_TYPE=type_,
        ROADNUMBER="A2",
        FIRST_NAME=name,
        EXIT_NR=exit_,
        HSTART_POS=str(hecto + 5),
        HEND_POS=str(hecto - 5),
        HSTART_NEG="-1",
        HEND_NEG="-1",
        HECTO_CHAR=hecto_char,
        LIN_REF="3105",
        AREA_REF=area,
        POS_OFF=pos_off,
    )


def test_neemt_knooppunten_en_afritten_over_met_kilometer_en_richting_van_het_wegvak():
    # Positieve richting (POS_OFF) wijst van Maarssen naar Breukelen: km loopt af.
    rows = [
        LAND,
        BELGIE,
        GEMEENTE,
        SEGMENT,
        point("1", "P1.3", "Maarssen", 566, pos_off="2", exit_="6"),
        point("2", "P1.3", "Breukelen", 493, pos_off="3", exit_="5"),
        point("3", "P1.1", "Holendrecht", 358),
        point("4", "P1.14", "A2 vanuit Utrecht", 640, hecto_char="f"),
        point("5", "P1.3", "Lixhe", 12, area="51"),
    ]
    result = extract(rows)
    assert [p.name for p in result.places] == ["Holendrecht", "Breukelen", "Maarssen"]
    assert result.places[1].kilometer == approx(49.3)
    assert result.places[0].kind == PlaceKind.JUNCTION
    assert result.places[1].exit_number == "5"
    (segment,) = result.segments
    assert segment.km_increases_towards_to is False
