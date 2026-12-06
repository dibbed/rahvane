# ETA evaluation protocol

This command compares a provider's unmodified ETA with an experimental median-error correction. It does not collect trips or calibrate the live API.

## Input

Keep the JSON file under the ignored `data/` directory, outside Git. Each record must describe a completed, consented trip and a prediction made before travel on the same route, mode and departure conditions. Do not retain external provider data without permission. The following is a synthetic example of the schema, not a measured trip.

```json
[
  {
    "trip_id": "example-001",
    "provider": "valhalla",
    "predicted_at": "2026-01-08T09:00:00Z",
    "completed_at": "2026-01-08T09:05:00Z",
    "predicted_s": 280,
    "actual_s": 300
  }
]
```

Use opaque trip identifiers, not names, account IDs, addresses or GPS traces. Use one prediction per trip and provider. Timestamps must include an offset. Distances and routes are deliberately absent from this evaluation input; verifying that the actual trip corresponds to the predicted route is the responsibility of the data preparation process. Do not use the duration of a driven route as ground truth for an alternative that was not driven.

## Split and metrics

- Training: completion at or before the cutoff.
- Holdout: prediction at or after the cutoff.
- Trips spanning the cutoff are excluded. A trip ID cannot appear in different splits, including across providers. Duplicate trip/provider observations are rejected.
- For each provider, the bias is the median of training residuals (actual minus predicted seconds). Fewer than 20 training observations disables the correction by default. This is a preliminary threshold, not evidence of statistical adequacy.
- Corrected ETA is max(1 second, predicted ETA plus training bias). Raw and corrected errors are calculated on the same holdout records.
- Report count, MAE, median absolute error, RMSE, mean signed error and nearest-rank P90 absolute error, all in seconds. Missing metrics and unavailable bias are null.

```sh
uv run python -m scripts.evaluate_eta --input data/trips.json --cutoff 2026-01-10T00:00:00Z
```

The command writes aggregate results to stdout without trip identifiers. It makes no network requests. Keep any redirected reports local until their data-use and privacy implications are reviewed.

## Limits

Temporal holdout alone does not establish generalization across users, cities or traffic conditions. There is no user-level or geographical split, uncertainty interval, route-choice experiment or significance test yet. Provider scores may use different holdout trips and must not be interpreted as a paired provider comparison. Only within-provider raw versus corrected errors use the same observations.

The test suite uses synthetic data. No real travel observations have been evaluated, and no gain in ETA accuracy has been established.
