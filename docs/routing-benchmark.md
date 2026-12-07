# Local routing benchmark

Run this against an operator-managed Valhalla endpoint on loopback. For Gorgan,
use the country-aware graph and check that the road-side and country probes pass
before measuring it. The benchmark uses public example coordinates, not trip logs.

```bash
uv run python -m scripts.benchmark --url http://127.0.0.1:18003 --cases tests/scenarios/gorgan.json --repeat 2
uv run python -m scripts.benchmark --url http://127.0.0.1:18003 --cases tests/scenarios/gorgan.json --repeat 20 --concurrency 1
uv run python -m scripts.benchmark --url http://127.0.0.1:18003 --cases tests/scenarios/gorgan.json --repeat 20 --concurrency 4
uv run python -m scripts.benchmark --url http://127.0.0.1:18003 --cases tests/scenarios/gorgan.json --repeat 20 --concurrency 8
```

This dispatches batches of up to the specified size. The next batch waits for
the preceding batch to finish. Durations use a nearest-rank percentile;
throughput is measured requests divided by batch wall time. Non-successful
responses are kept in the report, and a route-less response is not a success.
The authorization and HTTPX connection pool are exercised; the FastAPI side
runs in-process through ASGI transport, not through an external HTTP listener.
This is a short burst test, not a sustained capacity or service-level test.

## Example local run, 2026-12-06

Windows Python 3.12.8 with Valhalla 3.8.3 on WSL Ubuntu 22.04 and a local
country-aware Gorgan graph. Three public scenarios (urban, short, reverse),
six warm-up requests, then one run per setting in the order shown:

| Concurrency | Routed | p50 (ms) | p95 (ms) | p99 (ms) | Requests/s |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 1 | 60/60 | 52.9 | 56.3 | 60.9 | 18.83 |
| 4 | 60/60 | 61.5 | 67.7 | 69.1 | 60.57 |
| 8 | 60/60 | 71.7 | 89.0 | 93.0 | 84.06 |

No request returned a non-200 status. The Valhalla process alone reported peak
RSS of about 70 MiB and about one second of cumulative CPU time across the
session, at the resolution reported by Linux `ps`. These readings do not
include the Python process or the rest of the system, and the short run does
not measure memory growth or steady-state CPU cost. Repeated local queries may
benefit from warm graph or OS caches. Do not extrapolate to production traffic.
