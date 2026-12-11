from pytest import approx

from vrijbaan.jams import TrafficJam
from vrijbaan.model import (
    Carriageway,
    ClosedLane,
    LocationTable,
    MatrixSignal,
    SignalAspect,
    SignalLocation,
    SiteLocation,
)
from vrijbaan.position import AheadFinder, DirectionTracker, RoadMatcher, RoadPosition
from vrijbaan.roads import RoadLine

R, L, U = Carriageway.RIGHT, Carriageway.LEFT, Carriageway.UNKNOWN

# Een oost-west lopende weg met oplopende hectometrering naar het oosten; ~685 m tussen de meetpunten.
SITES = {
    "a2-1": SiteLocation("A2", R, 10.0, 52.0, 5.000, "A2 km 10.0 Re"),
    "a2-2": SiteLocation("A2", R, 10.7, 52.0, 5.010, "A2 km 10.7 Re"),
    "a2-3": SiteLocation("A2", R, 11.4, 52.0, 5.020, "A2 km 11.4 Re"),
    # Andere weg, 3 km naar het noorden: mag nooit gekozen worden.
    "n11-1": SiteLocation("N11", L, 3.0, 52.027, 5.010, "N11 km 3.0 Li"),
}
matcher = RoadMatcher(LocationTable(SITES))


def test_kiest_de_dichtstbijzijnde_weg_en_hectometrering():
    position = matcher.match(52.0001, 5.010, 90.0)
    assert position.road == "A2"
    assert position.kilometer == approx(10.7)
    assert position.distance_to_road_meters < 20.0


def test_rijrichting_mee_met_oplopende_kilometrering_is_de_rechterrijbaan():
    assert matcher.match(52.0001, 5.010, 90.0).carriageway == R


def test_rijrichting_tegen_de_kilometrering_in_is_de_linkerrijbaan():
    assert matcher.match(52.0001, 5.010, 270.0).carriageway == L


def test_zonder_kompasrichting_komt_de_rijbaan_uit_het_meetpunt_zelf():
    assert matcher.match(52.0001, 5.010, None).carriageway == R


def test_buiten_het_zoekbereik_geen_match():
    assert matcher.match(52.2, 5.010, 90.0) is None


def test_een_enkel_meetpunt_levert_geen_richting_maar_wel_een_positie():
    sparse = RoadMatcher(LocationTable({"los": SiteLocation("N9", U, 4.2, 52.0, 5.0)}))
    position = sparse.match(52.0, 5.0, 90.0)
    assert position.road == "N9"
    assert position.carriageway == U


def test_een_afritmeetpunt_wint_niet_van_een_hoofdrijbaanpunt_dat_bijna_even_dichtbij_ligt():
    ramp = {"afrit": SiteLocation("A2", U, 3.2, 52.0001, 5.0101, "002vwa003200")}
    position = RoadMatcher(LocationTable(SITES | ramp)).match(52.0001, 5.0101, 90.0)
    assert position.kilometer == approx(10.7, abs=0.02)
    assert position.carriageway == R


def test_tussen_twee_meetpunten_wordt_de_kilometer_geinterpoleerd():
    assert matcher.match(52.0, 5.01333, 90.0).kilometer == approx(10.933, abs=0.01)


def test_halverwege_twee_meetpunten_op_de_weg_is_nog_steeds_op_de_weg():
    position = matcher.match(52.0, 5.015, 90.0)
    assert position.kilometer == approx(11.05, abs=0.01)
    assert position.distance_to_road_meters < 1.0


def test_meer_dan_100_meter_naast_de_weg_is_geen_match():
    assert matcher.match(52.0015, 5.015, 90.0) is None
    assert matcher.match(52.0007, 5.015, 90.0).road == "A2"


def test_meetpunten_zonder_rijbaan_vormen_geen_lijn_als_er_hoofdrijbaanpunten_zijn():
    # Twee verbindingsbogen van de A4 ("?"); een lijn ertussen loopt precies over de A9 heen.
    sites = SITES | {
        "a4-boog-1": SiteLocation("A4", U, 4.6, 52.0005, 5.000, "004vwm0046"),
        "a4-boog-2": SiteLocation("A4", U, 4.8, 52.0005, 5.020, "004vwm0048"),
        "a4-hr-1": SiteLocation("A4", R, 4.6, 52.010, 5.000, "A4 km 4.6 Re"),
        "a4-hr-2": SiteLocation("A4", R, 4.9, 52.010, 5.004, "A4 km 4.9 Re"),
    }
    assert RoadMatcher(LocationTable(sites)).match(52.0004, 5.013, 90.0).road == "A2"


def test_bij_een_knooppunt_blijf_je_op_de_weg_waar_je_al_op_zat():
    # Twee wegen 16 m uit elkaar; je rijdt er precies tussenin.
    sites = SITES | {
        "a9-1": SiteLocation("A9", R, 21.0, 52.0003, 5.000, "A9 km 21.0 Re"),
        "a9-2": SiteLocation("A9", R, 21.7, 52.0003, 5.010, "A9 km 21.7 Re"),
    }
    two = RoadMatcher(LocationTable(sites))
    assert two.match(52.00015, 5.005, 90.0, current_road="A2").road == "A2"
    assert two.match(52.00015, 5.005, 90.0, current_road="A9").road == "A9"


def test_dwars_op_de_weglijn_rijden_verliest_van_een_weg_in_je_rijrichting():
    sites = SITES | {
        # Noord-zuid lopende weg die de A2 bij km 10.7 kruist.
        "n1-1": SiteLocation("N1", R, 1.0, 51.996, 5.0105, "N1 km 1.0 Re"),
        "n1-2": SiteLocation("N1", R, 1.9, 52.004, 5.0105, "N1 km 1.9 Re"),
    }
    crossing = RoadMatcher(LocationTable(sites))
    assert crossing.match(52.0001, 5.0103, 90.0).road == "A2"
    assert crossing.match(52.0001, 5.0103, 0.0).road == "N1"


def test_op_een_n_weg_met_meetpunten_kilometers_uit_elkaar_blijf_je_op_de_weg():
    sparse = RoadMatcher(
        LocationTable(
            {
                "n9-1": SiteLocation("A9", R, 77.7, 52.00, 5.0, "GEO0B_R_1"),
                "n9-2": SiteLocation("A9", R, 80.1, 52.02, 5.0, "GEO0B_Z_2"),
            }
        )
    )
    position = sparse.match(52.01, 5.0012, 0.0)
    assert position.road == "A9"
    assert position.kilometer == approx(78.9, abs=0.05)
    # Een kruisende weg die toevallig in de buurt komt, koppelt niet aan dat lange lijnstuk.
    assert sparse.match(52.01, 5.0012, 90.0) is None


def test_nwb_weglijn_heeft_voorrang_en_krijgt_de_naam_uit_de_tabel():
    # De tabel kent de N9 als "A9" met één los meetpunt; het NWB heeft de echte weg met een bocht.
    table = LocationTable({"los": SiteLocation("A9", R, 80.0, 52.02, 5.0, "GEO0B_R_1")})
    line = RoadLine("9", "N9", R, ((52.00, 5.0, 78.0), (52.01, 5.01, 79.3), (52.02, 5.0, 80.6)))
    nwb = RoadMatcher(table, network=[line])
    position = nwb.match(52.01, 5.0099, 45.0)
    assert position.road == "A9"
    assert position.kilometer == approx(79.3, abs=0.02)
    assert position.carriageway == R
    assert nwb.match(52.01, 5.0099, 225.0).carriageway == L


# -- rijrichting uit de hectometrering --


def at(km, road="A2"):
    return RoadPosition(road, U, km, 5.0)


def test_oplopende_hectometrering_is_de_rechterrijbaan():
    tracker = DirectionTracker()
    tracker.update(at(10.0))
    assert tracker.update(at(10.1)) == U
    assert tracker.update(at(10.4)) == R


def test_aflopende_hectometrering_is_de_linkerrijbaan():
    tracker = DirectionTracker()
    tracker.update(at(10.0))
    assert tracker.update(at(9.5)) == L


def test_stilstaan_houdt_de_laatste_richting_vast():
    tracker = DirectionTracker()
    tracker.update(at(10.0))
    tracker.update(at(10.5))
    assert tracker.update(at(10.5)) == R
    assert tracker.update(at(10.45)) == R


def test_een_andere_weg_begint_opnieuw():
    tracker = DirectionTracker()
    tracker.update(at(10.0))
    tracker.update(at(10.5))
    assert tracker.update(at(30.0, road="A12")) == U


def test_een_grote_sprong_op_dezelfde_weg_begint_opnieuw():
    tracker = DirectionTracker(road="A2", anchor_km=10.0, direction=R)
    assert tracker.update(at(9.0)) == L
    assert tracker.update(at(30.0)) == U


def test_toestand_van_de_client_wordt_voortgezet():
    tracker = DirectionTracker(road="A2", anchor_km=10.0, direction=R)
    assert tracker.update(at(10.1)) == R
    assert tracker.update(at(9.6)) == L


# -- vóór je --

finder = AheadFinder(lookahead_km=10.0)
HERE = RoadPosition("A2", R, 50.0, 12.0)


def closure(unit_id, km, side, road="A2"):
    return ClosedLane(MatrixSignal(unit_id, SignalAspect.RED_CROSS), SignalLocation(road, km, 1, side))


def jam(km_from, km_to, side=R):
    return TrafficJam("A2", side, km_from, km_to, 20.0, 30.0, 3)


def test_op_de_rechterrijbaan_ligt_hogere_kilometrering_voor_je():
    ahead = finder.closures_ahead(
        HERE, [closure("voor-3km", 53.0, R), closure("achter", 47.0, R), closure("te-ver", 65.0, R)]
    )
    assert [a.closure.signal.unit_id for a in ahead] == ["voor-3km"]
    assert ahead[0].distance_km == 3.0


def test_op_de_linkerrijbaan_ligt_lagere_kilometrering_voor_je():
    position = RoadPosition("A2", L, 50.0, 12.0)
    ahead = finder.closures_ahead(position, [closure("voor-2km", 48.0, L), closure("achter", 53.0, L)])
    assert [a.closure.signal.unit_id for a in ahead] == ["voor-2km"]
    assert ahead[0].distance_km == 2.0


def test_afsluiting_op_de_andere_rijbaan_telt_niet_mee():
    assert finder.closures_ahead(HERE, [closure("andere-kant", 53.0, L)]) == []


def test_zonder_bekende_rijrichting_kijken_we_beide_kanten_op():
    position = RoadPosition("A2", U, 50.0, 12.0)
    ahead = finder.closures_ahead(position, [closure("voor", 53.0, R), closure("achter", 48.0, L)])
    assert [a.closure.signal.unit_id for a in ahead] == ["achter", "voor"]
    assert [a.distance_km for a in ahead] == [2.0, 3.0]


def test_sorteert_op_afstand_dichtstbij_eerst():
    ahead = finder.closures_ahead(
        HERE, [closure("ver", 58.0, R), closure("dichtbij", 51.0, R), closure("midden", 54.0, R)]
    )
    assert [a.closure.signal.unit_id for a in ahead] == ["dichtbij", "midden", "ver"]


def test_een_file_waar_je_middenin_staat_heeft_afstand_nul():
    (ahead,) = finder.jams_ahead(HERE, [jam(48.0, 52.0)])
    assert ahead.distance_km == 0.0
    assert ahead.is_already_in_jam


def test_een_file_verderop_meet_tot_de_staart_van_de_file():
    (ahead,) = finder.jams_ahead(HERE, [jam(54.0, 57.0)])
    assert ahead.distance_km == 4.0
    assert not ahead.is_already_in_jam


def test_files_achter_je_tellen_niet_mee():
    assert finder.jams_ahead(HERE, [jam(40.0, 45.0)]) == []


def test_andere_weg_telt_nooit_mee():
    assert finder.closures_ahead(HERE, [closure("a4", 52.0, R, road="A4")]) == []
