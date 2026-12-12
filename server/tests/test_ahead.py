from dataclasses import replace

from pytest import approx

from vrijbaan.ahead import GantryAhead, RoadAheadBuilder, RoadSpeed, SlowStretch, SpeedLevel
from vrijbaan.model import Carriageway, MatrixSignal, SignalAspect, SignalLocation
from vrijbaan.position import RoadPosition

R, L, U = Carriageway.RIGHT, Carriageway.LEFT, Carriageway.UNKNOWN
builder = RoadAheadBuilder(lookahead_km=20.0)
RIGHT = RoadPosition("A2", R, 50.0, 10.0)
LEFT = RoadPosition("A2", L, 50.0, 10.0)


def sign(km, lane, aspect, speed=None, side=R, road="A2"):
    return MatrixSignal(
        f"{road}-{side}-{km}-{lane}", aspect, speed, location=SignalLocation(road, km, lane, side)
    )


def speed(km, kmh, side=R):
    return RoadSpeed("A2", side, km, kmh)


def test_toont_portaal_voor_je_met_borden_per_strook_op_volgorde():
    ahead = builder.build(
        RIGHT,
        [
            sign(53.0, 2, SignalAspect.SPEED_LIMIT, 70),
            sign(53.0, 1, SignalAspect.RED_CROSS),
            sign(47.0, 1, SignalAspect.RED_CROSS),
        ],
        [],
    )
    (gantry,) = ahead.items
    assert isinstance(gantry, GantryAhead)
    assert gantry.distance_km == 3.0
    assert [lane.lane for lane in gantry.lanes] == [1, 2]
    assert gantry.has_closure
    assert gantry.speed_limit_kmh == 70


def test_op_de_linkerrijbaan_ligt_lagere_kilometrering_voor_je():
    ahead = builder.build(
        LEFT,
        [
            sign(48.0, 1, SignalAspect.SPEED_LIMIT, 90, side=L),
            sign(52.0, 1, SignalAspect.SPEED_LIMIT, 50, side=L),
        ],
        [],
    )
    assert [i.distance_km for i in ahead.items] == [2.0]


def test_borden_en_snelheden_van_de_andere_rijbaan_tellen_niet_mee():
    ahead = builder.build(
        RIGHT, [sign(53.0, 1, SignalAspect.RED_CROSS, side=L)], [speed(52.0, 20.0, L), speed(53.0, 20.0, L)]
    )
    assert ahead.items == []
    assert ahead.speed_here_kmh is None


def test_meetpunten_zonder_bekende_rijbaan_worden_genegeerd():
    assert builder.build(RIGHT, [], [speed(52.0, 20.0, U), speed(53.0, 20.0, U)]).items == []


def test_gelijke_opeenvolgende_portalen_worden_een_regel():
    signs = [
        s
        for km in (52.0, 52.6, 53.2)
        for s in (sign(km, 1, SignalAspect.SPEED_LIMIT, 70), sign(km, 2, SignalAspect.SPEED_LIMIT, 70))
    ]
    signs += [sign(54.0, 1, SignalAspect.BLANK), sign(55.0, 1, SignalAspect.SPEED_LIMIT, 70)]
    gantries = [i for i in builder.build(RIGHT, signs, []).items if isinstance(i, GantryAhead)]
    assert len(gantries) == 2
    assert gantries[0].gantry_count == 3
    assert gantries[0].distance_km == approx(2.0)
    assert gantries[0].until_distance_km == approx(3.2)
    # Een leeg portaal onderbreekt de reeks.
    assert gantries[1].distance_km == approx(5.0)


def test_een_extra_lege_strook_breekt_een_reeks_gelijke_portalen_niet():
    signs = [
        sign(52.0, 1, SignalAspect.RED_CROSS),
        sign(52.0, 2, SignalAspect.BLANK),
        sign(52.6, 1, SignalAspect.RED_CROSS),
        sign(52.6, 2, SignalAspect.BLANK),
        sign(52.6, 3, SignalAspect.BLANK),
    ]
    (gantry,) = builder.build(RIGHT, signs, []).items
    assert gantry.gantry_count == 2


def test_overal_dezelfde_snelheid_is_een_regel_ook_bij_een_ander_aantal_stroken():
    signs = [sign(52.0, lane, SignalAspect.SPEED_LIMIT, 80) for lane in (1, 2, 3)]
    signs += [sign(52.6, lane, SignalAspect.SPEED_LIMIT, 80) for lane in (1, 2, 3, 4)]
    signs += [sign(53.2, 1, SignalAspect.SPEED_LIMIT, 80), sign(53.2, 2, SignalAspect.SPEED_LIMIT, 80)]
    signs += [sign(53.2, 3, SignalAspect.BLANK)]
    # Een andere snelheid, of een strook met iets anders dan een snelheid, is wel een nieuwe regel.
    signs += [sign(54.0, lane, SignalAspect.SPEED_LIMIT, 70) for lane in (1, 2, 3)]
    signs += [sign(54.6, 1, SignalAspect.SPEED_LIMIT, 70), sign(54.6, 2, SignalAspect.MERGE_LEFT)]
    gantries = [i for i in builder.build(RIGHT, signs, []).items if isinstance(i, GantryAhead)]
    assert [(g.gantry_count, g.speed_limit_kmh) for g in gantries] == [(3, 80), (1, 70), (1, 70)]
    assert gantries[0].until_distance_km == approx(3.2)
    assert [lane.lane for lane in gantries[0].lanes] == [1, 2, 3]


def test_lege_portalen_verschijnen_niet_in_de_lijst():
    assert builder.build(RIGHT, [sign(52.0, 1, SignalAspect.BLANK)], []).items == []


def test_langzame_meetpunten_vormen_een_file_met_afstand_tot_de_staart():
    speeds = [speed(51.0, 110.0), speed(54.0, 40.0), speed(54.5, 30.0), speed(55.0, 20.0), speed(56.0, 100.0)]
    (jam,) = builder.build(RIGHT, [], speeds).items
    assert isinstance(jam, SlowStretch)
    assert jam.level == SpeedLevel.JAM
    assert jam.distance_km == 4.0
    assert jam.length_km == 1.0
    assert jam.average_speed_kmh == approx(30.0)
    assert jam.min_speed_kmh == 20.0


def test_een_file_krijgt_de_gemiddelde_snelheid_per_strook():
    speeds = [
        replace(speed(52.0, 40.0), lane_speeds=((1, 90.0), (2, 20.0))),
        replace(speed(52.5, 30.0), lane_speeds=((1, 70.0), (2, 10.0))),
    ]
    ahead = builder.build(RIGHT, [], speeds)
    (stretch,) = ahead.items
    assert stretch.lane_speeds == ((1, 80.0), (2, 15.0))


def test_een_los_langzaam_meetpunt_is_ruis():
    assert builder.build(RIGHT, [], [speed(54.0, 30.0), speed(55.0, 110.0)]).items == []


def test_sta_je_al_in_de_file_dan_is_de_afstand_nul():
    (jam,) = builder.build(RIGHT, [], [speed(49.5, 20.0), speed(50.2, 25.0), speed(51.0, 30.0)]).items
    assert jam.is_here
    assert jam.until_distance_km == 1.0


def test_snelheid_en_bord_hier_komen_van_het_dichtstbijzijnde_meetpunt_en_laatste_portaal():
    ahead = builder.build(
        RIGHT,
        [
            sign(49.2, 1, SignalAspect.SPEED_LIMIT, 100),
            sign(49.8, 1, SignalAspect.SPEED_LIMIT, 80),
            sign(51.0, 1, SignalAspect.SPEED_LIMIT, 50),
        ],
        [speed(49.0, 70.0), speed(50.1, 85.0)],
    )
    assert ahead.speed_here_kmh == 85.0
    assert ahead.sign_here_kmh == 80


def test_het_snelheidsprofiel_middelt_per_stuk_weg():
    ahead = builder.build(RIGHT, [], [speed(50.5, 100.0), speed(51.5, 80.0), speed(55.0, 40.0)])
    assert len(ahead.profile) == 10
    assert ahead.profile[0].average_speed_kmh == 90.0
    assert ahead.profile[1].average_speed_kmh is None
    assert ahead.profile[2].average_speed_kmh == 40.0


def test_meetpunten_los_met_alleen_het_dichtstbijzijnde_punt_achter_je():
    speeds = [speed(48.0, 90.0), speed(49.5, 70.0), speed(50.5, 100.0), speed(55.0, 40.0), speed(71.0, 99.0)]
    ahead = builder.build(RIGHT, [], speeds)
    assert ahead.points == ((approx(-0.5), 70.0), (approx(0.5), 100.0), (approx(5.0), 40.0))


def test_meetpunten_op_de_linkerrijbaan_op_volgorde_van_afstand():
    speeds = [speed(49.0, 80.0, L), speed(47.0, 30.0, L), speed(50.4, 100.0, L)]
    ahead = builder.build(LEFT, [], speeds)
    assert [d for d, _ in ahead.points] == [approx(-0.4), approx(1.0), approx(3.0)]


def test_zonder_bekende_rijrichting_geen_lijst():
    ahead = builder.build(replace(RIGHT, carriageway=U), [sign(53.0, 1, SignalAspect.RED_CROSS)], [])
    assert not ahead.direction_known
    assert ahead.items == []


def test_vertraging_rekent_per_stuk_met_het_gemiddelde_van_beide_lussen():
    from vrijbaan.ahead import delay_minutes

    # 2 km tegen 20 km/u is 6 min, tegen 100 km/u 1,2 min: 4,8 min vertraging.
    assert delay_minutes([(1.0, 20.0), (3.0, 20.0)]) == approx(4.8)
    # Wat achter je ligt telt niet; harder dan 100 levert niets op.
    assert delay_minutes([(-1.0, 20.0), (1.0, 20.0)]) == approx(2.4)
    assert delay_minutes([(0.0, 120.0), (5.0, 110.0)]) == 0.0
    # Eén stilstaande lus: niet sneller dan 5 km/u rekenen.
    assert delay_minutes([(0.0, 0.0), (1.0, 0.0)]) == approx(11.4)


def test_vertraging_rekent_tegen_de_maximumsnelheid_per_stuk():
    from vrijbaan.ahead import delay_minutes

    # 2 km tegen 20 km/u: tegen 130 is dat 6 - 0,92 = 5,08 min, tegen 80 6 - 1,5 = 4,5 min.
    assert delay_minutes([(1.0, 20.0), (3.0, 20.0)], [130.0]) == approx(5.077, abs=0.01)
    assert delay_minutes([(1.0, 20.0), (3.0, 20.0)], [80.0]) == approx(4.5)
    # Onbekend: 100. En 70 km/u op een weg met 80 is bijna niets, niet de 0,26 min van 100.
    assert delay_minutes([(1.0, 20.0), (3.0, 20.0)], [None]) == approx(4.8)
    assert delay_minutes([(0.0, 70.0), (1.0, 70.0)], [80.0]) == approx(0.107, abs=0.01)


def test_file_en_totaal_krijgen_de_vertraging():
    ahead = builder.build(
        RIGHT,
        [],
        [speed(53.0, 20.0), speed(54.0, 20.0), speed(55.0, 20.0), speed(56.0, 70.0), speed(57.0, 70.0)],
    )
    jam, slow = ahead.items
    assert isinstance(jam, SlowStretch) and jam.level == SpeedLevel.JAM
    assert jam.delay_minutes == approx(4.8)
    assert slow.delay_minutes == approx(60 / 70 - 0.6)
    assert ahead.delay_minutes == approx(jam.delay_minutes + slow.delay_minutes)


def test_vertraging_gebruikt_het_verkeersbord_als_dat_bekend_is():
    speeds = [speed(53.0, 20.0), speed(54.0, 20.0), speed(55.0, 20.0)]
    ahead = builder.build(RIGHT, [], speeds, limit_at=lambda km: 130.0 if km < 54.0 else None)
    (jam,) = ahead.items
    # 1 km tegen 130, 1 km tegen 100 (onbekend).
    assert jam.delay_minutes == approx((3 - 60 / 130) + (3 - 0.6))
