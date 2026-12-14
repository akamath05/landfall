"""Parser for NOAA's HURDAT2 best-track format.

The file is a series of blocks. A header line names the storm and says how many
data lines follow:

    AL092022,                IAN,     40,
    20220928, 1905, L, HU, 26.7N,  82.2W, 130,  941, 150, 130, 100, 110, ...

Data line fields: date, time, record identifier (L = landfall), status, lat, lon,
max wind (kt), min pressure (mb), then 34/50/64 kt wind radii (nm) for the NE, SE,
SW and NW quadrants, then radius of max wind. -999 means missing.
"""

from datetime import datetime, timezone
from typing import Iterable, Iterator

MISSING = -999


def _coord(s: str) -> float:
    v = float(s[:-1])
    return -v if s[-1] in "SW" else v


def _num(s: str) -> int | None:
    v = int(s)
    return None if v == MISSING else v


def _radii(fields: list[str]) -> list[int] | None:
    vals = [int(f) for f in fields]
    return None if any(v == MISSING for v in vals) else vals


def parse(lines: Iterable[str]) -> Iterator[dict]:
    """Yield one dict per track point with its storm id and name attached."""
    storm_id = name = None
    remaining = 0
    for raw in lines:
        line = raw.strip()
        if not line:
            continue
        f = [x.strip() for x in line.rstrip(",").split(",")]
        if remaining == 0:
            storm_id, name, remaining = f[0], f[1], int(f[2])
            continue
        remaining -= 1
        t = datetime.strptime(f[0] + f[1], "%Y%m%d%H%M").replace(tzinfo=timezone.utc)
        has_radii = len(f) >= 20
        yield {
            "stormId": storm_id,
            "name": name,
            "time": t,
            "recordId": f[2],
            "status": f[3],
            "lat": _coord(f[4]),
            "lon": _coord(f[5]),
            "windKt": _num(f[6]),
            "pressureMb": _num(f[7]),
            "r34": _radii(f[8:12]) if has_radii else None,
            "r50": _radii(f[12:16]) if has_radii else None,
            "r64": _radii(f[16:20]) if has_radii else None,
        }
    if remaining:
        raise ValueError(f"{storm_id}: file ended {remaining} lines early")

