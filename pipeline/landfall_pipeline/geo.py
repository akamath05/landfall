"""Wind fields, storm swaths and county lookups."""

import math
from dataclasses import dataclass

import shapely
from shapely.geometry import Point, Polygon, mapping
from shapely.ops import unary_union
from shapely.strtree import STRtree

NM_PER_DEG_LAT = 60.0
BANDS = (34, 50, 64)


def wind_field(lat: float, lon: float, radii_nm: list[int] | None, step_deg: int = 10) -> Polygon | None:
    """Area that had winds of at least one band around one track point.

    HURDAT2 gives a radius per quadrant (NE, SE, SW, NW), so the shape is four
    quarter circles of different sizes. Returns None when every radius is zero.
    """
    if not radii_nm or max(radii_nm) <= 0:
        return None
    coslat = max(math.cos(math.radians(lat)), 0.1)
    ring = []
    for q, r in enumerate(radii_nm):
        # Quadrant q covers compass bearings [90q, 90q + 90].
        for b in range(90 * q, 90 * q + 91, step_deg):
            rad = math.radians(b)
            ring.append((lon + r * math.sin(rad) / (NM_PER_DEG_LAT * coslat),
                         lat + r * math.cos(rad) / NM_PER_DEG_LAT))
    poly = Polygon(ring)
    return poly if poly.is_valid else poly.buffer(0)


def swath(points: list[dict], band: int):
    """Everything a storm's band-kt winds passed over.

    Each 6-hour step is covered by the convex hull of the wind fields at both
    ends, and the swath is the union of those hulls.
    """
    key = f"r{band}"
    fields = [wind_field(p["lat"], p["lon"], p.get(key)) for p in points]
    pieces = []
    for a, b in zip(fields, fields[1:]):
        present = [f for f in (a, b) if f is not None]
        if present:
            pieces.append(unary_union(present).convex_hull)
    if not pieces and len(fields) == 1 and fields[0] is not None:
        pieces.append(fields[0])
    return unary_union(pieces) if pieces else None


@dataclass
class County:
    fips: str
    name: str
    label: str
    state: str
    land_sq_mi: float
    geom: object  # shapely geometry, full resolution


class CountyIndex:
    """Spatial index over county polygons for point-in-county and overlap queries."""

    def __init__(self, counties: list[tuple[str, bytes]]):
        self.fips = [c[0] for c in counties]
        self.geoms = [shapely.from_wkb(c[1]) for c in counties]
        for g in self.geoms:
            shapely.prepare(g)
        self.tree = STRtree(self.geoms)

    def county_at(self, lat: float | None, lon: float | None) -> str | None:
        if lat is None or lon is None:
            return None
        hits = self.tree.query(Point(lon, lat), predicate="intersects")
        return self.fips[hits[0]] if len(hits) else None

    def near(self, lat: float, lon: float, deg: float = 0.1) -> str | None:
        """County within ~deg of a point; landfall points sit on the coastline."""
        hit = self.county_at(lat, lon)
        if hit:
            return hit
        idx = self.tree.query_nearest(Point(lon, lat), max_distance=deg)
        return self.fips[idx[0]] if len(idx) else None

    def overlapping(self, geom) -> list[str]:
        return [self.fips[i] for i in self.tree.query(geom, predicate="intersects")]


def storm_swaths(points: list[dict], index: CountyIndex) -> list[dict]:
    """One entry per wind band the storm reached: its swath and the counties it touched."""
    out = []
    for band in BANDS:
        s = swath(points, band)
        if s is not None:
            out.append({"windKt": band, "geom": s, "counties": index.overlapping(s)})
    return out


def affected_counties(points: list[dict], index: CountyIndex) -> dict[str, int]:
    """County fips -> strongest wind band (34/50/64 kt) that reached it."""
    out: dict[str, int] = {}
    for sw in storm_swaths(points, index):
        for fips in sw["counties"]:
            out[fips] = sw["windKt"]
    return out


def to_geojson(geom, tolerance: float = 0.0) -> dict:
    if tolerance:
        geom = geom.simplify(tolerance, preserve_topology=True)
    geom = shapely.set_precision(geom, 1e-4)
    if geom.geom_type == "GeometryCollection":
        geom = unary_union([g for g in geom.geoms if g.geom_type in ("Polygon", "MultiPolygon")])
    return mapping(geom)
