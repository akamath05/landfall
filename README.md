# Landfall

Hurricane response data on a map. A Spark job joins NOAA storm tracks, FEMA
disaster declarations, CMS hospitals, FEMA shelters and Census counties into typed
objects and links. A Spring Boot API serves them from Postgres and Elasticsearch,
and a React map shows where a storm's winds reached, which counties and hospitals
were inside, and lets a user mark a hospital as evacuating and reopen it, with
every change recorded in an audit log.

![Hurricane Ian at its Florida landfall](docs/ian.png)

## What it does

- Every Atlantic storm since 1851 (1,988), and for storms since 2004, when wind
  radii start, their 34, 50 and 64-kt wind swaths (815).
- For each storm: affected counties and their population, hospitals and shelters
  inside each wind band, and the FEMA declarations that followed.
- Track playback: the 34/50/64-kt wind field moves along the track.
- Search across all object types, with prefix matching and filters.
- Two write actions on a hospital, *Mark evacuating* and *Reopen*, declared in the
  ontology: validated, locked, applied in one transaction, logged with who, when
  and the before/after values, and visible in search before the request returns.

![A hospital marked evacuating, with its history](docs/hospital.png)

## Architecture

```mermaid
flowchart LR
  subgraph sources [Public data]
    H[NOAA HURDAT2 tracks]
    F[OpenFEMA declarations]
    C[CMS hospitals]
    S[FEMA shelters]
    K[Census counties and population]
  end
  O[(ontology.yaml)]
  sources --> P[PySpark job: parse, geocode, spatial joins]
  O -. schema .-> P
  P --> D[objects and links, JSON lines]
  D --> A[Spring Boot API]
  O -. schema .-> A
  A <--> PG[(Postgres: objects, links, action log, outbox)]
  A <--> ES[(Elasticsearch: text and geo search)]
  M[React + MapLibre map] <--> A
```

- `ontology/ontology.yaml` declares the object types, their properties, the link
  types and the actions. The pipeline checks its output against it; the API builds
  the search mappings and validates writes from it.
- Postgres is the source of truth. Elasticsearch holds a copy for search and geo
  queries, kept in step through a transactional outbox.
- [DESIGN.md](DESIGN.md) explains each part and the trade-offs behind it.

## Run it

Needs Docker with about 4 GB of memory.

```bash
docker compose up --build
```

Then open http://localhost:8080. The first run downloads about 90 MB of public
data into `data/raw` and geocodes the hospitals with the Census geocoder, which
takes a few minutes; later runs reuse the files.

For development, run the databases in Docker and the rest locally (Java 21,
Python 3.12, Node 22+):

```bash
docker compose up -d postgres elasticsearch
```

```bash
cd pipeline && pip install -e ".[dev]" && landfall-fetch && landfall-build
```

```bash
cd backend && ./gradlew bootRun
```

```bash
cd frontend && npm install && npm run dev
```

The dev server runs on http://localhost:5173 and proxies `/api` to the backend.

## Tests

```bash
cd pipeline && pytest
```

```bash
cd backend && ./gradlew test
```

```bash
cd frontend && npm test
```

The backend integration tests start Postgres and Elasticsearch with Testcontainers.
CI runs all three on every push.

## Numbers

Measured on a laptop with everything local (`scripts/latency.py`):

| | |
|---|---|
| Objects / links | 136,870 / 161,407 |
| Pipeline run | 20-25 s |
| Load into Postgres / index into Elasticsearch | 5 s / 9 s |
| Search, geo radius and geo shape queries (p50) | 3.5-5 ms |
| Mark evacuating, end to end (p50) | 15 ms |

## Data

| Source | Used for |
|---|---|
| [NOAA HURDAT2](https://www.nhc.noaa.gov/data/#hurdat) | Storm tracks, intensity, wind radii |
| [OpenFEMA Disaster Declarations](https://www.fema.gov/openfema-data-page/disaster-declarations-summaries-v2) | Declarations and designated counties |
| [CMS Hospital General Information](https://data.cms.gov/provider-data/dataset/xubh-q36u) | Hospitals |
| [FEMA National Shelter System](https://gis.fema.gov/arcgis/rest/services/NSS/FEMA_NSS/FeatureServer) | Shelters |
| [Census cartographic boundaries](https://www.census.gov/geographies/mapping-files/time-series/geo/cartographic-boundary.html), [population estimates](https://www.census.gov/programs-surveys/popest.html), [geocoder](https://geocoding.geo.census.gov/) | Counties, population, hospital coordinates |

Map tiles: [OpenFreeMap](https://openfreemap.org), © OpenMapTiles, data © OpenStreetMap contributors.

## Layout

```
pipeline/    PySpark job and tests
ontology/    object, link and action types
backend/     Spring Boot API (Postgres, Elasticsearch)
frontend/    React + MapLibre map
scripts/     latency measurement
```
