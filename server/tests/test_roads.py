from pytest import approx

from vrijbaan.model import Carriageway
from vrijbaan.roads import _from_cache, _to_cache, parse_features


def feature(coords, begin=81.677, end=81.903, side="R", number="009", name="N9"):
    return {
        "properties": {
            "wegnummer": number,
            "wegnrHmp": name,
            "posTvWol": side,
            "beginkm": begin,
            "eindkm": end,
        },
        "geometry": {"type": "MultiLineString", "coordinates": [coords]},
    }


def test_kilometer_loopt_over_de_lengte_van_het_wegvak():
    # Drie punten op een rechte lijn naar het noorden; het middelste valt weg bij het vereenvoudigen.
    (line,) = parse_features([feature([[5.0, 52.0], [5.0, 52.001], [5.0, 52.002]], begin=10.0, end=10.2)])
    assert line.number == "9"
    assert line.name == "N9"
    assert line.carriageway == Carriageway.RIGHT
    assert [p[2] for p in line.points] == [10.0, 10.2]


def test_een_bocht_blijft_bewaard():
    (line,) = parse_features([feature([[5.0, 52.0], [5.002, 52.001], [5.0, 52.002]], begin=1.0, end=1.5)])
    assert len(line.points) == 3
    assert line.points[1][2] == approx(1.25, abs=0.01)


def test_aflopende_kilometrering_en_linkerzijde():
    (line,) = parse_features([feature([[5.0, 52.0], [5.0, 52.002]], begin=20.2, end=20.0, side="L")])
    assert line.carriageway == Carriageway.LEFT
    assert [p[2] for p in line.points] == [20.2, 20.0]


def test_wegvak_zonder_kilometer_telt_niet_mee():
    assert parse_features([feature([[5.0, 52.0], [5.0, 52.002]], begin=None)]) == []


def test_cache_heen_en_terug():
    lines = parse_features([feature([[5.0, 52.0], [5.002, 52.001], [5.0, 52.002]])])
    assert _from_cache(_to_cache(lines)) == lines
