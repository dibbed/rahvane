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

Temporal holdout alone does not establish generalization across users, cities or traffic conditions. There is no user-level or geographical split, route-choice experiment or significance test yet. Optional paired holdout uncertainty is described below; experimental offline prediction intervals are described below. Provider scores may use different holdout trips and must not be interpreted as a paired provider comparison. Use the explicit paired provider comparison below when the same trip and route have been independently verified.

The test suite uses synthetic data. No real travel observations have been evaluated, and no gain in ETA accuracy has been established.

## Proposed pilot safeguards

Keep collection disabled unless a separate pilot is approved. The current
backend enables the local store only if `RAHVANE_TRIPS_PATH` is set. Explain
exactly which timing fields are kept and how participants can omit or delete
a trip. No location trail, coordinates or user identity are stored in the
trip table, but timing records are still sensitive.

The current clock starts when the start request reaches the server and stops
at completion. Delayed taps, stops and route deviations can distort the
elapsed time; adherence is self-reported, so this is not pure driving time.
Restrict local SQLite and export access. Purging runs on startup/use, not
on a wall-clock schedule. Arrange a local purge job separately if real data
are enabled. The database uses a 30-day cutoff from the start timestamp;
export copies are not purged by the code.

Before reviewing holdout outcomes, document eligibility, the temporal cutoff
and the minimum meaningful improvement. Report unique trips and excluded
crossings. Estimate uncertainty over paired trips if the sample supports it;
account for repeat-trip clustering where known. Do not collect user or route
identifiers simply to build another split; that requires separate design
review. Do not enable correction from synthetic evidence or a single small
split.

## Synthetic smoke run

On five fabricated rows (two training, two holdout, one crossing), the CLI
excluded one crossing. With a temporary gate of two training trips it returned
a +45 s correction, with holdout MAE 45 s unadjusted and 5 s adjusted. With
the default gate of 20 it omitted the adjustment. This is a contrived smoke
test of arithmetic and time splitting, not evidence of improved ETA.


## Paired uncertainty

To estimate the holdout mean absolute-error gain, explicitly pass `--bootstrap-samples 1000`. The gain is baseline absolute error minus corrected absolute error on each of the same trips. Positive values favour the correction; negative values indicate deterioration. A deterministic percentile bootstrap resamples these paired differences and reports an approximate 95% interval, conditional on the fitted correction and independent, representative trips. The interval is omitted when fewer than 20 holdout trips are present, calibration is unavailable, or sampling is disabled. The minimum count is a guardrail, not proof of adequacy. Repeated users, correlated trips, training uncertainty and geographic shifts require a different design; this does not establish a causal or generalizable improvement. No live ETA or provider weight is changed. Inputs are capped at 16 MB and 10,000 observations, and sampling at 2,000 replicates.

## Paired provider comparison

Use `--compare-providers LEFT RIGHT` only when the data preparation process
has confirmed that both predictions refer to the same driven route, travel
mode and departure conditions. Do not compare predictions for untraveled
alternatives against the duration of a different driven route.

The comparison is limited to the requested pair and the temporal holdout.
It matches opaque trip IDs and requires identical prediction timestamps,
completion timestamps and actual durations. Unmatched and inconsistent
trip counts are reported separately. This is intentionally conservative:
nearby timestamps or similar routes do not establish equivalence. The
schema contains no route geometry and cannot independently verify adherence.

`mae_gain_s` is the mean absolute-error difference (left minus right), so a
positive result favors the right provider on the matched sample. Metrics
are null when no valid pairs exist. With `--bootstrap-samples 1000`, the
same 20-trip minimum and paired bootstrap limitations apply. Neither a
small matched sample nor a confidence interval proves route-choice quality.
The comparison is offline, reports aggregates only and never changes live
ranking. Obtain data-use clearance before supplying external-provider
observations.

The matched sample also reports `average_eta_baseline` and
`lowest_eta_baseline`. For each matched trip, the first averages the two
reported durations and the second uses the smaller duration. The same error
metrics are calculated on these per-trip predictions, not by averaging
aggregate errors. Both are null when no valid pairs exist. These baselines
refer to predictions for the same driven route, not a choice between different
routes. Neither is used in live ranking.

## Recent-window comparison

Pass `--recent-days 30` to compare a median residual estimated from a fixed
recent training window against the all-history median. The window ends at
the cutoff and includes only already completed training trips; holdout trips
never update either estimate. The window is explicit (1 to 365 days), not
automatically selected or tuned using the holdout. Each provider must meet
the same minimum training count within the window, or the recent bias and
metrics are null.

Both corrections are evaluated on identical holdout trips.
`mae_gain_vs_global_s` is global-correction MAE minus recent-correction MAE.
A positive gain favours the recent window on that sample. Optional paired
bootstrap estimates use the same sample minimum and limitations as above.
These are experimental aggregate diagnostics, not provider trust scores or
live prediction intervals. A recent window can perform worse or have too
little data; it does not change any live route ranking. Use a further unseen
test period if a window is selected after comparing multiple experiments.

## Prediction intervals

Use `--interval-calibration-days 7` for a separate, fixed split-conformal
experiment. Fit the median bias on trips completed before or at the earlier
cutoff, then calibrate on trips predicted after or at that cutoff and
completed by the final cutoff. Trips crossing either boundary cannot enter
the corresponding interval fit. The earlier fit needs the minimum training
count, and calibration requires at least 20 trips (or the configured minimum,
whichever is larger). The radius is the finite-sample corrected 90% quantile
of absolute calibration residuals: sorted rank ceil(0.9 * (n + 1)).
Report actual holdout coverage, mean interval width and center error metrics.
No holdout data fits the radius. The usual all-history correction remains
a separate baseline. Nominal 90% coverage relies on exchangeability;
temporal drift, correlated trips and sampling bias can invalidate it.
Do not present the interval as a live confidence guarantee.

## Paired provider reliability

An explicit provider comparison now also reports historical reliability evidence
on consistent paired training trips. Unmatched and conflicting records do not
contribute to the error metrics. If a recent window is selected, both providers
use the same completed-trip window. At least 20 matched training trips (or the
configured minimum if larger) are needed before the report marks the sample
sufficient for experimental weighting. Raw MAE and optional paired bootstrap
differences are diagnostics, not probabilities of trust; no ranking changes
or provider accuracy claims follow from the flag.

## Experimental paired ETA weights

Pass `--compare-providers LEFT RIGHT --weighted-eta` to fit two weights
using matched training MAE (optionally with the recent window). The
left weight is (right MAE + 30) / (left MAE + right MAE + 60), clipped
to 0.2 through 0.8; the right weight is its complement. The 30-second
regularizer and clipping are fixed provisional settings, not measured
optimal constants. No weights are fitted below the minimum paired
training count. Compare the weighted prediction with the unweighted
average on the identical matched holdout set. The optional paired
bootstrap uses the same limitations as above. This combines estimates
for a single independently verified driven route; it is not route
fusion or evidence of better route choices. The live router is unchanged.

## Shadow route ranking

Run the offline experiment with a local normalized candidate array and an
aggregate interval evaluation report:

```sh
uv run python -m scripts.rank_shadow --routes data/candidates.json --evaluation data/report.json --uncertainty-weight 0.5
```

This reports the corrected ETA, distance penalty and uncertainty penalty
(radius times a user-specified weight between zero and one) in equivalent
seconds, without printing geometry or identifiers. The interval fit and
calibration must each have at least 20 observations (or the configured
minimum), and the report cutoff must precede or equal each candidate's
receipt time by no more than 30 days. This is a provisional freshness rule,
not evidence of calibration stability. If any candidate lacks usable
evidence, all scores revert to the uncalibrated policy. No partial mixing of
calibrated and raw scores. This is an offline replay tool for operator-
verified data, not a way to infer counterfactual travel times or activate
live calibration. Keep route inputs and evaluation reports local.

## Prediction provenance

Use `--prediction-source server_issued` to fit and evaluate only rows
whose prediction was issued by the server, or select another provenance
explicitly. Reports include input source counts and the number excluded;
temporal split integrity and duplicate detection still cover the entire
input. The default retains all rows for backwards compatibility. Imported
labels are trusted only as operator-provided metadata; even a server-issued
ETA does not establish that the driver followed the planned route.
