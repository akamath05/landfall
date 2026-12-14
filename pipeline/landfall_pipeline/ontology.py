"""Loads ontology.yaml and checks that a DataFrame matches an object or link type."""

from pathlib import Path

import yaml
from pyspark.sql import DataFrame
from pyspark.sql import types as T

SPARK_TYPES = {
    "string": T.StringType(),
    "text": T.StringType(),
    "integer": T.IntegerType(),
    "double": T.DoubleType(),
    "boolean": T.BooleanType(),
    "timestamp": T.TimestampType(),
    "string_array": T.ArrayType(T.StringType()),
    "integer_array": T.ArrayType(T.IntegerType()),
}


class Ontology:
    def __init__(self, path: Path):
        doc = yaml.safe_load(Path(path).read_text())
        self.object_types = doc["objectTypes"]
        self.link_types = doc["linkTypes"]

    def object_columns(self, type_name: str) -> list[str]:
        t = self.object_types[type_name]
        cols = list(t["properties"])
        if t.get("geometry") in ("line", "shape"):
            cols.append("geometry")
        return cols

    def conform_objects(self, type_name: str, df: DataFrame) -> DataFrame:
        """Select the type's columns in schema order, cast to the declared types,
        and fail on missing columns or duplicate primary keys."""
        t = self.object_types[type_name]
        props = t["properties"]
        missing = [c for c in self.object_columns(type_name) if c not in df.columns]
        if missing:
            raise ValueError(f"{type_name}: dataset is missing {missing}")
        cols = [df[name].cast(SPARK_TYPES[p["type"]]).alias(name) for name, p in props.items()]
        if "geometry" in self.object_columns(type_name):
            cols.append(df["geometry"])
        out = df.select(*cols)
        pk = t["primaryKey"]
        dupes = out.groupBy(pk).count().filter("count > 1").limit(1).collect()
        if dupes:
            raise ValueError(f"{type_name}: duplicate primary key {dupes[0][pk]}")
        return out

    def conform_links(self, link_name: str, df: DataFrame) -> DataFrame:
        props = self.link_types[link_name].get("properties", {})
        cols = [df["from"].cast("string"), df["to"].cast("string")]
        cols += [df[name].cast(SPARK_TYPES[p["type"]]).alias(name) for name, p in props.items()]
        return df.select(*cols).dropDuplicates(["from", "to"])
