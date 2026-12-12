"""Incidenten uit actueel_beeld: parsen, koppelen aan de weg en als reden bij files en afsluitingen."""

from dataclasses import replace
from datetime import UTC, datetime
from pathlib import Path

from pytest import approx

from vrijbaan.ahead import GantryAhead, RoadAheadBuilder, RoadSpeed, SlowStretch
from vrijbaan.incidents import IncidentKind, RoadIncident, kind_of, resolve_incidents
from vrijbaan.model import (
    Carriageway,
    LocationTable,
    MatrixSignal,
    SignalAspect,
    SignalLocation,
    SiteLocation,
)
from vrijbaan.ndw.situations import Situation, parse_situations
from vrijbaan.position import RoadMatcher, RoadPosition

R, L = Carriageway.RIGHT, Carriageway.LEFT
FIXTURE = Path(__file__).parent / "fixtures" / "actueel-beeld-sample.xml"


def test_parser_leest_type_tijd_en_locatie():
    accident, works, rerouting = parse_situations(FIXTURE.open("rb"))
    assert accident.record_type == "Accident"
    assert accident.points == ((52.135143, 5.0088854),)
    assert accident.bearing == 336
    assert accident.start == approx(datetime(2026, 12, 11, 20, 14, 30, 787324, tzinfo=UTC).timestamp())
    assert accident.end is None
    assert accident.main_carriageway
    assert works.detail == "laneClosures"
    assert works.cause == "roadMaintenance"
    assert len(works.points) == 3
    assert works.valid_at(works.start + 1) and not works.valid_at(works.end + 1)


def test_omleidingsroute_telt_niet_als_locatie():
    rerouting = parse_situations(FIXTURE.open("rb"))[2]
    assert rerouting.points == ((50.979046, 5.7844963),)
    assert not rerouting.main_carriageway


def situation(
    record_type, detail=None, cause=None, points=((52.0, 5.0),), bearing=90.0, start=None, end=None
):
    return Situation("x", record_type, detail, cause, start, end, points, bearing, True)


def test_soort_incident():
    assert kind_of(situation("Accident")) == IncidentKind.ACCIDENT
    assert kind_of(situation("VehicleObstruction", "brokenDownVehicle")) == IncidentKind.BREAKDOWN
    assert kind_of(situation("VehicleObstruction", "other")) == IncidentKind.VEHICLE
    assert kind_of(situation("VehicleObstruction", "vehicleOnWrongCarriageway")) == IncidentKind.WRONG_WAY
    assert kind_of(situation("RoadOrCarriagewayOrLaneManagement", "laneClosures", "roadMaintenance")) == (
        IncidentKind.ROADWORKS
    )
    # Een open spitsstrook en de file zelf zijn geen reden.
    assert kind_of(situation("RoadOrCarriagewayOrLaneManagement", "hardShoulderRunningInOperation")) is None
    assert kind_of(situation("AbnormalTraffic", "stationaryTraffic", "roadMaintenance")) is None


# De A2 van west naar oost, km 10 tot 13.5; oplopend naar het oosten.
SITES = {
    f"RWS01_MONIBAS_0021hrr{int(km * 10):04d}ra": SiteLocation("A2", R, km, 52.0, 5.0 + i * 0.01)
    for i, km in enumerate([10.0, 10.7, 11.4, 12.1, 12.8, 13.5])
}


def test_koppelt_punt_en_lijn_aan_weg_rijbaan_en_kilometer():
    matcher = RoadMatcher(LocationTable(SITES))
    found = resolve_incidents(
        [
            situation("Accident", points=((52.0, 5.025),), bearing=90.0),
            situation("MaintenanceWorks", points=((52.0, 5.01), (52.0, 5.02), (52.0, 5.03)), bearing=None),
            # Verlopen, en een punt ver van de weg: allebei weg.
            situation("Accident", points=((52.0, 5.02),), end=0.0),
            situation("Accident", points=((52.5, 5.02),)),
        ],
        matcher,
        now=1e9,
    )
    accident, works = found
    assert (accident.road, accident.carriageway, accident.kind) == ("A2", R, IncidentKind.ACCIDENT)
    assert accident.km_low == approx(11.75, abs=0.05)
    assert (works.km_low, works.km_high) == (approx(10.7, abs=0.05), approx(12.1, abs=0.05))


builder = RoadAheadBuilder(lookahead_km=20.0)
HERE = RoadPosition("A2", R, 50.0, 10.0)


def incident(km, kind, side=R, until=None):
    return RoadIncident("A2", side, km, until if until is not None else km, kind)


def jam(*kms):
    return [RoadSpeed("A2", R, km, 20.0) for km in kms]


def test_file_krijgt_de_reden_aan_de_kop():
    ahead = builder.build(HERE, [], jam(53.0, 53.5, 54.0), [incident(54.6, IncidentKind.ACCIDENT)])
    (stretch,) = ahead.items
    assert isinstance(stretch, SlowStretch)
    assert stretch.cause == IncidentKind.ACCIDENT
    assert ahead.incidents == ()


def test_ongeval_wint_van_werkzaamheden():
    ahead = builder.build(
        HERE,
        [],
        jam(53.0, 54.0),
        [incident(52.0, IncidentKind.ROADWORKS, until=56.0), incident(53.8, IncidentKind.BREAKDOWN)],
    )
    assert ahead.items[0].cause == IncidentKind.BREAKDOWN


def test_afsluiting_krijgt_de_reden_tot_2_km_erna():
    cross = MatrixSignal("b", SignalAspect.RED_CROSS, location=SignalLocation("A2", 53.0, 1, R))
    ahead = builder.build(HERE, [cross], [], [incident(54.5, IncidentKind.ROADWORKS)])
    (gantry,) = ahead.items
    assert isinstance(gantry, GantryAhead)
    assert gantry.cause == IncidentKind.ROADWORKS


def test_los_ongeval_staat_erbij_werkzaamheden_niet():
    ahead = builder.build(
        HERE,
        [],
        [],
        [
            incident(55.0, IncidentKind.ACCIDENT),
            incident(56.0, IncidentKind.ROADWORKS),
            incident(45.0, IncidentKind.BREAKDOWN),
            incident(57.0, IncidentKind.ACCIDENT, side=L),
        ],
    )
    (only,) = ahead.incidents
    assert (only.distance_km, only.kind) == (5.0, IncidentKind.ACCIDENT)


def test_spookrijder_staat_los_ook_in_een_file():
    ahead = builder.build(
        HERE,
        [],
        jam(53.0, 53.5, 54.0),
        [incident(53.5, IncidentKind.WRONG_WAY), incident(54.2, IncidentKind.ACCIDENT)],
    )
    (stretch,) = ahead.items
    assert stretch.cause == IncidentKind.ACCIDENT
    (loose,) = ahead.incidents
    assert (loose.kind, loose.kind.label) == (IncidentKind.WRONG_WAY, "spookrijder")


def test_spookrijder_zonder_rijbaan_geldt_voor_beide():
    # Beide rijbanen op dezelfde plek: zonder richting is niet te zeggen welke.
    both = {**SITES, **{k.replace("hrr", "hrl"): replace(v, carriageway=L) for k, v in SITES.items()}}
    matcher = RoadMatcher(LocationTable(both))
    found = resolve_incidents(
        [situation("VehicleObstruction", "vehicleOnWrongCarriageway", points=((52.0, 5.025),), bearing=None)],
        matcher,
        now=1e9,
    )
    assert sorted(i.carriageway for i in found) == sorted([R, L])
    assert {i.kind for i in found} == {IncidentKind.WRONG_WAY}
