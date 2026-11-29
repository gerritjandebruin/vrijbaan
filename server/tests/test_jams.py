from pytest import approx

from vrijbaan.jams import ClosureCorrelator, JamDetector, TrafficJam
from vrijbaan.model import (
    Carriageway,
    ClosedLane,
    LocationTable,
    MatrixSignal,
    SignalAspect,
    SignalLocation,
    SiteLocation,
    SpeedMeasurement,
)

R, L = Carriageway.RIGHT, Carriageway.LEFT


def m(site_id, speed, flow=None):
    return SpeedMeasurement(site_id, speed, flow)


MEASUREMENTS = [
    # File op de A2 links: drie langzame punten tussen km 8.8 en 10.2.
    m("RWS01_MONIBAS_0021hrl0088ra", 23.0),
    m("RWS01_MONIBAS_0021hrl0095ra", 31.0),
    m("RWS01_MONIBAS_0021hrl0102ra", 42.0),
    # Zelfde weg, maar ver weg (gat > 2 km) en maar één punt: geen file.
    m("RWS01_MONIBAS_0021hrl0150ra", 20.0),
    m("RWS01_MONIBAS_0021hrl0110ra", 112.0),
    # Andere weg, rechterrijbaan: twee langzame punten = file.
    m("RWS01_MONIBAS_0091hrr0139ra", 15.0),
    m("RWS01_MONIBAS_0091hrr0148ra", 25.0),
    m("RWS01_MONIBAS_0091hrr0160ra", None),
    m("GEO01_EXOTISCH_ID", 10.0),
]


def test_clustert_langzame_meetpunten_per_weg_en_rijbaan_tot_files():
    jams = JamDetector().detect(MEASUREMENTS)
    assert len(jams) == 2
    a2 = next(j for j in jams if j.road == "A2")
    assert (a2.carriageway, a2.km_from, a2.km_to, a2.min_speed_kmh, a2.measurement_count) == (
        L,
        8.8,
        10.2,
        23.0,
        3,
    )
    assert a2.average_speed_kmh == approx(32.0)
    a9 = next(j for j in jams if j.road == "A9")
    assert (a9.carriageway, a9.km_from, a9.km_to) == (R, 13.9, 14.8)


def test_een_enkel_langzaam_punt_is_geen_file():
    assert all(j.km_from != 15.0 for j in JamDetector().detect(MEASUREMENTS))


def test_locatietabel_maakt_meetpunten_bruikbaar_die_de_heuristiek_niet_kent():
    table = LocationTable(
        {
            "PZH01_LUS_A4_R_412": SiteLocation(road="A4", carriageway=R, kilometer=41.2),
            "PZH01_LUS_A4_R_418": SiteLocation(road="A4", carriageway=R, kilometer=41.8),
        }
    )
    slow = [m("PZH01_LUS_A4_R_412", 18.0), m("PZH01_LUS_A4_R_418", 22.0)]
    assert JamDetector().detect(slow) == []
    (jam,) = JamDetector().detect(slow, table)
    assert (jam.road, jam.km_from, jam.km_to) == ("A4", 41.2, 41.8)


def test_lage_snelheid_zonder_verkeer_is_een_leeg_wegvak_geen_file():
    empty = [m("RWS01_MONIBAS_0021hrl0088ra", 0.0, 0), m("RWS01_MONIBAS_0021hrl0095ra", 1.0, 0)]
    assert JamDetector().detect(empty) == []
    queue = [m("RWS01_MONIBAS_0021hrl0088ra", 0.0, 120), m("RWS01_MONIBAS_0021hrl0095ra", 1.0, 80)]
    assert len(JamDetector().detect(queue)) == 1


def test_snelle_punten_vormen_nooit_een_file():
    fast = [m("RWS01_MONIBAS_0021hrl0088ra", 100.0), m("RWS01_MONIBAS_0021hrl0095ra", 95.0)]
    assert JamDetector().detect(fast) == []


# -- koppeling file ↔ afsluiting --


def closure(unit_id):
    return ClosedLane(MatrixSignal(unit_id, SignalAspect.RED_CROSS), SignalLocation.parse(unit_id))


def jam(road="A2", side=R, km_from=50.0, km_to=54.0):
    return TrafficJam(road, side, km_from, km_to, 20.0, 30.0, 4)


def test_vindt_afsluiting_verderop_op_de_rechterrijbaan():
    closures = [closure("A2 R 57.435 lane 1"), closure("A2 R 45.000 lane 1"), closure("A13 L 57.000 lane 1")]
    (result,) = ClosureCorrelator(5.0).correlate([jam()], closures)
    assert [c.signal.unit_id for c in result.closures_ahead] == ["A2 R 57.435 lane 1"]


def test_kijkt_op_de_linkerrijbaan_juist_naar_lagere_kilometers():
    closures = [closure("A2 L 46.500 lane 2"), closure("A2 R 57.435 lane 1")]
    (result,) = ClosureCorrelator(5.0).correlate([jam(side=L)], closures)
    assert [c.signal.unit_id for c in result.closures_ahead] == ["A2 L 46.500 lane 2"]


def test_afsluiting_binnen_de_file_telt_altijd_mee():
    (result,) = ClosureCorrelator().correlate([jam()], [closure("A2 R 52.000 lane 3")])
    assert len(result.closures_ahead) == 1


def test_afsluiting_op_de_andere_rijbaan_telt_niet_mee():
    own = ClosedLane(MatrixSignal("bord-rechts", SignalAspect.RED_CROSS), SignalLocation("A2", 52.0, 1, R))
    other = ClosedLane(MatrixSignal("bord-links", SignalAspect.RED_CROSS), SignalLocation("A2", 52.0, 1, L))
    (result,) = ClosureCorrelator().correlate([jam()], [own, other])
    assert [c.signal.unit_id for c in result.closures_ahead] == ["bord-rechts"]


def test_file_zonder_afsluiting_geeft_lege_lijst():
    (result,) = ClosureCorrelator().correlate([jam("A9", R, 10.0, 12.0)], [])
    assert result.closures_ahead == []
