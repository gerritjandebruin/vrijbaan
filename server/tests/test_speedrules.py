from datetime import datetime, timedelta

from vrijbaan.speedrules import AMSTERDAM, effective_speed


def at(day, hour, minute=0):
    # 2026-11-30 is een maandag.
    return datetime(2026, 11, 30, hour, minute, tzinfo=AMSTERDAM) + timedelta(days=day)


def test_avondregel_geldt_ook_na_middernacht():
    rule = "130 @ (19:00-06:00)"
    assert effective_speed(100, rule, at(0, 18, 59)).kmh == 100
    assert effective_speed(100, rule, at(0, 19, 0)).kmh == 130
    assert effective_speed(100, rule, at(1, 5, 59)).kmh == 130
    assert effective_speed(100, rule, at(1, 6, 0)).kmh == 100
    assert effective_speed(100, rule, at(0, 12)).note == "130 19:00-06:00, anders 100"


def test_regel_met_dagen():
    rule = "100 @ Mo-Fr 07:00-09:00"
    assert effective_speed(80, rule, at(0, 8)).kmh == 100
    assert effective_speed(80, rule, at(5, 8)).kmh == 80  # zaterdag


def test_voorwaarde_tussen_aanhalingstekens_laat_de_borden_beslissen():
    speed = effective_speed(80, '100 @ Mo-Fr 06:00-10:00,15:00-19:00 "bij grote verkeersdrukte"', at(0, 8))
    assert speed.kmh == 80
    assert speed.depends_on_signs
    assert "bij drukte" in speed.note


def test_zonder_regel_de_basissnelheid():
    assert effective_speed(80, None).kmh == 80
    assert effective_speed(80, None).note is None
