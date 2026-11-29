from pytest import approx

from vrijbaan import geo
from vrijbaan.model import (
    Carriageway,
    LocationTable,
    MatrixSignal,
    MeasurementLocation,
    SignalAspect,
    SignalLocation,
    SiteLocation,
    detect_closures,
    parse_site_name,
)

R, L, U = Carriageway.RIGHT, Carriageway.LEFT, Carriageway.UNKNOWN


# -- geo --


def test_afstand_klopt_op_de_schaal_van_een_wegvak():
    assert geo.distance_meters(52.0, 5.0, 52.0, 5.01) == approx(685.0, abs=10)
    assert geo.distance_meters(52.0, 5.0, 52.01, 5.0) == approx(1113.0, abs=10)
    assert geo.distance_meters(52.0, 5.0, 52.0, 5.0) < 0.001


def test_kompasrichting_gebruikt_noord_als_nul_en_oost_als_negentig():
    assert geo.bearing_degrees(52.0, 5.0, 52.01, 5.0) == approx(0.0, abs=1)
    assert geo.bearing_degrees(52.0, 5.0, 52.0, 5.01) == approx(90.0, abs=1)
    assert geo.bearing_degrees(52.0, 5.0, 51.99, 5.0) == approx(180.0, abs=1)
    assert geo.bearing_degrees(52.0, 5.0, 52.0, 4.99) == approx(270.0, abs=1)


def test_hoekverschil_telt_om_de_noordgrens_heen():
    assert geo.angle_difference(350.0, 10.0) == approx(20.0)
    assert geo.angle_difference(10.0, 350.0) == approx(20.0)
    assert geo.angle_difference(0.0, 180.0) == approx(180.0)


# -- afsluitingen --

SIGNALS = [
    MatrixSignal("A2 R 57.435 lane 1", SignalAspect.RED_CROSS),
    MatrixSignal("A2 R 57.435 lane 2", SignalAspect.MERGE_LEFT),
    MatrixSignal("A2 R 57.435 lane 3", SignalAspect.SPEED_LIMIT, speed_limit_kmh=50),
    MatrixSignal("A13 L 12.100 lane 1", SignalAspect.BLANK),
    MatrixSignal("N201 R 5.200 lane 1", SignalAspect.RED_CROSS),
]


def test_detecteert_alleen_kruizen_en_pijlen():
    closures = detect_closures(SIGNALS)
    assert len(closures) == 3
    assert all(c.signal.aspect != SignalAspect.SPEED_LIMIT for c in closures)


def test_filtert_op_wegnummer_ongeacht_hoofdletters():
    closures = detect_closures(SIGNALS, road_filter="a2")
    assert len(closures) == 2
    assert all(c.location.road == "A2" for c in closures)


def test_sorteert_op_weg_kilometer_en_strook():
    closures = detect_closures(SIGNALS)
    assert [c.location.road for c in closures] == ["A2", "A2", "N201"]
    assert [c.location.lane for c in closures] == [1, 2, 1]


def test_markeert_alleen_rood_kruis_als_harde_afsluiting():
    assert [c.is_hard_closure for c in detect_closures(SIGNALS, road_filter="A2")] == [True, False]


def test_parseert_locatie_uit_unit_id():
    location = SignalLocation.parse("A2 R 57.435 lane 1")
    assert (location.road, location.kilometer, location.lane) == ("A2", 57.435, 1)


# -- locatietabel --


def test_tabel_wint_van_de_heuristiek_per_veld():
    table = LocationTable(
        {"RWS01_MONIBAS_0021hrl0088ra": SiteLocation(road="A2", carriageway=L, kilometer=9.0)}
    )
    assert table.resolve("RWS01_MONIBAS_0021hrl0088ra") == MeasurementLocation("A2", 9.0, L)


def test_heuristiek_vult_gaten_in_een_onvolledig_tabelrecord():
    table = LocationTable({"RWS01_MONIBAS_0091hrr0139ra": SiteLocation(carriageway=R)})
    assert table.resolve("RWS01_MONIBAS_0091hrr0139ra") == MeasurementLocation("A9", 13.9, R)


def test_tabel_kan_een_id_resolven_dat_de_heuristiek_niet_kent():
    table = LocationTable({"PZH01_LUS_A4_R": SiteLocation(road="A4", carriageway=R, kilometer=41.2)})
    assert table.resolve("PZH01_LUS_A4_R") == MeasurementLocation("A4", 41.2, R)
    assert MeasurementLocation.parse("PZH01_LUS_A4_R") is None


def test_lege_tabel_valt_volledig_terug_op_de_heuristiek():
    assert LocationTable().resolve("RWS01_MONIBAS_0021hrl0088ra") == MeasurementLocation("A2", 8.8, L)
    assert LocationTable().resolve("PZH01_LUS_KAAL") is None


def test_coordinaten_alleen_wanneer_beide_bekend_zijn():
    table = LocationTable(
        {"met": SiteLocation(latitude=52.0, longitude=4.9), "half": SiteLocation(latitude=52.0)}
    )
    assert table.coordinates("met") == (52.0, 4.9)
    assert table.coordinates("half") is None
    assert table.coordinates("onbekend") is None


def test_herleidt_weg_kilometer_en_rijbaan_uit_monibas_id():
    assert MeasurementLocation.parse("RWS01_MONIBAS_0021hrl0088ra") == MeasurementLocation("A2", 8.8, L)
    assert MeasurementLocation.parse("RWS01_MONIBAS_0091hrr0139ra") == MeasurementLocation("A9", 13.9, R)
    assert MeasurementLocation.parse("GEO01_EXOTISCH_ID") is None


# -- namen uit de configuratietabel (letterlijk uit de live tabel, 2026-08-28) --


def test_km_en_hmp_notatie_ook_met_spatie_in_het_wegnummer():
    assert parse_site_name("N470 km 15.391 Re") == SiteLocation("N470", R, 15.391, name="N470 km 15.391 Re")
    assert parse_site_name("N 207 hmp 33.5 Re") == SiteLocation("N207", R, 33.5, name="N 207 hmp 33.5 Re")
    assert parse_site_name("N 434 hmp 5.930 Li") == SiteLocation("N434", L, 5.93, name="N 434 hmp 5.930 Li")


def test_monibas_achtige_codes_als_naam():
    assert parse_site_name("058hrr074898") == SiteLocation("A58", R, 74.898, name="058hrr074898")
    assert parse_site_name("028HRL083312") == SiteLocation("A28", L, 83.312, name="028HRL083312")
    assert parse_site_name("010vwc025038") == SiteLocation("A10", U, 25.038, name="010vwc025038")


def test_trajectnamen_met_kale_kilometers_en_vastgeplakte_rijbaan():
    name = "N11 18.8Li tot N11 18.4Li"
    assert parse_site_name(name) == SiteLocation("N11", L, 18.8, name=name)
    name = "N446 4.8 tm N446 4.4"
    assert parse_site_name(name) == SiteLocation("N446", U, 4.8, name=name)
    name = "N207 tussen 23.6 en 23.2"
    assert parse_site_name(name) == SiteLocation("N207", U, 23.6, name=name)


def test_kruisende_wegnummers_worden_niet_als_kilometrering_gelezen():
    site = parse_site_name("N343 | Twenteweg (N341 - KanaalwegWest) - 8/9")
    assert site.road == "N343"
    assert site.kilometer is None
    ramp = parse_site_name("A30 L_van_21800_tot_21300")
    assert ramp.road == "A30"
    assert ramp.kilometer is None


def test_straatnamen_leveren_niets_op():
    site = parse_site_name("Hillelaan")
    assert site.road is None
    assert site.kilometer is None
    assert site.carriageway == U
