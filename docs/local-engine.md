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

With Valhalla 3.8.3 installed, build into a fresh tile directory:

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

Admin and timezone databases, elevation, transit and live traffic were not prepared. This is a limited local driving graph, not a verified production navigation dataset.

## Reproduce the checks

With the service running locally:

```sh
uv run python -m scripts.check_live --url http://127.0.0.1:18003 --origin 36.84 54.43 --destination 36.85 54.44
uv run python -m scripts.benchmark --url http://127.0.0.1:18003 --cases tests/scenarios/gorgan.json --repeat 10
```

## Observed results (2026-12-06)

| Dataset | Requests | Successful | P50 ms | P95 ms | P99 ms |
| --- | ---: | ---: | ---: | ---: | ---: |
| Monaco | 30 | 30 | 51.835 | 59.430 | 120.327 |
| Gorgan | 30 | 30 | 53.144 | 56.661 | 68.468 |

Each benchmark used three fixed, synthetic origin/destination scenarios with ten sequential repetitions, an in-process ASGI client on Windows and real local HTTP calls to Valhalla in WSL. These are sample latency measurements, not load tests. CPU, RAM, actual travel time and comparative provider accuracy were not measured.

The Gorgan smoke request returned two routes: 2944.682 m / 282.635 s (85 points), and 3756.682 m / 346.825 s (110 points). Both had unknown traffic status. The request completed in 131.36 ms. OSM attribution: © OpenStreetMap contributors, ODbL. See https://www.openstreetmap.org/copyright.

The locked production Python dependency set was checked with pip-audit; no known vulnerabilities were reported at the time. This does not cover the native engine, OS or container image.
