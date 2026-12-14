import pytest

from landfall_pipeline import hurdat2

SAMPLE = """\
AL092022,                IAN,      3,
20220928, 1200,  , HU, 26.0N,  82.4W, 135,  937,  150,  130,  100,  110,   80,   60,   50,   60,   45,   40,   30,   35,   10
20220928, 1905, L, HU, 26.7N,  82.2W, 130,  941,  150,  130,  100,  110,   80,   60,   50,   60,   45,   40,   30,   35,   10
20220929, 0000,  , HU, 27.2N,  81.8W, 100,  952,  140,  120,   90,  100,   70,   50,   40,   50,   40,   30,   20,   30,   20
AL011900,            UNNAMED,      1,
19000901, 0000,  , TS, 15.0N,  42.0W,  35, -999, -999, -999, -999, -999, -999, -999, -999, -999, -999, -999, -999, -999, -999
"""


def test_parses_points_with_storm_header():
    pts = list(hurdat2.parse(SAMPLE.splitlines()))
    assert len(pts) == 4
    landfall = pts[1]
    assert landfall["stormId"] == "AL092022"
    assert landfall["name"] == "IAN"
    assert landfall["recordId"] == "L"
    assert landfall["time"].isoformat() == "2022-09-28T19:05:00+00:00"
    assert (landfall["lat"], landfall["lon"]) == (26.7, -82.2)
    assert landfall["r34"] == [150, 130, 100, 110]
    assert landfall["r64"] == [45, 40, 30, 35]


def test_missing_values_become_none():
    old = list(hurdat2.parse(SAMPLE.splitlines()))[-1]
    assert old["pressureMb"] is None
    assert old["r34"] is None
    assert old["windKt"] == 35


def test_truncated_block_is_an_error():
    lines = SAMPLE.splitlines()[:3]
    with pytest.raises(ValueError):
        list(hurdat2.parse(lines))
