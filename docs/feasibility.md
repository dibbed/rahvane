# Feasibility notes

## Provider access

- [Neshan platform](https://platform.neshan.org/) advertises traffic-aware directions, search and geocoding, with usage-based billing. Credentials, exact quotas, storage, cross-provider display, benchmarking and training rights remain unverified. Keep disabled.
- [Balad services](https://services.balad.ir/) could not be retrieved during initial research. No official contract or access verified. Keep disabled.
- [Neshan official MCP](https://github.com/NeshanMaps/Neshan-MCP) exists; repository license was not identified in GitHub metadata. The unofficial [Neshan MCP](https://github.com/sepehr071/neshan-mcp) and [Balad MCP](https://github.com/sepehr071/balad-mcp) exist but are not evidence of permission to use their upstream endpoints. Their current main-branch licenses are PolyForm Noncommercial 1.0.0, with earlier MIT releases explicitly retained under MIT. Commercial use requires separate permission. No code copied.
- [OSM](https://www.openstreetmap.org/copyright) is ODbL data. Attribution and applicable share-alike requirements must be respected independently of private application code. Do not mix proprietary datasets with OSM without a license review.

## Independent engine

[Valhalla](https://github.com/valhalla/valhalla) is the provisional first engine because its API supports alternate routes, map matching and time-dependent costing with suitable traffic data. Traffic feeds are not included simply by importing OSM. [OSRM](https://github.com/Project-OSRM/osrm-backend) is a useful baseline; [GraphHopper](https://github.com/graphhopper/graphhopper) offers customizable routing; [pgRouting](https://github.com/pgRouting/pgrouting) enables SQL-level graph experiments but requires more graph preparation. Valhalla (MIT), OSRM (BSD-2-Clause), GraphHopper (Apache-2.0) and pgRouting (GPL-2.0) have distinct license obligations. MapLibre GL JS and Ferrostar use BSD-3-Clause. No comparative CPU, RAM or route quality benchmark has been run.

[Valhalla API](https://valhalla.github.io/valhalla/api/route/api-reference/) documents OSRM response format and GeoJSON geometry. Start with a two-point driving request, no additional travel-mode claims. [Geofabrik Iran](https://download.geofabrik.de/asia/iran.html) provides a PBF extract. Use an appropriately buffered Gorgan-area extract, record its timestamp and checksum, then build tiles using a pinned Valhalla version following upstream build documentation. Docker was not available on the initial Windows environment. A local Gorgan graph and live HTTP routing were verified using Windows and WSL; see [local engine validation](local-engine.md).

## Evaluation gates

The first slice normalizes responses and rejects obvious geometric and numeric faults. It does not prove turn legality, deduplicate parallel roads, calibrate ETA or infer live traffic. Compare candidates with identical trip settings. Evaluate ETA error separately from route choice: a trip does not reveal the actual travel time of untraveled alternatives. Use temporal and geographic holdouts when sufficient consented observations exist.

Relevant research: [A review of recent advances in time-dependent vehicle routing](https://doi.org/10.1016/j.ejor.2024.06.016) and [Road traffic estimation and algorithmic routing in a spatially dependent network](https://doi.org/10.1111/sjos.12780). These motivate testing dynamic costs and uncertainty, not claiming novelty or accuracy.

The initial ranking uses reported ETA plus an optional distance penalty in seconds. Exact coordinate-sequence grouping is not road-level matching. A sequential latency benchmark is available. Next: legal provider clearance, road-level matching and consent-based ETA evaluation. Defer storage, Redis, Rust and learning until needed.
