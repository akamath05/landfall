"""Census reference data read on the driver: county shapes and populations."""

import csv
import io
import zipfile
from pathlib import Path

import shapefile
from shapely.geometry import shape

from .geo import County

SQ_M_PER_SQ_MI = 2_589_988.11


def load_counties(shp_zip: Path) -> list[County]:
    out = []
    with shapefile.Reader(str(shp_zip)) as r:
        fields = [f[0] for f in r.fields[1:]]
        for sr in r.iterShapeRecords():
            rec = dict(zip(fields, sr.record))
            out.append(County(
                fips=rec["GEOID"],
                name=rec["NAME"],
                label=f'{rec["NAMELSAD"]}, {rec["STUSPS"]}',
                state=rec["STUSPS"],
                land_sq_mi=round(rec["ALAND"] / SQ_M_PER_SQ_MI, 1),
                geom=shape(sr.shape.__geo_interface__),
            ))
    return out


def load_population(counties: Path, puerto_rico: Path) -> dict[str, int]:
    """County FIPS -> July 2025 population estimate, Puerto Rico included."""
    pop = {}
    with open(counties, newline="", encoding="latin-1") as f:
        for r in csv.DictReader(f):
            if r["SUMLEV"] == "050":
                pop[r["STATE"] + r["COUNTY"]] = int(r["POPESTIMATE2025"])
    latest = {}
    with open(puerto_rico, newline="", encoding="latin-1") as f:
        for r in csv.DictReader(f):
            fips, year = "72" + r["MUNICIPIO"], int(r["YEAR"])
            if r["SUMLEV"] == "050" and year >= latest.get(fips, 0):
                latest[fips] = year
                pop[fips] = int(r["POPESTIMATE"])
    return pop


def extract_zcta(zip_path: Path, dest: Path) -> Path:
    """The ZIP centroid file ships zipped; Spark reads it as plain text."""
    out = dest / "zcta_centroids.tsv"
    if not out.exists():
        dest.mkdir(parents=True, exist_ok=True)
        with zipfile.ZipFile(zip_path) as z:
            name = z.namelist()[0]
            text = io.TextIOWrapper(z.open(name), encoding="utf-8").read()
        out.write_text(text)
    return out
