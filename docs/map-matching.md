# Candidate map matching

The optional POST /v1/match endpoint is disabled unless RAHVANE_ENABLE_MAP_MATCHING=1 and an operator-managed Valhalla URL are configured. It requires the backend bearer token and explicit consent. Submit 3–64 ordered samples with point, accuracy_m (1–30) and elapsed_ms on a monotonic clock. The window is at most five minutes, successive samples must be at most 15 seconds apart, and implausible displacement is rejected. The API does not independently establish a device clock, freshness, authenticity or driving mode.

Valhalla map_snap receives only the ordered coordinates and bounded search options. The result is a candidate, not confirmed road identity. Incomplete or interpolated matches, discontinuities, alternate paths, nonmonotone edge progress, inconsistent offsets and excessive snapping produce an empty uncertain result. Edge identifiers are decimal strings scoped to the current graph. Parallel roads and other plausible paths can remain ambiguous even when the engine returns one candidate.

No samples are persisted by this endpoint. Keep access and request-body logging disabled at the API, engine and proxy. The caller must not send real location samples without informed consent. This endpoint is not wired to live navigation or automated turn instructions.

## Synthetic local check

On the corrected Gorgan graph, a fixed public route was sampled and perturbed deterministically by a few metres. All 24 artificial samples returned candidate matches; the maximum computed sample-to-match offset was 4.646 m. This measures snapping of a synthetic replay, not ground-truth road identity or GPS accuracy. The test does not use a recorded journey.

With the operator-controlled loopback backend running and the optional endpoint enabled, set its disposable access token in the environment and run:

```sh
uv run python -m scripts.check_map_matching --url http://127.0.0.1:8000 --origin 36.84 54.43 --destination 36.85 54.44
```

The check generates synthetic samples from the independent route and reports aggregate counts and offsets only. A representative physical-device and road-level validation set remains necessary before using matching for navigation.

The pinned Monaco fixture produced 26 artificial samples, including one interpolated point. The expected result is uncertain with no returned points. The integration workflow checks that rejection rather than treating interpolation as a confirmed match.
