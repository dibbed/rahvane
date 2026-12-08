# Feasibility notes

## Provider access

- [Neshan platform](https://platform.neshan.org/) advertises traffic-aware directions, search and geocoding, with usage-based billing. Credentials, exact quotas, storage, cross-provider display, benchmarking and training rights remain unverified. The isolated adapter follows the [official v4 directions contract](https://platform.neshan.org/docs/api/routing-category/routing): a GET with an Api-Key header, latitude/longitude request parameters, overview polyline and numeric leg metrics. It is not registered with the API. Its precision-5 decoder follows the linked encoded-polyline specification and is checked against synthetic fixtures; live response compatibility remains unverified. The service requests live traffic but its traffic freshness is unknown. Do not rank it against static routes or retain its outputs until the relevant permissions and comparability policy are established.
- [Balad developer documentation](https://services.balad.ir/llms.txt) was accessible on 2026-12-07. It documents maps, static images, place search, geocoding and reverse geocoding. The public documentation does not establish a routing contract. The [official search contract](https://services.balad.ir/dashboard/docs/llms/search.md) uses a private server key, text, map-center coordinates in longitude/latitude order and an optional result limit. The isolated adapter is tested against synthetic responses only; it sends no user location and is not registered. Live access, permitted retention and cross-provider data use remain unverified. Keep disabled.
- [Neshan official MCP](https://github.com/NeshanMaps/Neshan-MCP) exists; repository license was not identified in GitHub metadata. The unofficial [Neshan MCP](https://github.com/sepehr071/neshan-mcp) and [Balad MCP](https://github.com/sepehr071/balad-mcp) exist but are not evidence of permission to use their upstream endpoints. Their current main-branch licenses are PolyForm Noncommercial 1.0.0, with earlier MIT releases explicitly retained under MIT. Commercial use requires separate permission. No code copied.
- [OSM](https://www.openstreetmap.org/copyright) is ODbL data. Attribution and applicable share-alike requirements must be respected independently of private application code. Do not mix proprietary datasets with OSM without a license review.

## Independent engine

[Valhalla](https://github.com/valhalla/valhalla) is the provisional first engine because its API supports alternate routes, map matching and time-dependent costing with suitable traffic data. Traffic feeds are not included simply by importing OSM. [OSRM](https://github.com/Project-OSRM/osrm-backend) is a useful baseline; [GraphHopper](https://github.com/graphhopper/graphhopper) offers customizable routing; [pgRouting](https://github.com/pgRouting/pgrouting) enables SQL-level graph experiments but requires more graph preparation. Valhalla (MIT), OSRM (BSD-2-Clause), GraphHopper (Apache-2.0) and pgRouting (GPL-2.0) have distinct license obligations. MapLibre GL JS and Ferrostar use BSD-3-Clause. See the [independent engine benchmark](engine-benchmark.md) for the initial CPU, RAM and response-time comparison; road quality remains unverified.

[Valhalla API](https://valhalla.github.io/valhalla/api/route/api-reference/) documents OSRM response format and GeoJSON geometry. Start with a two-point driving request, no additional travel-mode claims. [Geofabrik Iran](https://download.geofabrik.de/asia/iran.html) provides a PBF extract. Use an appropriately buffered Gorgan-area extract, record its timestamp and checksum, then build tiles using a pinned Valhalla version following upstream build documentation. Docker was not available on the initial Windows environment. A local Gorgan graph and live HTTP routing were verified using Windows and WSL; see [local engine validation](local-engine.md).

## Evaluation gates

The first slice normalizes responses and rejects obvious geometric and numeric faults. It does not prove turn legality, deduplicate parallel roads, calibrate ETA or infer live traffic. Compare candidates with identical trip settings. Evaluate ETA error separately from route choice: a trip does not reveal the actual travel time of untraveled alternatives. Use temporal and geographic holdouts when sufficient consented observations exist.

Relevant research: [A review of recent advances in time-dependent vehicle routing](https://doi.org/10.1016/j.ejor.2024.06.016) and [Road traffic estimation and algorithmic routing in a spatially dependent network](https://doi.org/10.1111/sjos.12780). These motivate testing dynamic costs and uncertainty, not claiming novelty or accuracy.

The initial ranking uses reported ETA plus an optional distance penalty in seconds. Optional sampled discrete Fréchet distance measures geometry similarity; neither it nor exact coordinate-sequence grouping proves road-level matching. A sequential latency benchmark is available. Next: legal provider clearance, road-level matching and consent-based ETA evaluation. Defer storage, Redis, Rust and learning until needed.


## Provider capability review (2026-12-08)

Documentation is evidence of a published interface, not account access,
data-use permission or a measured service level.

| Capability | Neshan | Balad |
| --- | --- | --- |
| Authentication | Server API key, Api-Key header | Private server key, Bearer header; restricted public keys for map display |
| Driving routes and alternatives | Documented v4; boolean alternative flag | No public routing contract found |
| Traffic-aware and time-based routing | Live, predictive and typical routing advertised | No public routing contract found |
| Search, geocoding, reverse geocoding | Documented | Documented |
| Matrix and map matching | Documented | Not found in public catalog |
| Route shape and instructions | Encoded overview, numeric leg metrics, step instructions and polylines | No public routing contract found |
| Raw segment traffic feed | Not established | Not established |
| Pricing and quotas | Usage-based; current rates and key limits unverified | Organization-dependent monthly quota and tiers; current rates unverified |
| SLA | Advertised uptime is not a contractual SLA | Not established |
| Storage, commercial use, cross-provider display, benchmarking and statistical training | Unverified | Unverified |

Sources: [Neshan API index](https://platform.neshan.org/docs/),
[v4 directions](https://platform.neshan.org/docs/api/routing-category/routing/),
[Neshan home](https://platform.neshan.org/),
[Balad public index](https://services.balad.ir/llms.txt),
[authentication](https://services.balad.ir/dashboard/docs/llms/organizations-and-keys.md),
[pricing](https://services.balad.ir/dashboard/docs/llms/usage-and-pricing.md),
[geocoding](https://services.balad.ir/dashboard/docs/llms/geocoding.md),
[reverse geocoding](https://services.balad.ir/dashboard/docs/llms/reverse-geocoding.md)
and [map attribution](https://services.balad.ir/dashboard/docs/llms/maps.md).
Balad documents visible Balad and OSM credit on its maps, private keys on
trusted servers, and billing for successful requests. Its quota is not
universally free. The Neshan terms and pricing URLs returned the homepage
rather than the requested documents on this review. A successful HTTP
status alone is not evidence that the terms were retrieved.

Before activation, obtain the applicable service agreement and written
clarification of route geometry and instruction display on independent maps,
cross-provider comparison, caching and retention, derived statistics and
model fitting, attribution, geographic/vehicle restrictions, quotas, unit
prices and SLA. Confirm traffic timestamps and permitted use. Obtain
owner-approved credentials and a cost cap, then run bounded contract probes
using public test points. For Balad routing, obtain an official contract first.
Keep both adapters isolated until those conditions are met. Do not use
unofficial wrappers to bypass them.

## Reference repository inventory

GitHub metadata was retrieved on 2026-12-08. All repositories below were
accessible and not archived at that check. Last push is a maintenance
signal, not proof of active support. A missing license means no reuse
permission was established. The five unofficial sepehr071 repositories
listed below have current PolyForm Noncommercial 1.0.0 notices, with
earlier MIT releases explicitly retained under their original terms.
No third-party source is incorporated by this review.

| Repository | Last push (UTC date) | License / evidence | Relevance |
| --- | --- | --- | --- |
| [NeshanMaps/Neshan-MCP](https://github.com/NeshanMaps/Neshan-MCP) | 2026-10-12 | Not identified | Official MCP reference |
| [sepehr071/balad-mcp](https://github.com/sepehr071/balad-mcp) | 2026-12-01 | PolyForm NC | Unofficial API wrapper |
| [sepehr071/neshan-mcp](https://github.com/sepehr071/neshan-mcp) | 2026-12-01 | PolyForm NC | Unofficial API wrapper |
| [vahidbaghi/neshan-routes](https://github.com/vahidbaghi/neshan-routes) | 2026-10-17 | Not identified | Multiple route display |
| [SepehrGhr/Neshan-MCP-Server](https://github.com/SepehrGhr/Neshan-MCP-Server) | 2026-07-08 | Not identified | MCP reference |
| [arazshah/mapathon-ai](https://github.com/arazshah/mapathon-ai) | 2026-09-11 | Not identified | Persian spatial assistant |
| [Parinaz11/EDS3_ICDS_Neshan_Project](https://github.com/Parinaz11/EDS3_ICDS_Neshan_Project) | 2026-07-05 | Not identified | Shortest-path research |
| [HamidRezaHeidari/Navigation-with-NESHAN-API](https://github.com/HamidRezaHeidari/Navigation-with-NESHAN-API) | 2025-10-30 | MIT | API integration |
| [AshE-96/Nova](https://github.com/AshE-96/Nova) | 2025-02-17 | Not identified | Route optimization |
| [1995parham/neshan-rs](https://github.com/1995parham/neshan-rs) | 2025-02-17 | GPL-3.0 | Rust API client |
| [DenaSon/laravel-neshan](https://github.com/DenaSon/laravel-neshan) | 2025-05-24 | MIT | PHP API client |
| [common-repository/neshan-maps](https://github.com/common-repository/neshan-maps) | 2024-10-31 | GPL-2.0 | WordPress mirror |
| [sepehr071/iran-mcp](https://github.com/sepehr071/iran-mcp) | 2026-12-06 | PolyForm NC | Unofficial service collection |
| [sepehr071/iran-roads-mcp](https://github.com/sepehr071/iran-roads-mcp) | 2026-12-01 | PolyForm NC | Road advisory reference |
| [sepehr071/iran-weather-mcp](https://github.com/sepehr071/iran-weather-mcp) | 2026-12-01 | PolyForm NC | Weather reference |
| [VahhabBM/tehran-smart-route-planner](https://github.com/VahhabBM/tehran-smart-route-planner) | 2026-11-07 | Not identified | OSM routing with simulated traffic |
| [mghatee/Tehran-Network-GPS-Dataset](https://github.com/mghatee/Tehran-Network-GPS-Dataset) | 2018-12-06 | Not identified | Historical GPS research data |
| [rezaneo7/Tehran-s-Traffic-Sensors-Analysis](https://github.com/rezaneo7/Tehran-s-Traffic-Sensors-Analysis) | 2022-03-15 | Not identified | Historical traffic research |
| [MohammadAmin-Andy/iran-public-transport](https://github.com/MohammadAmin-Andy/iran-public-transport) | 2026-07-25 | ODbL 1.0 database notice | Public transport data |
| [marucjmar/any-routing](https://github.com/marucjmar/any-routing) | 2026-10-18 | MIT | Modular directions providers |
| [maplibre/maplibre-gl-directions](https://github.com/maplibre/maplibre-gl-directions) | 2026-12-07 | MIT | Map routing display |

The [NeshanMaps](https://github.com/NeshanMaps) and
[OSMIran](https://github.com/OSMIran) organizations were also accessible.
Repository descriptions above indicate leads; they do not establish that
an implementation works, that its data can be redistributed, or that its
algorithms outperform alternatives. No historical GPS dataset was imported.

## Engine decision and comparison protocol

| Engine | Deployment and integration | Routing capabilities | Decision |
| --- | --- | --- | --- |
| [Valhalla](https://github.com/valhalla/valhalla) | C++, graph tiles, HTTP/Python wheel, experimental native mobile wrapper | Alternatives, map matching, per-request costing, time-dependent costs with supplied speeds, multimodal support | Retain for current implementation |
| [OSRM](https://github.com/Project-OSRM/osrm-backend) | C++, preprocessing and CH/MLD, HTTP | Alternatives, matching, matrices, turn restrictions; traffic speed updates require prepared inputs and graph customization | First independent baseline |
| [GraphHopper](https://github.com/graphhopper/graphhopper) | JVM, graph import, HTTP | Alternatives, matching, configurable speed/priority and turn costs; not an included live traffic feed | Second independent baseline |
| [pgRouting](https://github.com/pgRouting/pgrouting) | PostgreSQL/PostGIS, SQL graph modeling | Shortest and k-shortest paths; application must supply network, directed costs, matching and restrictions | Research tool, not initial navigation backend |

Sources: [Valhalla routing reference](https://valhalla.github.io/valhalla/api/route/api-reference/),
[OSRM API](https://project-osrm.org/docs/v5.24.0/api/),
[OSRM traffic update tests](https://github.com/Project-OSRM/osrm-backend/blob/master/features/testbot/traffic_speeds.feature),
[GraphHopper custom models](https://github.com/graphhopper/graphhopper/blob/master/docs/core/custom-models.md),
[GraphHopper profiles](https://github.com/graphhopper/graphhopper/blob/master/docs/core/profiles.md),
[pgRouting documentation](https://docs.pgrouting.org/).
GitHub recorded pushes on December 6 or 7, 2026 for all four engines.
Valhalla's MIT COPYING file, OSRM BSD-2-Clause, GraphHopper Apache-2.0
and pgRouting GPL-2.0 were reviewed at repository level. MapLibre Native
reports BSD-2-Clause, MapLibre GL JS and Ferrostar BSD-3-Clause, and
valhalla-mobile MIT. A complete audit of pinned transitive dependencies
and redistributed binaries remains a release gate. OSM's ODbL is a data
license, not permission to mix proprietary feeds into a derivative database.

All engines can consume or be prepared from OSM network data, but Iranian
country metadata, turn restrictions, routing legality and boundary behavior
require local qualification. Do not infer Iran route quality from the
availability of an import format.

The original Valhalla measurements are documented in
[routing-benchmark.md](routing-benchmark.md). The first measured
three-engine comparison is now in [engine-benchmark.md](engine-benchmark.md).
All three engines passed the bounded public cases on one hosted runner;
pgRouting and independent route-quality validation remain outstanding.

For an engine decision beyond the current alpha, pin each engine and its
profile, use the same dated Gorgan extract, country metadata where supported
and public origin/destination pairs, and record graph-build wall time,
disk size, peak RSS and CPU separately. Extend the three pinned cases with
one-way streets, turn restrictions, parallel roads, long and cross-region
routes and no-route cases. Keep unsupported scenarios as failures or
explicitly unsupported, not omitted successes. Record raw engine and
normalized HTTP latency (p50/p95/p99), availability, invalid routes,
distance, ETA, and geometry. Measure cold and warm runs with identical
hardware, concurrency, request limits and predeclared repetitions. Do
not use public demos for load testing. Compare route legality against
reviewed ground truth; engine agreement is not truth. For pgRouting,
include graph construction and the required snapping/restriction logic,
or mark the navigation comparison incomplete.

## Related work and acceptance

Existing multi-provider display plugins already demonstrate interchangeable
route sources. This is not a novelty claim. Research on
[open-source map matching](https://doi.org/10.1111/tgis.13107) motivates
benchmarking ambiguity and route adherence rather than trusting nearest
road geometry. The time-dependent routing research linked above motivates
explicit time validity and comparable departure conditions. The current
architecture uses these distinctions: independent routing is always
available within qualified coverage, provider results are validated
before ranking, edge overlap is not route fusion, and calibrated ranking
stays offline until supported by independent observations.

Research acceptance for the independent alpha is a repeatable, qualified
local graph; no fabricated routes; bounded requests; observable failures;
and runnable contract, integration and offline checks. The existing
Gorgan and Aliabad tests establish bounded feasibility only.

For a comparative pilot, preregister route and user eligibility, temporal
and geographic holdouts, meaningful improvement and non-inferiority
margins before viewing outcomes. Report MAE, median absolute error, RMSE,
signed error, P90, interval coverage, paired confidence intervals,
invalid-route rate, availability, reroutes, latency, CPU/RSS and cost per
trip. Include single-provider and simple ETA/distance baselines and compare
on the same driven route only where valid. Route-choice improvement needs
a separate safe repeated-trip or controlled study. No accuracy target is
claimed achieved; numeric pilot thresholds depend on sample variability,
safety requirements and the approved cost budget.

Phase-zero decision: proceed with the independent engine and keep
commercial providers disabled. The repository and chosen architecture
already exist. Outstanding gates are the expanded engine comparison and route-quality
validation, owner agreement on the [proposed pilot targets and research
decisions](research-decisions.md), and provider permission, pricing and
live compatibility. Dataset reviews do not establish reuse rights.
No provider credentials, service purchases, private data collection or
production deployment are authorized by this review.
