# Design

How Landfall is built and why, one part at a time: what it does, the main
trade-off, and what would change with 100 times the data or traffic.

Data flow in one line: public files -> Spark job -> object/link datasets (JSON lines)
-> Java API loads them into Postgres (source of truth) and Elasticsearch (search and
geo) -> React map reads the API -> writes (mark a hospital evacuating, reopen it) go
through the API, which checks them, updates Postgres and Elasticsearch, and logs them.

## 1. Pipeline (PySpark)

**What it does.** `pipeline/landfall_pipeline/fetch.py` downloads the raw files once
into `data/raw` (kept, so rebuilds are reproducible). `build.py` is one Spark job:

| Source | Rows in | Becomes |
|---|---|---|
| NOAA HURDAT2 best tracks, 1851-2025 | 57,512 lines | 1,988 Storm, 55,524 TrackPoint |
| FEMA disaster declarations (OpenFEMA) | 70,702 rows, 15,619 storm-related | 537 Declaration |
| CMS Hospital General Information | 5,435 | 5,399 Hospital |
| FEMA National Shelter System | 71,937 | 69,372 Shelter |
| Census county boundaries + 2025 population | 3,235 | 3,235 County |

Links: storm -> track points, storm -> affected counties (14,455), declaration ->
storm (448), declaration -> counties, hospital -> county, shelter -> county.
Runs in 20-25 s on a laptop in Spark local mode.

The interesting steps:
- **Wind swath.** HURDAT2 gives, every 6 hours, how far 34/50/64-knot winds reached in
  each quadrant (NE/SE/SW/NW). `geo.wind_field` turns that into four quarter-circles;
  `geo.swath` takes the convex hull of consecutive fields (covers the path between
  fixes) and unions them. A county is "affected" if it intersects the swath, and the
  link stores the strongest band (34/50/64). Radii exist since 2004, so older storms
  have tracks but no county links.
- **Spatial join.** Hospitals and shelters are placed in counties by point-in-polygon
  against the 1:500k Census shapes, using a shapely STRtree. The county list is
  broadcast once to every Spark worker; each worker builds the tree once.
- **Geocoding.** CMS gives addresses, not coordinates. The Census batch geocoder
  matched 4,646 (85%); 753 fall back to the ZIP centroid (`geocode: zip`), 36 have
  neither and are dropped. Check: the spatial county agrees with the county CMS
  reports for 5,181 / 5,399 hospitals (96%); the rest are near borders, independent
  cities, or ZIP-centroid guesses.
- **Declaration -> storm.** FEMA titles look like "HURRICANE IAN" or "REMNANTS OF
  HURRICANE HELENE". A regex pulls the name; it must match a storm of that name
  whose track overlaps the incident start (+/- 5 days). Unmatched ones are Pacific
  storms (Hawaii, Guam) and 2026 storms, which HURDAT2 does not have yet. Tribal
  declarations name reservations instead of counties, so they get `tribal: true`
  and no county links.
- **Schema check.** Every output goes through `Ontology.conform_objects`, which selects
  the columns the ontology declares, casts to the declared types, and fails the job
  on a missing column or duplicate primary key.

**Why Spark.** This data fits in memory. I used Spark because the joins and
aggregations are exactly what it is for and the same job runs on a cluster unchanged
if the inputs grow (e.g. global IBTrACS tracks, NWS alerts). HURDAT2 is a block
format (a header line, then N data lines), so it is parsed by a small Python
function and handed to Spark as rows; everything after that is Spark.

**Known gaps.** Wind radii are the maximum extent in each quadrant, so the swath is
an upper bound, not a damage footprint. Census publishes no estimates for Guam, the
Virgin Islands, American Samoa or the Northern Marianas, so those 13 county
equivalents have no population.

**At 100x.** HURDAT2 parsing on the driver becomes the bottleneck: split the file by
storm first, then parse in parallel. Swap Python UDFs for Sedona (spatial SQL in the
JVM) to avoid Python serialization. Write Parquet partitioned by type and season
instead of JSON lines, and make the job incremental (only storms or declarations
whose source changed).

## 2. Ontology

**What it is.** `ontology/ontology.yaml` is the one place that says what exists:
seven object types (Storm, TrackPoint, WindSwath, County, Hospital, Shelter,
Declaration), their properties and types, seven link types with cardinality, and two
action types. The pipeline checks its output against it; the API loads it at startup
to build the Elasticsearch mappings, validate writes and run the actions.

**Why a schema file instead of one Java class per type.** Adding a property or a new
type is a YAML change plus pipeline output; the storage, search and API code is
generic over types. The same goes for actions: `reopen` was added after
`markEvacuating` with a YAML change and no Java code. The trade-off is weaker
compile-time typing in Java, which is why the API validates every write against the
schema at runtime.

**Why links are separate rows, not foreign keys inside objects.** Many-to-many links
(storm affects county) need their own table anyway, links can carry properties
(`windKt`), and one generic "follow link" endpoint works for every link type in
both directions.

## 3. Java API and Postgres

**What it does.** Spring Boot 4 on Java 21, built with Gradle. Packages:
`ontology` (loads the YAML), `store` (Postgres), `search` (Elasticsearch),
`actions` (the write path), `sync` (startup loader), `api` (REST controllers).

Postgres has four tables (`V1__ontology_store.sql`, applied by Flyway):
`objects (type, id, title, properties jsonb, geometry jsonb)`,
`links (link_type, from_id, to_id, properties jsonb)`, `action_log`, `search_outbox`.

On startup `DatasetLoader` loads the pipeline output if `objects` is empty (one
transaction, JDBC batches of 2,000: 136,870 objects and 161,407 links in about 5 s),
then rebuilds any Elasticsearch index whose count differs from Postgres (all seven
indexes from scratch: about 9 s).

Endpoints: `GET /api/ontology`, `/api/stats`, `/api/objects/{type}/{id}` (object +
link counts), `/api/objects/{type}/{id}/links/{linkType}` (follows a link either
way), `/api/search`, `/api/near`, `/api/within`, `POST /api/actions/{action}`,
`GET /api/actions/log`. Errors are RFC 9457 problem details (400/404/409).

**Why Postgres and not Cassandra.** The write path needs a transaction across three
tables (object, audit entry, outbox) and a row lock; Postgres gives that directly.
Reads are by primary key or by link, which both work well with ordinary B-tree
indexes. Cassandra would make sense for huge append-heavy data spread across
regions (e.g. every sensor reading); here it would force me to hand-build the
atomic write.

**Why generic tables with jsonb, not a table per type.** The ontology is the schema;
adding a type should not need a migration. The cost: no column-level types in
Postgres, so the API validates against the ontology, and queries on properties
are done in Elasticsearch rather than SQL.

**At 100x.** 14M objects still fits one Postgres, but: load with `COPY` instead of
batched inserts, partition `links` by link type, add a read replica for the read
endpoints, and move the startup load into a separate job so the API starts fast.

## 4. Elasticsearch

**What it does.** One index per object type (`landfall-hospital`, ...). `SearchIndex`
builds each mapping from the ontology: `text` properties become full-text fields
(plus a `.raw` keyword for sorting), `string` becomes keyword, point types get a
`location` geo_point, line/shape types a `geometry` geo_shape. Mappings are
`dynamic: strict`, so a document with an undeclared field is rejected.

Three queries:
- **Search** (`/api/search?q=cape cor&type=Hospital&filter=status:evacuating`):
  `multi_match` of type `bool_prefix` on the title (boosted x3) and a combined text
  field, so the last word works as a prefix while typing. Filters become `term` or
  `range` queries; they are checked against the ontology first.
- **Near** (`/api/near?type=Hospital&lat=26.7&lon=-82.2&radiusMi=50`): `geo_distance`
  filter, sorted by distance; the sort value is returned as `distanceMi`.
- **Within** (`/api/within?type=Hospital&shapeType=WindSwath&shapeId=AL092022-64`):
  `geo_shape` query with `indexed_shape`, so Elasticsearch reads the swath polygon
  from its own index; the request does not carry the polygon. 29 hospitals were
  inside Ian's hurricane-force swath.

**Why Elasticsearch and not PostGIS.** PostGIS would do the geo queries well.
Elasticsearch gives text search with prefix matching and relevance plus geo
queries in one engine. The cost is a second copy of the data that must be kept in
step with Postgres (see the outbox below).

**At 100x.** Shard the big indexes (shelters, track points) and use index aliases
so a full rebuild can go into a new index and switch over without downtime. Point
queries on huge swaths would use `geo_grid` aggregations for the map instead of
returning every point.

## 5. Action and audit log

**What it does.** The ontology declares two actions on Hospital. `markEvacuating`
has one required parameter `reason` (max 280 chars), a precondition `status !=
evacuating`, and two edits (`status = evacuating`, `statusNote = reason`).
`reopen` is the reverse: an optional `note`, the precondition `status =
evacuating`, and the edits `status = open`, `statusNote = note`. The panel shows
only the actions whose preconditions hold. `ActionService.apply` runs:
1. Check parameters against the declaration (`ParameterValidator`) and require a
   user name (header `X-Landfall-User`). Problems -> 400 with a message per field.
2. In one transaction: `SELECT ... FOR UPDATE` the hospital row, check
   preconditions (-> 409 if already evacuating), apply the edits, insert an
   `action_log` row (who, action, parameters, before/after values, timestamp),
   insert a `search_outbox` row.
3. After commit, re-index the hospital with an explicit index refresh, then delete
   the outbox row. The response is sent only once search shows the change, so the
   map never shows the old status after a successful action.

**Why the row lock.** Two people marking the same hospital at the same moment:
the second waits for the first, then sees `evacuating` and gets a 409, instead of
both succeeding and writing two audit entries.

**Why the outbox.** Postgres and Elasticsearch cannot share a transaction. If I
indexed before commit, a rollback would leave search ahead of the truth; if I
indexed after commit with no record, an Elasticsearch outage would leave search
stale forever. The outbox row is committed with the change, so a scheduled job
(every 30 s) retries until search catches up. Tested in `LandfallApiIT`.

**Why audit before/after values.** The log answers "who changed this, when, from
what" without replaying history, and it is append-only (no update or delete code).

**Latency.** The first version indexed with `refresh=wait_for`, which waits for
Elasticsearch's next scheduled refresh (every 1 s): the action took 1,025 ms at the
median. Refreshing that one index right away brought it to 15 ms. The cost of a
forced refresh is a small new segment per write, fine at human click rates.

**At 100x.** Move outbox processing to a queue (Kafka/Debezium reading the
Postgres WAL), partition `action_log` by month, and take the user from an auth
token (OIDC) instead of a header.

## 6. Map (React + MapLibre)

**What it does.** Vite, React 19, TypeScript. MapLibre GL draws the map with
OpenFreeMap tiles (no API key). Left: US landfalls since 2004, then a storm view with
facts, a playback slider, layer toggles and FEMA declarations. Map: the track colored
by intensity, the wind field at the slider time (interpolated between 6-hour fixes,
animated with `requestAnimationFrame`), the 34/50/64-kt swaths, affected counties
colored by their strongest band, hospitals inside the 34-kt swath (larger if inside
64 kt) and shelters inside the 64-kt swath. Right: a panel for any object, built from
the ontology: properties, links you can expand, the actions declared for its type,
and its history from the audit log. The URL hash holds the view
(`#storm=AL092022&object=Hospital/100244`), so any view can be linked to.

**State: TanStack Query plus `useState`, no Redux.** Almost all state here is server
data: storms, objects, links, search results. TanStack Query caches it by request,
removes duplicate requests, and after an action invalidates exactly the queries
that can change (the object, its history, the swath results, search). What is left
is a handful of values owned by `App` (selected storm and object, slider time, layer
toggles, user name) and passed one or two levels down. Redux would add a store,
actions and reducers around state that is neither shared widely nor complex.

**Map updates.** Sources and layers are created once when the map loads; React
effects only call `setData` on the GeoJSON sources. Re-creating the map on every
render would rebuild the WebGL context and refetch tiles. Area fills fade as you zoom
in so street labels stay readable.

**Bundle.** MapLibre goes into its own chunk (1.1 MB, 300 kB gzipped), so a change
to the app does not make browsers download it again. The app itself is 280 kB
(87 kB gzipped).

**At 100x.** 70,000 shelters as one GeoJSON response is too much for the browser;
switch to vector tiles (Elasticsearch can serve them from a query with its `_mvt`
endpoint) and cluster points at low zoom.

## 7. Running it, tests and CI

`docker compose up --build` starts Postgres, Elasticsearch, the pipeline (downloads
what is missing into `data/raw`, writes `data/out`, exits) and the backend, which
waits for both databases to be healthy and the pipeline to finish. The backend
image is built in three stages: Node builds the map, Gradle builds the jar, and a
JRE image runs it and serves both the API and the map on port 8080.

Measured: the pipeline image is 1.6 GB (JRE, Python and PySpark) and the backend
image 524 MB; building both takes about 3 minutes. With the images and raw files
already on disk, `docker compose up` is ready in about 50 s (the pipeline runs for
about 40 s inside its container).

**Why the backend serves the map.** One origin means no CORS setup and one fewer
container. In production the static files would sit on a CDN.

**Tests.** Pipeline: 13 pytest tests on hand-made fixtures of every source file.
Backend: 15 JUnit tests; 6 of them start real Postgres and Elasticsearch with
Testcontainers and exercise search, geo queries, both actions (400/409/200) and the
outbox. Frontend: 15 Vitest tests (wind field geometry, interpolation, routing, the
action form against a mocked API). GitHub Actions runs the three suites in parallel.

## 8. Numbers

Laptop (Apple M1 Pro), everything local, single-node Elasticsearch,
`scripts/latency.py` (300 requests each after warm-up):

| Query | p50 | p95 |
|---|---|---|
| Search "ian" | 5.0 ms | 6.7 ms |
| Search hospitals, filtered by state | 3.8 ms | 5.4 ms |
| Hospitals within 50 miles | 3.5 ms | 6.3 ms |
| Hospitals inside Ian's 64-kt swath | 4.1 ms | 5.5 ms |
| Shelters inside Ian's 64-kt swath (482 results) | 12.4 ms | 16.1 ms |
| Object with link counts | 1.7 ms | 2.9 ms |
| Storm to affected counties, with geometry | 5.1 ms | 6.2 ms |
| Mark evacuating (write path, 25 runs) | 15.0 ms | 103 ms |

Data: 136,870 objects and 161,407 links from 5 public sources; pipeline 20-25 s;
load into Postgres about 5 s; full Elasticsearch index about 9 s.
