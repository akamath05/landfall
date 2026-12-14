from shapely.geometry import Point, box

from landfall_pipeline import geo


def test_wind_field_extends_by_quadrant():
    # 60 nm NE, nothing much elsewhere: the field reaches ~1 degree north-east only.
    f = geo.wind_field(25.0, -80.0, [60, 6, 6, 6])
    assert f.contains(Point(-80.0 + 0.4, 25.0 + 0.4))
    assert not f.contains(Point(-80.0 - 0.4, 25.0 - 0.4))


def test_wind_field_none_without_winds():
    assert geo.wind_field(25.0, -80.0, [0, 0, 0, 0]) is None
    assert geo.wind_field(25.0, -80.0, None) is None


def test_swath_covers_path_between_points():
    pts = [
        {"lat": 25.0, "lon": -80.0, "r64": [30, 30, 30, 30]},
        {"lat": 25.0, "lon": -78.0, "r64": [30, 30, 30, 30]},
    ]
    s = geo.swath(pts, 64)
    assert s.contains(Point(-79.0, 25.0))  # midway, not inside either end's field
    assert not s.contains(Point(-79.0, 26.0))


def counties_index():
    west = box(-81, 24, -80, 26)
    east = box(-80, 24, -79, 26)
    far = box(-70, 24, -69, 26)
    return geo.CountyIndex([("00001", west.wkb), ("00002", east.wkb), ("00003", far.wkb)])


def test_county_lookup():
    idx = counties_index()
    assert idx.county_at(25.0, -80.5) == "00001"
    assert idx.county_at(25.0, -75.0) is None
    assert idx.near(25.0, -78.95) == "00002"


def test_affected_counties_keeps_strongest_band():
    pts = [
        {"lat": 25.0, "lon": -80.5, "r34": [90, 90, 90, 90], "r64": [10, 10, 10, 10]},
        {"lat": 25.0, "lon": -80.4, "r34": [90, 90, 90, 90], "r64": [10, 10, 10, 10]},
    ]
    hit = geo.affected_counties(pts, counties_index())
    assert hit == {"00001": 64, "00002": 34}
