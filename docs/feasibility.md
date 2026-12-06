# Feasibility notes

## Provider access

- [Neshan platform](https://platform.neshan.org/) advertises traffic-aware directions, search and geocoding, with usage-based billing. Credentials, exact quotas, storage, cross-provider display, benchmarking and training rights remain unverified. Keep disabled.
- [Balad services](https://services.balad.ir/) could not be retrieved during initial research. No official contract or access verified. Keep disabled.
- [Neshan official MCP](https://github.com/NeshanMaps/Neshan-MCP) exists; repository license was not identified in GitHub metadata. The unofficial [Neshan MCP](https://github.com/sepehr071/neshan-mcp) and [Balad MCP](https://github.com/sepehr071/balad-mcp) exist but are not evidence of permission to use their upstream endpoints. No code copied.
- [OSM](https://www.openstreetmap.org/copyright) is ODbL data. Attribution and applicable share-alike requirements must be respected independently of private application code. Do not mix proprietary datasets with OSM without a license review.

## Independent engine

[Valhalla](https://github.com/valhalla/valhalla) is the provisional first engine because its API supports alternate routes, map matching and time-dependent costing with suitable traffic data. Traffic feeds are not included simply by importing OSM. [OSRM](https://github.com/Project-OSRM/osrm-backend) is a useful baseline; [GraphHopper](https://github.com/graphhopper/graphhopper) offers customizable routing; [pgRouting](https://github.com/pgRouting/pgrouting) enables SQL-level graph experiments but requires more graph preparation. No local CPU, RAM or quality benchmark has been run.

[Valhalla API](https://valhalla.github.io/valhalla/api/route/api-reference/) documents OSRM response format and GeoJSON geometry. Start with a two-point driving request, no additional travel-mode claims. [Geofabrik Iran](https://download.geofabrik.de/asia/iran.html) provides a PBF extract. Use an appropriately buffered Gorgan-area extract, record its timestamp and checksum, then build tiles using a pinned Valhalla version following upstream build documentation. Docker was not available on the initial Windows environment; graph import and live routing remain pending.

## Evaluation gates

The first slice normalizes responses and rejects obvious geometric and numeric faults. It does not prove turn legality, deduplicate parallel roads, calibrate ETA or infer live traffic. Compare candidates with identical trip settings. Evaluate ETA error separately from route choice: a trip does not reveal the actual travel time of untraveled alternatives. Use temporal and geographic holdouts when sufficient consented observations exist.

Relevant research: [A review of recent advances in time-dependent vehicle routing](https://doi.org/10.1016/j.ejor.2024.06.016) and [Road traffic estimation and algorithmic routing in a spatially dependent network](https://doi.org/10.1111/sjos.12780). These motivate testing dynamic costs and uncertainty, not claiming novelty or accuracy.

Next: live graph validation, legal provider clearance, matched-route grouping, transparent ranking, and an evaluation harness. Defer storage, Redis, Rust and learning until needed.
