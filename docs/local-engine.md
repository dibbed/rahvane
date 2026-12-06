# Local engine validation

The tested setup uses Windows, Python 3.12, uv, Valhalla 3.8.3 and WSL Ubuntu 22.04. A Linux Valhalla installation or container can also serve the API; the container path has not been tested.

## Prepare the map

Download the dated [Iran extract](https://download.geofabrik.de/asia/iran/iran-261205.osm.pbf) and its .md5 file from Geofabrik. Check the published checksum before extracting. The file used on 2026-12-06 was 230385754 bytes with SHA-256:

958470185c3a806b63000dd82e516f6fc961ac9ee1f2c37e2211a803a2d918c3

Keep the source and generated files under the ignored data directory. With Osmium 1.14.0, from the repository root:

```sh
mkdir -p data/gorgan
osmium extract --bbox 54.32,36.75,54.55,36.93 --strategy smart \
  -S types=restriction,multipolygon \
  --output data/gorgan/gorgan-261205.osm.pbf data/iran/iran-261205.osm.pbf
```

The extracted file was 565610 bytes with SHA-256 8fac7b4c647fb97a912755ed0cbcfd1334d610868342a81804b7923d063d95e3. It contained 44092 nodes, 8958 ways and 151 relations. Relation completion can extend beyond the bounding box.

The original graph was built without administrative boundaries. It is superseded by the corrected graph described below and must not be used for navigation. Its historical build commands were:

```sh
valhalla_build_config --mjolnir-tile-dir data/gorgan/tiles-final \
  --mjolnir-tile-extract data/gorgan/tiles.tar \
  --mjolnir-admin data/gorgan/admins.sqlite \
  --mjolnir-timezone data/gorgan/timezones.sqlite \
  --mjolnir-concurrency 4 \
  --httpd-service-listen tcp://127.0.0.1:18003 > data/gorgan/valhalla-final.json
valhalla_build_tiles -j 4 -c data/gorgan/valhalla-final.json data/gorgan/gorgan-261205.osm.pbf
valhalla_service data/gorgan/valhalla-final.json 1
```

On Windows, the isolated pyvalhalla 3.8.3 wheel provides the build tools. Use the actual executables and add the wheel's pyvalhalla.libs directory to PATH for the current process. The Windows HTTP service was not usable in the initial setup; the Linux x86_64 wheel's service executable worked under WSL using the Windows-built tiles. An interrupted WSL tile build was discarded in favor of a successful native build in a fresh directory. The successful build produced seven tiles. Do not serve partial builds.

The original graph had no admin or timezone database. Its measurements below are historical. The corrected graph has country metadata; timezone, elevation, transit and live traffic remain unavailable. Neither graph has been validated for road legality or field navigation.

## Reproduce the checks

With a qualified service running locally:

```sh
uv run python -m scripts.check_live --url http://127.0.0.1:18003 --origin 36.84 54.43 --destination 36.85 54.44
uv run python -m scripts.benchmark --url http://127.0.0.1:18003 --cases tests/scenarios/gorgan.json --repeat 10
```

## Observed results (2026-12-06)

| Dataset | Requests | Successful | P50 ms | P95 ms | P99 ms |
| --- | ---: | ---: | ---: | ---: | ---: |
| Monaco | 30 | 30 | 51.835 | 59.430 | 120.327 |
| Gorgan (original graph) | 30 | 30 | 53.144 | 56.661 | 68.468 |
| Gorgan (corrected country graph) | 30 | 30 | 53.236 | 57.267 | 58.923 |

Each benchmark used three fixed, synthetic origin/destination scenarios with ten sequential repetitions, an in-process ASGI client on Windows and real local HTTP calls to Valhalla in WSL. These are sample latency measurements, not load tests. CPU, RAM, actual travel time and comparative provider accuracy were not measured.

The original Gorgan smoke request returned two routes: 2944.682 m / 282.635 s (85 points), and 3756.682 m / 346.825 s (110 points). Both had unknown traffic status. The request completed in 131.36 ms. OSM attribution: © OpenStreetMap contributors, ODbL. See https://www.openstreetmap.org/copyright.

The locked production Python dependency set was checked with pip-audit; no known vulnerabilities were reported at the time. This does not cover the native engine, OS or container image.


## Corrected administrative graph (2026-12-06)

An OSRM step inspection found that the original graph reported left-hand driving in Iran and empty country metadata. Building admins from the regional PBF alone still failed: incomplete country boundary members caused Valhalla to skip the national polygon. Its state query requires a parent country. See the [3.8.3 graph builder](https://github.com/valhalla/valhalla/blob/3.8.3/src/mjolnir/graphbuilder.cc) and [admin query](https://github.com/valhalla/valhalla/blob/3.8.3/src/mjolnir/admin.cc).

The complete public OSM country relation was retrieved once from https://api.openstreetmap.org/api/0.6/relation/304938/full. Relation 304938 was version 426, timestamp 2026-11-25T01:30:17Z, matching the relation version in the dated extract. The XML was 13,791,438 bytes, SHA-256 `06eceb3c1c59c691bb07ef59d20f7854669c9e86f5b483621ff57b95df810217`. All 560 outer/inner way references and their node references were present. Other relation members are not required for this country-only polygon. The live boundary response is a separate snapshot; it must not be treated as identical to the regional PBF. Verify references, ISO3166-1=IR, admin_level=2 and the snapshot provenance before rebuilding. Do not fetch this large relation repeatedly.

After saving the XML as `data/gorgan/iran-country.osm`, build a **new** graph:

```sh
osmium sort data/gorgan/iran-country.osm -o data/gorgan/iran-country.osm.pbf
valhalla_build_config --mjolnir-tile-dir data/gorgan/tiles-country \
  --mjolnir-tile-extract data/gorgan/tiles-country.tar \
  --mjolnir-admin data/gorgan/admins-country.sqlite \
  --mjolnir-timezone data/gorgan/timezones.sqlite \
  --mjolnir-concurrency 4 \
  --httpd-service-listen tcp://127.0.0.1:18003 > data/gorgan/valhalla-country.json
valhalla_build_admins -c data/gorgan/valhalla-country.json data/gorgan/iran-country.osm.pbf
valhalla_build_tiles -j 4 -c data/gorgan/valhalla-country.json data/gorgan/gorgan-261205.osm.pbf
valhalla_service data/gorgan/valhalla-country.json 1
```

The observed country-only admin database contained IR at level 2 with drive_on_right=1. The admin builder logged missing admin_access rows for unrelated countries, expected with this single-country input; its exit status was zero. A missing tile archive or traffic archive warning does not prevent reading the unpacked local tiles, but does not indicate live traffic support.

Qualify the graph before using it for navigation experiments:

```sh
uv run python -m scripts.check_graph --url http://127.0.0.1:18003 --cases tests/scenarios/gorgan.json --country IR --side right
```

The original graph failed this check. On the corrected graph, all six alternatives across three cases passed, with 70 steps reporting the expected country and driving side.

| Scenario | First distance / ETA | Second distance / ETA | Steps |
| --- | --- | --- | --- |
| Urban | 3071.682 m / 296.233 s | 3695.682 m / 334.327 s | 14 / 15 |
| Reverse | 2435.094 m / 205.653 s | 3001.094 m / 243.617 s | 9 / 10 |
| Short | 1152.101 m / 130.951 s | 2325.101 m / 199.921 s | 11 / 11 |

The corrected graph also passed 30/30 sequential backend requests. The metadata check is not an assertion of road legality, correct individual instructions or safe field navigation. Do not carry edge IDs or benchmark results over from the original graph. Re-run overlap and navigation checks for each new graph snapshot. The app does not yet expose turn-by-turn instructions.
