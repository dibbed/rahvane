# Rahvane

> **Project status: Paused**
>
> Development is currently on hold. I may return to Rahvane in the future when I have the time to continue working on it. The repository will remain available for anyone interested in exploring the project. Thanks for your interest and support!

Rahvane is a routing backend for comparing route candidates and evaluating travel-time estimates.

The alpha supports an operator-managed Valhalla instance, a Persian web planner and a native Android planner. The Neshan v4 adapter is implemented and contract-tested but deliberately not registered with the application. Balad routing remains unimplemented; its official place-search adapter is contract-tested but deliberately not registered. Both external services require access and data-use clearance. No comparative accuracy claims have been established.

## Development

Python 3.12+ and uv are required.

```sh
uv sync --locked
uv run pytest -q
uv run ruff check .
uv run uvicorn rahvane.api:app --host 127.0.0.1 --no-access-log
```

Set `RAHVANE_ACCESS_TOKEN` to a random secret and `VALHALLA_URL` to a trusted Valhalla server with a built routing graph. Export these variables in the shell before starting the API. The example environment file is documentation, not automatically loaded.

`GET /health` checks the API process. `POST /v1/routes` requires a bearer token. Example JSON:

```json
{"origin":{"lat":36.84,"lon":54.43},"destination":{"lat":36.85,"lon":54.44},"alternates":1}
```

Set distance_penalty_s_per_km in the request to apply an optional distance preference. Ranking exposes the component costs; identical coordinate sequences are grouped without deleting provider estimates. The default score is reported ETA, not a calibrated prediction.
The ranking also reports a selection reason and the equivalent-second margin
to the runner-up (null if unavailable). A tie is resolved by input order.
This margin is not a confidence interval or a guarantee of route quality.

Set `compare_geometry: true` to include pairwise geometry comparison in the response. The default is off. Each pair reports a sampled discrete Fréchet distance (metres), sample counts and spacing, and signed ETA and distance differences (right minus left). Sampling targets 50 m spacing with at most 128 points per route; long routes have coarser spacing. Comparison is skipped when there are fewer than two candidates, more than six candidates, more than 20,000 total geometry vertices, or a zero-length geometry.

Fréchet distance measures ordered shape similarity; it is not evidence that two routes use the same directed road edges. Nearby parallel roads, tunnels and bridges may still look similar. Do not use this score to merge routes, infer traffic, or change ranking. Exact geometry grouping remains a separate operation. Exact edge-walk checks on the independent graph are documented in [directed edge overlap](docs/edge-overlap.md); matching external shapes remains pending.

The response contains provider estimates in metres and seconds, with GeoJSON-order coordinates (longitude, latitude). Traffic freshness and restriction verification are unknown. Empty results produce a 503 with provider status, not fabricated geometry.

Use a self-hosted Valhalla instance and an appropriate OSM extract. See [feasibility notes](docs/feasibility.md) and [local engine validation](docs/local-engine.md) for graph setup, live checks and measured benchmarks. The public Valhalla demo is not a production dependency. Keep map files outside Git.

This is a local development API, not an internet-facing deployment. Local requests are bounded to 16 KiB and a per-process token bucket of 120 requests/minute. Before exposing it, add a TLS ingress, distributed rate limits, authenticated user accounts and operational monitoring.


## Offline ETA evaluation

Run the experimental median-bias baseline on lawfully obtained, consented observations:

```sh
uv run python -m scripts.evaluate_eta --input data/trips.json --cutoff 2026-01-10T00:00:00Z
```

See [evaluation protocol](docs/eta-evaluation.md) for the observation format and split rules. Opt-in trip timing is disabled by default, and evaluation does not change live routing.

## Web client

The local Persian route planner uses React, TypeScript and MapLibre. See [web setup](docs/web.md) for running it against the authenticated backend, preparing local OSM linework and browser tests. External providers remain disabled.

For permitted offline MCP responses, see [MCP imports](docs/mcp-import.md).

Android can download an OSM place index for explicit [offline search](docs/places.md). The optional [map matching endpoint](docs/map-matching.md) returns conservative candidates from Valhalla and remains disabled by default.

## Android planner

See [Android setup and feature boundaries](docs/android.md). Android can show
a qualified pre-trip preview of supported maneuvers when enabled by the
operator. This is not live voice guidance, on-device route calculation or
validated navigation while driving.

For the architecture decision and independent engine results, see the [phase-zero review](docs/phase-zero.md) and [engine comparison](docs/engine-benchmark.md).

For development evidence, see the [local workload benchmark](docs/routing-benchmark.md)
and [desktop offline graph check](docs/offline-routing.md). Neither is a
production or on-device performance claim.

## Opt-in evaluation

See [trip recording](docs/trips.md) for the disabled-by-default local timing store and export. See [API limits](docs/security.md) for local security boundaries.


### Container smoke test

Run `bash scripts/docker_smoke.sh` from the repository root on Linux with
Docker and curl installed. It builds and starts the API with a synthetic
read-only map on loopback, checks non-root execution and bearer authorization,
and verifies request URLs are not written to the default container logs.
The fixture has no routing engine and does not cover live routes.

`/health` reports process liveness. `/ready` returns 503 when no Valhalla
instance is configured or its non-verbose `/status` response is unavailable
or invalid. Probes are time- and size-bounded, with only one active per API
process. A successful response does **not** qualify the graph or prove a
route can be calculated. Restrict probe access to internal monitoring at the
ingress and use the graph qualification check before serving routes.

### Provider boundary

The router independently checks candidate count (at most three per provider),
provider identity, endpoint direction, geometry length and speed plausibility
before ranking. An invalid batch is excluded without discarding other providers'
responses. These checks do not establish road legality, turn restrictions or
traffic conditions.

### Hosted integration checks

See [cloud integration](docs/cloud-integration.md) for the disposable GitHub Actions graph, HTTP, browser and Android checks. No persistent server is required.

## License

Rahvane's original source code and associated documentation are available under the [MIT License](LICENSE).

The OpenStreetMap data fixtures and derived map data retain their applicable [ODbL 1.0 terms](https://www.openstreetmap.org/copyright). See [fixture provenance and licensing](tests/fixtures/osm/README.md). Third-party software, including dependencies and bundled upstream components, retains its respective licenses and notices. This license does not grant access to or reuse rights for Neshan, Balad, or other third-party services and data.

Rahvane is an experimental project, not a production-ready driving navigator.
