"""Download raw public datasets into data/raw. Files that already exist are kept,
so a rebuild runs on the same inputs unless you delete them."""

import argparse
import csv
import io
import json
import time
from pathlib import Path

import requests

from .paths import RAW

FILES = {
    # NOAA NHC Atlantic best tracks (HURDAT2), 1851-2025.
    "hurdat2.txt": "https://www.nhc.noaa.gov/data/hurdat/hurdat2-1851-2025-092326.txt",
    # Every FEMA disaster declaration, one row per designated county.
    "fema_declarations.csv": "https://www.fema.gov/api/open/v2/DisasterDeclarationsSummaries.csv",
    # CMS Hospital General Information (addresses, type, ownership, rating).
    "cms_hospitals.csv": "https://data.cms.gov/provider-data/sites/default/files/resources/"
    "d3bf87c5505155f549d603688414f3c6_1793059553/Hospital_General_Information_2.csv",
    # Census cartographic county boundaries, 1:500k.
    "counties_500k.zip": "https://www2.census.gov/geo/tiger/GENZ2023/shp/cb_2023_us_county_500k.zip",
    # Census population estimates (vintage 2025). Puerto Rico's municipios are in a
    # separate file; its rows repeat per year.
    "county_population_2025.csv": "https://www2.census.gov/programs-surveys/popest/datasets/2020-2025/"
    "counties/totals/co-est2025-alldata.csv",
    "pr_population_2025.csv": "https://www2.census.gov/programs-surveys/popest/datasets/2020-2025/"
    "puerto-rico/asrh/cc-est2025-agesex-72.csv",
    # ZIP code centroids, fallback when an address does not geocode.
    "zcta_centroids.zip": "https://www2.census.gov/geo/docs/maps-data/data/gazetteer/2024_Gazetteer/"
    "2024_Gaz_zcta_national.zip",
}

SHELTERS_URL = "https://gis.fema.gov/arcgis/rest/services/NSS/FEMA_NSS/FeatureServer/5/query"
# Facility fields only; the layer also has contact names and phones, which we skip.
SHELTER_FIELDS = [
    "shelter_id", "shelter_name", "address_1", "city", "county_parish", "fips_code", "state", "zip",
    "facility_type", "evacuation_capacity", "post_impact_capacity", "ada_compliant",
    "wheelchair_accessible", "pet_accommodations_code", "generator_onsite", "latitude", "longitude",
    "in_100_yr_floodplain", "in_500_yr_floodplain", "in_surge_slosh_area", "shelter_status_code",
    "org_organization_name",
]

GEOCODER_URL = "https://geocoding.geo.census.gov/geocoder/locations/addressbatch"


def download(name: str, url: str) -> Path:
    path = RAW / name
    if path.exists():
        return path
    print(f"fetch {name}")
    with requests.get(url, stream=True, timeout=120) as r:
        r.raise_for_status()
        tmp = path.with_suffix(path.suffix + ".part")
        with open(tmp, "wb") as f:
            for chunk in r.iter_content(1 << 20):
                f.write(chunk)
        tmp.rename(path)
    return path


def fetch_shelters() -> Path:
    """FEMA National Shelter System facilities, paged through the ArcGIS REST API."""
    path = RAW / "fema_shelters.jsonl"
    if path.exists():
        return path
    print("fetch fema_shelters.jsonl")
    tmp = path.with_suffix(".part")
    offset, page = 0, 4000
    with open(tmp, "w") as out:
        while True:
            params = {
                "where": "1=1",
                "outFields": ",".join(SHELTER_FIELDS),
                "returnGeometry": "false",
                "orderByFields": "objectid",
                "resultOffset": offset,
                "resultRecordCount": page,
                "f": "json",
            }
            r = requests.get(SHELTERS_URL, params=params, timeout=120)
            r.raise_for_status()
            feats = r.json().get("features", [])
            for f in feats:
                out.write(json.dumps(f["attributes"]) + "\n")
            offset += len(feats)
            if len(feats) < page:
                break
    tmp.rename(path)
    print(f"  {offset} shelters")
    return path


def geocode_hospitals(batch: int = 1000) -> Path:
    """Geocode CMS hospital addresses with the Census batch geocoder.
    Output columns: facility_id, matched, match_type, lat, lon."""
    path = RAW / "hospitals_geocoded.csv"
    if path.exists():
        return path
    rows = []
    with open(RAW / "cms_hospitals.csv", newline="", encoding="utf-8-sig") as f:
        for r in csv.DictReader(f):
            rows.append([r["Facility ID"], r["Address"], r["City/Town"], r["State"], r["ZIP Code"]])
    results = []
    for i in range(0, len(rows), batch):
        chunk = rows[i:i + batch]
        buf = io.StringIO()
        csv.writer(buf).writerows(chunk)
        for attempt in range(3):
            try:
                r = requests.post(
                    GEOCODER_URL,
                    files={"addressFile": ("addresses.csv", buf.getvalue(), "text/csv")},
                    data={"benchmark": "Public_AR_Current"},
                    timeout=600,
                )
                r.raise_for_status()
                break
            except requests.RequestException:
                if attempt == 2:
                    raise
                time.sleep(5)
        for rec in csv.reader(io.StringIO(r.text)):
            # id, input, Match/No_Match/Tie, Exact/Non_Exact, matched address, "lon,lat", tiger id, side
            matched = len(rec) > 5 and rec[2] == "Match"
            lon, lat = (rec[5].split(",") if matched else ("", ""))
            results.append([rec[0], int(matched), rec[3] if matched else "", lat, lon])
        print(f"  geocoded {min(i + batch, len(rows))}/{len(rows)}")
    with open(path, "w", newline="") as f:
        w = csv.writer(f)
        w.writerow(["facility_id", "matched", "match_type", "lat", "lon"])
        w.writerows(results)
    return path


def main() -> None:
    ap = argparse.ArgumentParser(description="Download raw datasets into data/raw")
    ap.add_argument("--skip-geocode", action="store_true")
    args = ap.parse_args()
    RAW.mkdir(parents=True, exist_ok=True)
    for name, url in FILES.items():
        download(name, url)
    fetch_shelters()
    if not args.skip_geocode:
        geocode_hospitals()


if __name__ == "__main__":
    main()
