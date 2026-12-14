import os
from pathlib import Path

DATA = Path(os.environ.get("LANDFALL_DATA", Path(__file__).resolve().parents[2] / "data"))
RAW = DATA / "raw"
OUT = DATA / "out"
ONTOLOGY = Path(
    os.environ.get("LANDFALL_ONTOLOGY", Path(__file__).resolve().parents[2] / "ontology" / "ontology.yaml")
)
