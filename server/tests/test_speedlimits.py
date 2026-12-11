"""Maximumsnelheden van RWS: koppelen aan de NWB-weglijn en opzoeken op weg, rijbaan en kilometer."""

from datetime import datetime

from vrijbaan.model import Carriageway
from vrijbaan.roads import RoadLine
from vrijbaan.speedlimits import AMSTERDAM, SpeedLimitIndex, build_rules

R, L, U = Carriageway.RIGHT, Carriageway.LEFT, Carriageway.UNKNOWN
DAY = datetime(2026, 12, 11, 12, 0, tzinfo=AMSTERDAM)
NIGHT = datetime(2026, 12, 11, 22, 0, tzinfo=AMSTERDAM)


def line(wvk, side, begin_km, end_km, number="2", name="A2"):
    return RoadLine(number, name, side, ((52.0, 5.0, begin_km), (52.01, 5.0, end_km)), wvk)


def record(wvk, kmh, van=0, naar=1000, lengte=1000, richting="B", begin=0, eind=0, alt=0):
    return {
        "wvk_id": wvk,
        "maxshd": str(kmh),
        "van": van,
        "naar": naar,
        "lengte": lengte,
        "kenm_richt": richting,
        "begintijd": begin,
        "eindtijd": eind,
        "maxshd_alt": alt,
    }


def test_tijdvak_100_overdag_130_s_avonds():
    index = SpeedLimitIndex(
        build_rules([record(1, 100, begin=6, eind=19, alt=130)], [line(1, R, 10.0, 11.0)])
    )
    day = index.at("A2", R, 10.5, DAY)
    assert (day.kmh, day.note) == (100, "6-19 u 100, anders 130")
    assert index.at("A2", R, 10.5, NIGHT).kmh == 130
    assert index.at("A2", L, 10.5, DAY).kmh is None
    assert index.at("A2", R, 12.0, DAY).kmh is None


def test_deel_van_een_wegvak_en_aflopende_hectometrering():
    # Wegvak op de linkerrijbaan van km 21 naar km 20; de eerste 300 m (km 21-20,7) is 80.
    rules = build_rules([record(2, 80, van=0, naar=300), record(2, 100, van=300)], [line(2, L, 21.0, 20.0)])
    index = SpeedLimitIndex(rules)
    assert index.at("A2", L, 20.9, DAY).kmh == 80
    assert index.at("A2", L, 20.2, DAY).kmh == 100


def test_richting_op_een_weg_met_een_lijn_voor_beide_richtingen():
    # H: met de digitaliseerrichting mee (km oplopend = rechts), T: ertegenin.
    lines = [line(3, U, 5.0, 6.0, number="9", name="N9")]
    rules = build_rules([record(3, 80, richting="H"), record(3, 60, richting="T")], lines)
    index = SpeedLimitIndex(rules)
    assert index.at("A9", R, 5.5, DAY).kmh == 80
    assert index.at("A9", L, 5.5, DAY).kmh == 60


def test_kortste_regel_wint_bij_overlap():
    rules = build_rules([record(4, 130), record(5, 100)], [line(4, R, 30.0, 40.0), line(5, R, 34.0, 35.0)])
    index = SpeedLimitIndex(rules)
    assert index.at("A2", R, 34.5, DAY).kmh == 100
    assert index.at("A2", R, 31.0, DAY).kmh == 130


def test_onbekend_wegvak_of_geen_getal_valt_weg():
    assert build_rules([record(9, 100), {**record(1, 100), "maxshd": "NVT"}], [line(1, R, 0.0, 1.0)]) == []
