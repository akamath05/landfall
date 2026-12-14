"""End to end: tiny hand-made versions of every raw file through build()."""

import csv
import json
import zipfile
from pathlib import Path

import pytest
import shapefile
from shapely.geometry import box

from landfall_pipeline.build import build
from landfall_pipeline.ontology import Ontology
from landfall_pipeline.refdata import load_population

ONTOLOGY = Path(__file__).resolve().parents[2] / "ontology" / "ontology.yaml"

COUNTIES = [
    # fips, name, state, polygon
    ("12071", "Lee", "FL", box(-82.5, 26.3, -81.5, 26.9)),
    ("12015", "Charlotte", "FL", box(-82.5, 26.9, -81.5, 27.5)),
    ("48201", "Harris", "TX", box(-95.8, 29.5, -94.9, 30.2)),
]

HURDAT = """\
AL092022,                IAN,      3,
20220928, 1200,  , HU, 26.0N,  82.4W, 135,  937,  150,  130,  100,  110,   80,   60,   50,   60,   45,   40,   30,   35,   10
20220928, 1905, L, HU, 26.7N,  82.2W, 130,  941,  150,  130,  100,  110,   80,   60,   50,   60,   45,   40,   30,   35,   10
20220929, 0000,  , HU, 27.2N,  81.8W, 100,  952,  140,  120,   90,  100,   70,   50,   40,   50,   40,   30,   20,   30,   20
AL011900,            UNNAMED,      1,
19000901, 0000,  , TS, 15.0N,  42.0W,  35, -999, -999, -999, -999, -999, -999, -999, -999, -999, -999, -999, -999, -999, -999
"""


def write_csv(path: Path, header: list[str], rows: list[list]):
    with open(path, "w", newline="") as f:
        w = csv.writer(f)
        w.writerow(header)
        w.writerows(rows)


@pytest.fixture(scope="module")
def raw(tmp_path_factory) -> Path:
    d = tmp_path_factory.mktemp("raw")
    (d / "hurdat2.txt").write_text(HURDAT)

    shp = d / "shp" / "counties"
    shp.parent.mkdir()
    with shapefile.Writer(str(shp), shapeType=shapefile.POLYGON) as w:
        for name in ("GEOID", "NAME", "NAMELSAD", "STUSPS"):
            w.field(name, "C", size=40)
        w.field("ALAND", "N", size=18)
        for fips, name, st, poly in COUNTIES:
            w.poly([list(poly.exterior.coords)[::-1]])
            w.record(fips, name, f"{name} County", st, 2_589_988)
    with zipfile.ZipFile(d / "counties_500k.zip", "w") as z:
        for ext in ("shp", "shx", "dbf"):
            z.write(f"{shp}.{ext}", f"counties.{ext}")

    write_csv(d / "county_population_2025.csv", ["SUMLEV", "STATE", "COUNTY", "POPESTIMATE2025"], [
        ["040", "12", "000", 1], ["050", "12", "071", 800_000], ["050", "12", "015", 200_000],
        ["050", "48", "201", 5_000_000],
    ])
    write_csv(d / "pr_population_2025.csv", ["SUMLEV", "MUNICIPIO", "NAME", "YEAR", "POPESTIMATE"], [
        ["050", "127", "San Juan Municipio", "1", 342_263], ["050", "127", "San Juan Municipio", "7", 329_737],
    ])

    write_csv(d / "cms_hospitals.csv", [
        "Facility ID", "Facility Name", "Address", "City/Town", "State", "ZIP Code", "County/Parish",
        "Hospital Type", "Hospital Ownership", "Emergency Services", "Hospital overall rating",
    ], [
        ["100012", "LEE MEMORIAL HOSPITAL", "2776 CLEVELAND AVE", "FORT MYERS", "FL", "33901", "LEE",
         "Acute Care Hospitals", "Government", "Yes", "3"],
        ["100047", "CHARLOTTE REGIONAL", "809 E MARION AVE", "PUNTA GORDA", "FL", "33950", "CHARLOTTE",
         "Acute Care Hospitals", "Proprietary", "No", "Not Available"],
    ])
    write_csv(d / "hospitals_geocoded.csv", ["facility_id", "matched", "match_type", "lat", "lon"], [
        ["100012", "1", "Exact", "26.63", "-81.87"],
        ["100047", "0", "", "", ""],
    ])
    with zipfile.ZipFile(d / "zcta_centroids.zip", "w") as z:
        z.writestr("zcta.txt", "GEOID\tALAND\tINTPTLAT\tINTPTLONG   \n33950\t1\t26.93\t-82.05\n")

    shelters = [
        {"shelter_id": 1, "shelter_name": "CYPRESS LAKE HIGH", "latitude": 26.55, "longitude": -81.90,
         "evacuation_capacity": 900, "generator_onsite": "YES", "shelter_status_code": "CLOSED"},
        {"shelter_id": 2, "shelter_name": "BAD COORDS", "latitude": 0.0, "longitude": 0.0,
         "evacuation_capacity": 10, "generator_onsite": " ", "shelter_status_code": "CLOSED"},
    ]
    with open(d / "fema_shelters.jsonl", "w") as f:
        for s in shelters:
            f.write(json.dumps(s) + "\n")

    header = [
        "femaDeclarationString", "disasterNumber", "state", "declarationType", "declarationDate",
        "incidentType", "declarationTitle", "ihProgramDeclared", "iaProgramDeclared",
        "paProgramDeclared", "hmProgramDeclared", "incidentBeginDate", "incidentEndDate",
        "tribalRequest", "fipsStateCode", "fipsCountyCode",
    ]
    ian = ["DR-4673-FL", "4673", "FL", "DR", "2022-09-29T00:00:00.000Z", "Hurricane", "HURRICANE IAN",
           "1", "1", "1", "1", "2022-09-27T00:00:00.000Z", "2022-11-04T00:00:00.000Z", "0", "12"]
    write_csv(d / "fema_declarations.csv", header, [
        ian + ["071"],
        ian + ["015"],
        ian + ["000"],
        ["FM-5000-TX", "5000", "TX", "FM", "2022-03-01T00:00:00.000Z", "Fire", "SOME FIRE",
         "0", "0", "1", "0", "2022-03-01T00:00:00.000Z", "", "0", "48", "201"],
    ])
    return d


@pytest.fixture(scope="module")
def built(spark, raw, tmp_path_factory):
    out = tmp_path_factory.mktemp("out")
    manifest = build(spark, raw, out, Ontology(ONTOLOGY))
    return out, manifest


def rows(out: Path, kind: str, name: str) -> list[dict]:
    result = []
    for part in sorted((out / kind / name).glob("part-*.json")):
        result += [json.loads(line) for line in part.read_text().splitlines()]
    return result


def test_object_counts(built):
    _, m = built
    assert m["objects"] == {
        "Storm": 2, "TrackPoint": 4, "WindSwath": 3, "County": 3, "Hospital": 2, "Shelter": 1, "Declaration": 1,
    }


def test_storm_impact(built):
    out, _ = built
    ian = next(s for s in rows(out, "objects", "Storm") if s["stormId"] == "AL092022")
    assert ian["label"] == "Ian (2022)"
    assert ian["peakCategory"] == 4
    assert ian["usLandfall"] is True
    assert ian["countiesAffected"] == 2
    assert ian["countiesHurricaneForce"] == 2
    assert ian["populationHurricaneForce"] == 1_000_000
    assert json.loads(ian["geometry"])["type"] == "LineString"

    links = {(l["to"], l["windKt"]) for l in rows(out, "links", "stormAffectsCounty")}
    assert links == {("12071", 64), ("12015", 64)}

    swaths = {s["swathId"]: s for s in rows(out, "objects", "WindSwath")}
    assert set(swaths) == {"AL092022-34", "AL092022-50", "AL092022-64"}
    assert swaths["AL092022-64"]["label"] == "Ian (2022) 64 kt winds"
    assert json.loads(swaths["AL092022-64"]["geometry"])["type"] in ("Polygon", "MultiPolygon")


def test_hospitals_geocoded_and_placed(built):
    out, m = built
    by_id = {h["hospitalId"]: h for h in rows(out, "objects", "Hospital")}
    assert by_id["100012"]["geocode"] == "address"
    assert by_id["100047"]["geocode"] == "zip"
    assert "rating" not in by_id["100047"]  # "Not Available" becomes null
    assert by_id["100012"]["status"] == "open"
    placed = {(l["from"], l["to"]) for l in rows(out, "links", "hospitalInCounty")}
    assert placed == {("100012", "12071"), ("100047", "12015")}
    assert m["quality"]["hospitalCountyMatchesCms"] == 2


def test_declaration_linked_to_storm_and_counties(built):
    out, _ = built
    decl = rows(out, "objects", "Declaration")[0]
    assert decl["declarationId"] == "DR-4673-FL"
    assert decl["programs"] == ["IH", "IA", "PA", "HM"]
    assert decl["countyCount"] == 2
    assert rows(out, "links", "declarationForStorm") == [{"from": "DR-4673-FL", "to": "AL092022"}]
    covered = {l["to"] for l in rows(out, "links", "declarationCoversCounty")}
    assert covered == {"12071", "12015"}


def test_shelter_without_county_is_dropped(built):
    _, m = built
    assert m["quality"]["sheltersDroppedNoCounty"] == 1


def test_population_includes_puerto_rico(raw):
    pop = load_population(raw / "county_population_2025.csv", raw / "pr_population_2025.csv")
    assert pop["12071"] == 800_000
    assert pop["72127"] == 329_737  # the latest year, not the 2020 base
    assert "12000" not in pop
