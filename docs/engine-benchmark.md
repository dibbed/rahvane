# Independent engine benchmark

Run on 2026-12-08: [GitHub Actions 47985935974](https://github.com/dibbed/rahvane/actions/runs/47985935974), source commit d0f1e0f35e55177fc8d43b936f28f395ea4e1480.
The workflow completed all three engines successfully. The earlier
[run 47985740555](https://github.com/dibbed/rahvane/actions/runs/47985740555)
completed Valhalla and OSRM but failed GraphHopper import because its required
ignored-highways setting was missing. The fix is included in the measured run.

## Reproduce

Use the Independent engine benchmark workflow on a disposable Linux runner
with Docker, Java 17 and the locked Python environment. The workflow invokes
scripts/run_engine_benchmark.sh for each engine sequentially and publishes
its measured report artifact for seven days. It does not call external
routing services or collect personal locations. The fixture checksums are
verified before import.

The runner reported four logical CPUs (Intel Xeon 6975P-C) and 16.46 GB
RAM. The same pinned Gorgan PBF and the same three public two-point
scenarios were used for all engines. Valhalla additionally imports the
pinned country boundary to qualify its country metadata. OSRM uses the
official v6.0.0 container pinned by digest, car.lua and MLD; newer queried
registry tags were unavailable. GraphHopper uses the hash-verified 11.1
jar (the patched release for GHSA-mg8w-mq9r-f9c6), car.json and CH with
turn costs. Valhalla uses the hash-pinned 3.8.3 wheel. The profiles are
not identical cost functions. The GraphHopper JVM has two active
processors and a 1 GiB heap cap; OSRM has two routing threads and a
two-CPU container limit. Valhalla requests two service threads, not a
hard CPU quota. This is a feasibility comparison, not a controlled
hardware-normalized capacity study.

Each engine returns its first driving candidate, full coordinate geometry
and static distance/ETA, without instructions or alternatives. The client
times the loopback HTTP request, decoding and route validation. Three
initial requests precede three 60-request batches at concurrency 1, 4 and
8 (20 repetitions per case). Socket readiness is checked before the first
request; initial requests are not a controlled cold-cache experiment.
Each process is measured via Linux /proc before and after each batch.
Container client overhead, JVM startup, downloads and dependency
installation are not included in graph-build time. No production service
level, road legality or physical-device performance is inferred.

## Observed results

| Engine | Attempts (main batches) | p95, concurrency 1 (ms) | p95, concurrency 4 (ms) | p95, concurrency 8 (ms) | p99, concurrency 8 (ms) |
| --- | ---: | ---: | ---: | ---: | ---: |
| Valhalla 3.8.3 | 180/180 | 5.777 | 11.025 | 18.403 | 19.406 |
| OSRM 6.0.0 | 180/180 | 1.867 | 4.294 | 7.929 | 8.362 |
| GraphHopper 11.1 | 180/180 | 5.510 | 10.683 | 22.595 | 25.939 |

| Engine | Graph build (s) | Graph files (bytes) | Peak process RSS (KiB) | CPU seconds, three main batches | Requests/s at concurrency 8 |
| --- | ---: | ---: | ---: | ---: | ---: |
| Valhalla | 1.65 | 10,966,848 | 110,860 | 0.75 | 404.082 |
| OSRM | 1.60 | 8,498,136 | 17,688 | 0.08 | 918.709 |
| GraphHopper | 4.95 | 8,435,107 | 256,308 | 1.54 | 355.869 |

Graph build sums the measured command wall times: admin + tiles for
Valhalla, extract + partition + customize for OSRM, and import for
GraphHopper. Valhalla graph bytes include its country admin SQLite file.
RSS is the largest reported process high-water mark, not total system
memory, graph build memory or a mobile footprint. CPU is the difference
between process CPU readings immediately before the first measured batch
and after the final batch; startup and the initial three requests are
excluded. These short measurements are sensitive to OS scheduling,
JIT, caching and clock resolution.

| Case | Valhalla distance m / ETA s | OSRM distance m / ETA s | GraphHopper distance m / ETA s |
| --- | ---: | ---: | ---: |
| urban | 3071.682 / 296.233 | 2943.9 / 286.6 | 2941.74 / 232.907 |
| short | 1152.101 / 130.951 | 1150.4 / 140.7 | 1149.477 / 116.181 |
| reverse | 2435.094 / 205.653 | 2451.0 / 196.0 | 2235.167 / 161.945 |

All nine initial engine/case combinations and all 540 main requests passed
the shared numeric and geometry checks. Valhalla separately passed its
Iran country and right-side metadata check, with two candidates per case.
No independently driven travel time or legal maneuver ground truth is
available. The shorter GraphHopper ETA is a prediction, not a measured
improvement. These reports do not store full route geometries or compute
cross-engine Frechet/edge overlap; expand the comparison protocol before
making route-quality claims.

## Decision

OSRM was the fastest and lowest-RSS server in this small fixture. Keep
Valhalla as the current independent engine because the existing backend,
country qualification and tested Android offline integration rely on it.
Use OSRM as a strong speed baseline, not a replacement selected from
three cases. GraphHopper is a usable comparison baseline. pgRouting was
not run; it requires a separately qualified SQL graph and turn model.
A larger benchmark must cover long routes, negative cases, legal turns,
parallel roads, graph construction resources and matched real trips.
Repeat under randomized engine order, controlled process limits and
recorded hardware before interpreting small timing differences.
