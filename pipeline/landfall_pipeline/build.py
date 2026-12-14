"""Spark job: raw public files in data/raw -> object and link datasets in data/out.

Each object type and link type in ontology.yaml becomes one folder of JSON-lines
files. manifest.json records row counts for every input and output.
"""

import json
import os
import shutil
import sys
import time
from pathlib import Path

from pyspark.sql import DataFrame, SparkSession
from pyspark.sql import functions as F
from pyspark.sql import types as T

from . import geo, hurdat2, refdata
from .names import title_case
from .fetch import SHELTER_FIELDS
from .ontology import Ontology
from .paths import ONTOLOGY, OUT, RAW

STORM_INCIDENTS = ["Hurricane", "Tropical Storm", "Tropical Depression", "Coastal Storm"]
COUNTY_SIMPLIFY_DEG = 0.005
SWATH_SIMPLIFY_DEG = 0.01

POINT_SCHEMA = T.StructType([
    T.StructField("stormId", T.StringType()),
    T.StructField("name", T.StringType()),
    T.StructField("time", T.TimestampType()),
    T.StructField("recordId", T.StringType()),
    T.StructField("status", T.StringType()),
    T.StructField("lat", T.DoubleType()),
    T.StructField("lon", T.DoubleType()),
    T.StructField("windKt", T.IntegerType()),
    T.StructField("pressureMb", T.IntegerType()),
    T.StructField("r34", T.ArrayType(T.IntegerType())),
    T.StructField("r50", T.ArrayType(T.IntegerType())),
    T.StructField("r64", T.ArrayType(T.IntegerType())),
])

SHELTER_NUMERIC = {
    "shelter_id": T.LongType(), "evacuation_capacity": T.LongType(), "post_impact_capacity": T.LongType(),
    "latitude": T.DoubleType(), "longitude": T.DoubleType(),
}
SHELTER_SCHEMA = T.StructType(
    [T.StructField(f, SHELTER_NUMERIC.get(f, T.StringType())) for f in SHELTER_FIELDS]
)

# Python UDFs run in worker processes; each worker builds the county index once
# per broadcast from the list of (fips, WKB) pairs.
_index: tuple[object, geo.CountyIndex] | None = None


def _county_index(bc) -> geo.CountyIndex:
    global _index
    if _index is None or _index[0] is not bc:
        _index = (bc, geo.CountyIndex(bc.value))
    return _index[1]


def county_at(bc, lat, lon):
    return _county_index(bc).county_at(lat, lon)


def county_near(bc, lat, lon):
    return _county_index(bc).near(lat, lon)


def swaths_for(bc, track):
    pts = [p.asDict() for p in track]
    return [
        (s["windKt"], json.dumps(geo.to_geojson(s["geom"], SWATH_SIMPLIFY_DEG)), s["counties"])
        for s in geo.storm_swaths(pts, _county_index(bc))
    ]


SWATHS_TYPE = T.ArrayType(T.StructType([
    T.StructField("windKt", T.IntegerType()),
    T.StructField("geometry", T.StringType()),
    T.StructField("counties", T.ArrayType(T.StringType())),
]))


def spark_session() -> SparkSession:
    # Workers must run the same Python as the driver.
    os.environ.setdefault("PYSPARK_PYTHON", sys.executable)
    return (
        SparkSession.builder.appName("landfall")
        .master(os.environ.get("SPARK_MASTER", "local[*]"))
        .config("spark.sql.session.timeZone", "UTC")
        .config("spark.sql.shuffle.partitions", "8")
        .config("spark.sql.execution.pythonUDF.arrow.enabled", "false")
        .config("spark.ui.enabled", "false")
        .getOrCreate()
    )


def try_int(col: str):
    return F.expr(f"try_cast(`{col}` as int)")


def yes_no(col: str):
    return F.when(F.col(col) == "YES", True).when(F.col(col) == "NO", False)


def category(wind, status):
    """Saffir-Simpson category; 0 below hurricane strength."""
    return (
        F.when(status != "HU", 0)
        .when(wind >= 137, 5).when(wind >= 113, 4).when(wind >= 96, 3)
        .when(wind >= 83, 2).when(wind >= 64, 1).otherwise(0)
    )


def titled(col) -> F.Column:
    return F.udf(lambda s: title_case(s), T.StringType())(col)


def build_counties(spark, counties, population) -> DataFrame:
    rows = []
    for c in counties:
        rp = c.geom.representative_point()
        rows.append((
            c.fips, c.name, c.label, c.state, population.get(c.fips), c.land_sq_mi,
            round(rp.y, 5), round(rp.x, 5),
            json.dumps(geo.to_geojson(c.geom, COUNTY_SIMPLIFY_DEG)),
        ))
    cols = ["fips", "name", "label", "state", "population", "landAreaSqMi", "lat", "lon", "geometry"]
    return spark.createDataFrame(rows, cols)


def build_tracks(spark, hurdat_path: Path, bc):
    with open(hurdat_path) as f:
        rows = list(hurdat2.parse(f))
    near = F.udf(lambda lat, lon: county_near(bc, lat, lon), T.StringType())
    points = (
        spark.createDataFrame(rows, POINT_SCHEMA)
        .withColumn("category", category(F.col("windKt"), F.col("status")))
        .withColumn("landfall", F.col("recordId") == "L")
        .withColumn("pointId", F.concat_ws("-", "stormId", F.date_format("time", "yyyyMMddHHmm")))
        .withColumn("landfallCounty", F.when(F.col("landfall"), near("lat", "lon")))
        .cache()
    )
    track = F.sort_array(F.collect_list(F.struct("time", "lat", "lon", "r34", "r50", "r64")))
    storms = (
        points.groupBy("stormId")
        .agg(
            F.min("name").alias("rawName"),
            F.min("time").alias("startTime"),
            F.max("time").alias("endTime"),
            F.max("windKt").alias("maxWindKt"),
            F.min("pressureMb").alias("minPressureMb"),
            F.max("category").alias("peakCategory"),
            F.sum(F.col("landfall").cast("int")).alias("landfalls"),
            F.max(F.col("landfallCounty").isNotNull()).alias("usLandfall"),
            F.max(F.col("r34").isNotNull()).alias("hasWindRadii"),
            track.alias("track"),
        )
        .withColumn("season", F.year("startTime"))
        .withColumn("name", F.initcap("rawName"))
        .withColumn(
            "label",
            F.when(F.col("rawName") == "UNNAMED", F.concat(F.lit("Unnamed "), "stormId"))
            .otherwise(F.concat("name", F.lit(" ("), "season", F.lit(")"))),
        )
        .withColumn(
            "geometry",
            # A line needs two points; 31 early storms have a single fix.
            F.when(F.size("track") >= 2, F.to_json(F.struct(
                F.lit("LineString").alias("type"),
                F.transform("track", lambda p: F.array(p["lon"], p["lat"])).alias("coordinates"),
            ))),
        )
        .cache()
    )
    return points, storms


def build_swaths(storms: DataFrame, bc):
    """WindSwath objects (one per storm and band) and storm -> county links that keep
    the strongest band reaching each county."""
    per_band = F.udf(lambda track: swaths_for(bc, track), SWATHS_TYPE)
    swaths = (
        storms.filter("hasWindRadii")
        .select("stormId", F.col("label").alias("stormLabel"), F.explode(per_band("track")).alias("s"))
        .select("stormId", "stormLabel", "s.*")
        .withColumn("swathId", F.concat_ws("-", "stormId", F.col("windKt").cast("string")))
        .withColumn("label", F.concat("stormLabel", F.lit(" "), F.col("windKt").cast("string"), F.lit(" kt winds")))
        .withColumn("countyCount", F.size("counties"))
        .cache()
    )
    affects = (
        swaths.select(F.col("stormId").alias("from"), F.explode("counties").alias("to"), "windKt")
        .groupBy("from", "to")
        .agg(F.max("windKt").alias("windKt"))
    )
    return swaths, affects


def add_storm_impact(storms: DataFrame, swath: DataFrame, counties: DataFrame) -> DataFrame:
    impact = (
        swath.join(counties.select(F.col("fips").alias("to"), "population"), "to")
        .groupBy(F.col("from").alias("stormId"))
        .agg(
            F.count("*").alias("countiesAffected"),
            F.sum((F.col("windKt") == 64).cast("int")).alias("countiesHurricaneForce"),
            F.sum(F.when(F.col("windKt") == 64, F.col("population")).otherwise(0)).alias("populationHurricaneForce"),
        )
    )
    return storms.join(impact, "stormId", "left").fillna(
        0, ["countiesAffected", "countiesHurricaneForce", "populationHurricaneForce"]
    )


def build_hospitals(spark, raw: Path, zcta_path: Path, bc):
    cms = spark.read.option("header", True).csv(str(raw / "cms_hospitals.csv"))
    coded = spark.read.option("header", True).csv(str(raw / "hospitals_geocoded.csv"))
    zcta = spark.read.option("header", True).option("sep", "\t").csv(str(zcta_path))
    zcta = zcta.toDF(*[c.strip() for c in zcta.columns]).select(
        F.col("GEOID").alias("zip5"),
        F.col("INTPTLAT").cast("double").alias("zipLat"),
        F.col("INTPTLONG").cast("double").alias("zipLon"),
    )
    at = F.udf(lambda lat, lon: county_at(bc, lat, lon), T.StringType())
    by_address = F.col("matched") == "1"
    df = (
        cms.withColumnRenamed("Facility ID", "facility_id")
        .join(coded, "facility_id", "left")
        .withColumn("zip5", F.lpad(F.trim(F.col("ZIP Code")), 5, "0"))
        .join(zcta, "zip5", "left")
        .select(
            F.col("facility_id").alias("hospitalId"),
            titled("Facility Name").alias("name"),
            titled("Address").alias("address"),
            titled("City/Town").alias("city"),
            F.col("State").alias("state"),
            F.col("zip5").alias("zip"),
            F.upper("County/Parish").alias("cmsCounty"),
            F.col("Hospital Type").alias("hospitalType"),
            F.col("Hospital Ownership").alias("ownership"),
            (F.col("Emergency Services") == "Yes").alias("emergencyServices"),
            try_int("Hospital overall rating").alias("rating"),
            F.when(by_address, F.col("lat").cast("double")).otherwise(F.col("zipLat")).alias("lat"),
            F.when(by_address, F.col("lon").cast("double")).otherwise(F.col("zipLon")).alias("lon"),
            F.when(by_address, "address").when(F.col("zipLat").isNotNull(), "zip").alias("geocode"),
        )
        .withColumn("county", at("lat", "lon"))
        .withColumn("status", F.lit("open"))
        .withColumn("statusNote", F.lit(None).cast("string"))
        .cache()
    )
    return df


def build_shelters(spark, raw: Path, bc):
    at = F.udf(lambda lat, lon: county_at(bc, lat, lon), T.StringType())
    src = spark.read.schema(SHELTER_SCHEMA).json(str(raw / "fema_shelters.jsonl"))
    df = (
        src.select(
            F.col("shelter_id").cast("string").alias("shelterId"),
            titled("shelter_name").alias("name"),
            titled("address_1").alias("address"),
            titled("city").alias("city"),
            F.trim("state").alias("state"),
            F.trim("zip").alias("zip"),
            titled("org_organization_name").alias("organization"),
            F.col("evacuation_capacity").cast("int").alias("evacuationCapacity"),
            F.col("post_impact_capacity").cast("int").alias("postImpactCapacity"),
            yes_no("wheelchair_accessible").alias("wheelchairAccessible"),
            yes_no("generator_onsite").alias("generatorOnsite"),
            yes_no("in_100_yr_floodplain").alias("floodplain100yr"),
            yes_no("in_surge_slosh_area").alias("surgeZone"),
            F.lower("shelter_status_code").alias("status"),
            F.col("latitude").cast("double").alias("lat"),
            F.col("longitude").cast("double").alias("lon"),
        )
        .dropDuplicates(["shelterId"])
        .withColumn("county", at("lat", "lon"))
        .cache()
    )
    return src, df


def build_declarations(spark, raw: Path, storms: DataFrame):
    src = spark.read.option("header", True).csv(str(raw / "fema_declarations.csv"))
    rows = (
        src.filter(F.col("incidentType").isin(STORM_INCIDENTS))
        .withColumn(
            "fips",
            F.when(
                F.col("fipsCountyCode") != "000",
                F.concat(F.lpad("fipsStateCode", 2, "0"), F.lpad("fipsCountyCode", 3, "0")),
            ),
        )
        .withColumn("declared", F.expr("try_cast(declarationDate as timestamp)"))
        .withColumn("begin", F.expr("try_cast(incidentBeginDate as timestamp)"))
        .withColumn("end", F.expr("try_cast(incidentEndDate as timestamp)"))
    )

    def program(flag, code):
        return F.when(F.max(flag) == "1", F.lit(code))

    decl = (
        rows.groupBy(F.col("femaDeclarationString").alias("declarationId"))
        .agg(
            F.min(try_int("disasterNumber")).alias("disasterNumber"),
            F.min("declarationType").alias("declarationType"),
            titled(F.min("declarationTitle")).alias("title"),
            F.min("incidentType").alias("incidentType"),
            F.min("state").alias("state"),
            F.min("declared").alias("declarationDate"),
            F.min("begin").alias("incidentBegin"),
            F.max("end").alias("incidentEnd"),
            F.array_compact(F.array(
                program("ihProgramDeclared", "IH"), program("iaProgramDeclared", "IA"),
                program("paProgramDeclared", "PA"), program("hmProgramDeclared", "HM"),
            )).alias("programs"),
            F.countDistinct("fips").alias("countyCount"),
            # Tribal declarations name reservations, not counties.
            F.max(F.col("tribalRequest") == "1").alias("tribal"),
        )
        .withColumn("label", F.concat("declarationId", F.lit(": "), "title"))
    )
    covers = rows.filter(F.col("fips").isNotNull()).select(
        F.col("femaDeclarationString").alias("from"), F.col("fips").alias("to")
    )

    # "HURRICANE IAN", "REMNANTS OF HURRICANE HELENE", "POST-TROPICAL CYCLONE HELENE"
    named = decl.withColumn(
        "stormName",
        F.regexp_extract(F.upper("title"), r"(?:HURRICANES?|TROPICAL STORMS?|TROPICAL DEPRESSION|CYCLONE)\s+([A-Z]+)", 1),
    ).filter(F.col("stormName") != "")
    s = storms.select(
        F.col("stormId"), F.col("rawName"), F.col("startTime").alias("sStart"), F.col("endTime").alias("sEnd")
    )
    candidates = named.join(
        s,
        (named["stormName"] == s["rawName"])
        & (named["incidentBegin"] >= s["sStart"] - F.expr("INTERVAL 5 DAYS"))
        & (named["incidentBegin"] <= s["sEnd"] + F.expr("INTERVAL 5 DAYS")),
    )
    for_storm = candidates.select(F.col("declarationId").alias("from"), F.col("stormId").alias("to"))
    return src, rows, decl, covers, for_storm


def write(df: DataFrame, path: Path) -> int:
    df.write.mode("overwrite").option("timestampFormat", "yyyy-MM-dd'T'HH:mm:ss'Z'").json(str(path))
    return df.count()


def build(spark: SparkSession, raw: Path, out: Path, ontology: Ontology) -> dict:
    started = time.time()
    counties = refdata.load_counties(raw / "counties_500k.zip")
    population = refdata.load_population(raw / "county_population_2025.csv", raw / "pr_population_2025.csv")
    bc = spark.sparkContext.broadcast([(c.fips, c.geom.wkb) for c in counties])
    zcta_path = refdata.extract_zcta(raw / "zcta_centroids.zip", out / "_work")

    county_df = build_counties(spark, counties, population).cache()
    county_ids = county_df.select(F.col("fips").alias("to"))

    points, storms = build_tracks(spark, raw / "hurdat2.txt", bc)
    swaths, swath_links = build_swaths(storms, bc)
    swath_links = swath_links.cache()
    storms = add_storm_impact(storms, swath_links, county_df)

    hospitals = build_hospitals(spark, raw, zcta_path, bc)
    shelter_src, shelters = build_shelters(spark, raw, bc)
    decl_src, decl_rows, decl, covers, for_storm = build_declarations(spark, raw, storms)

    objects = {
        "Storm": storms,
        "TrackPoint": points,
        "WindSwath": swaths,
        "County": county_df,
        "Hospital": hospitals.filter(F.col("lat").isNotNull()),
        "Shelter": shelters.filter(F.col("county").isNotNull()),
        "Declaration": decl,
    }
    links = {
        "stormTrack": points.select(F.col("stormId").alias("from"), F.col("pointId").alias("to")),
        "stormSwath": swaths.select(F.col("stormId").alias("from"), F.col("swathId").alias("to")),
        "stormAffectsCounty": swath_links,
        "declarationForStorm": for_storm,
        "declarationCoversCounty": covers.join(county_ids, "to"),
        "hospitalInCounty": hospitals.filter(F.col("county").isNotNull())
        .select(F.col("hospitalId").alias("from"), F.col("county").alias("to")),
        "shelterInCounty": shelters.filter(F.col("county").isNotNull())
        .select(F.col("shelterId").alias("from"), F.col("county").alias("to")),
    }

    if out.exists():
        for sub in ("objects", "links"):
            shutil.rmtree(out / sub, ignore_errors=True)
    manifest = {"objects": {}, "links": {}}
    for name, df in objects.items():
        manifest["objects"][name] = write(ontology.conform_objects(name, df), out / "objects" / name)
    for name, df in links.items():
        manifest["links"][name] = write(ontology.conform_links(name, df), out / "links" / name)

    # Data quality: does the spatial join agree with the county name CMS reports?
    named = hospitals.join(
        county_df.select(F.col("fips").alias("county"), F.upper("name").alias("censusName")), "county"
    )
    agree = named.filter(
        F.regexp_replace("cmsCounty", "[^A-Z]", "") == F.regexp_replace("censusName", "[^A-Z]", "")
    ).count()
    manifest["inputs"] = {
        "hurdat2Lines": sum(1 for _ in open(raw / "hurdat2.txt")),
        "femaDeclarationRows": decl_src.count(),
        "femaStormDeclarationRows": decl_rows.count(),
        "cmsHospitalRows": hospitals.count(),
        "femaShelterRows": shelter_src.count(),
        "censusCounties": len(counties),
    }
    manifest["quality"] = {
        "hospitalsGeocodedByAddress": hospitals.filter(F.col("geocode") == "address").count(),
        "hospitalsGeocodedByZip": hospitals.filter(F.col("geocode") == "zip").count(),
        "hospitalCountyMatchesCms": agree,
        "hospitalsWithCounty": named.count(),
        "sheltersDroppedNoCounty": shelters.filter(F.col("county").isNull()).count(),
        "declarationsMatchedToStorm": for_storm.select("from").distinct().count(),
    }
    manifest["seconds"] = round(time.time() - started, 1)
    shutil.rmtree(out / "_work", ignore_errors=True)
    (out / "manifest.json").write_text(json.dumps(manifest, indent=2) + "\n")
    return manifest


def main() -> None:
    spark = spark_session()
    spark.sparkContext.setLogLevel("WARN")
    manifest = build(spark, RAW, OUT, Ontology(ONTOLOGY))
    print(json.dumps(manifest, indent=2))
    spark.stop()


if __name__ == "__main__":
    main()
