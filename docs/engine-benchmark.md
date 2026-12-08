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


## Extended feasibility run

[Run 47988173165](https://github.com/dibbed/rahvane/actions/runs/47988173165)
at commit 74f0abceb911b99f8d836960f1a6fe84b7d957e6 completed both jobs.
The three engines again passed all 540 repeated requests. The new
exploratory sample comprises 300 distinct ordered origin/destination
pairs, drawn deterministically from interior road vertices of the same
Gorgan fixture, with 100 pairs in each straight-line distance band.
The case-file SHA-256 was identical for all three engines:
bfcc83cd8a4229bbf298c90d0647c38564af1f589415ba959d5af84149512180.

| Straight-line distance | Valhalla accepted | OSRM accepted | GraphHopper accepted |
| --- | ---: | ---: | ---: |
| 200-1500 m | 98/100 | 97/100 | 98/100 |
| 1500-4000 m | 100/100 | 99/100 | 100/100 |
| 4000-12000 m | 94/100 | 84/100 | 93/100 |
| Total | 292/300 | 280/300 | 291/300 |

The other responses were rejected as invalid_response by the common
validator: 8, 20 and 9 respectively. All three accepted the same 280
cases; eight were rejected by all. There were 863 accepted responses
among 900 engine/case combinations. The sampled vertices are not
independently verified eligible driving endpoints and can include
non-car highways. The validator reports a generic reason, so do not
attribute every rejection to a routing defect. Investigating snap
distance, route distance consistency and access restrictions in rejected
cases is part of the next route-quality study. None of the observed rates
is a measured accuracy, route legality or expected-route availability rate.

The out-of-coverage control, two points near (0,0), was rejected by all
three engines. Valhalla and GraphHopper returned HTTP 400; OSRM's response
failed shared route validation. The latter is not evidence that OSRM
natively refused the request. The benchmark succeeds when its pinned
regression requests and rejection control pass and exploratory results
are reported, not when every unlabelled case yields a route.

The repeated p95 at concurrency 8 was 19.618 ms for Valhalla, 8.217 ms for
OSRM and 20.667 ms for GraphHopper. This supports retaining OSRM as a speed
baseline. Do not select a fastest ETA as the most accurate one.

### pgRouting feasibility

The same run separately installed the Ubuntu packaged pgRouting 3.6.1
extension (3.6.1-1ubuntu0.1) on PostgreSQL 16.16. The isolated database
used a Unix socket and a synthetic directed graph. All five assertions
passed: shortest cost, forbidden reverse traversal, changed path after
a cost update, no path after closures, and avoidance of an omitted
forbidden transition in an edge-state graph.

This establishes the suitability of SQL graph experiments. It is not an
OSM import, real turn-restriction qualification, map-matching benchmark
or comparable pgRouting latency result. The application would need a
road topology import, point snapping, directed access rules, turn-state
construction and geometry reconstruction before using it as a driving
engine. See the [pgRouting manual](https://docs.pgrouting.org/) for
available algorithms and version-specific maturity; a shortest-path
function alone cannot supply that model.

The architecture decision remains Valhalla for the independent alpha,
with OSRM and GraphHopper for comparisons and pgRouting for controlled
graph experiments. Field-verified legality, labelled expected-route and
negative cases, and comparative travel-time evaluation are later
validation gates, not evidence produced by this run.
