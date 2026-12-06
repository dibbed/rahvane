# ETA evaluation protocol

This is a plan for a future, explicitly approved pilot, not a result about
traffic or a proposal to enable trip collection now. The eligible estimand is
error on completed, opted-in trips that the traveller reports following.
It does not represent every route, user or city.

## Measurement and consent

- Keep collection disabled unless a separate pilot is approved. The current
  backend only enables the local store if `RAHVANE_TRIP_DB` is set.
- Describe the fields before opt-in: a random trip handle, provider, estimate,
  and start/completion timing. No location trail, coordinates or user identity
  are stored in the trip table. Timing records are still sensitive; do not
  present them as anonymous or put exports in Git or CI artifacts.
- The current clock starts when the start request reaches the server and stops
  when completion reaches it. Delayed taps, stops and route deviations can
  distort the measurement. Route adherence is self-reported, not verified by
  GPS. An operator must not interpret this as pure driving time.
- Make the stop/delete controls easy to find. Keep SQLite and exports in a
  restricted local directory. Purging runs on startup/use, not automatically
  at midnight; arrange the local purge job separately if real data are
  enabled. The database uses a 30-day cutoff from the start timestamp; export
  copies need their own deletion policy and are not purged by the code.

## Baselines and decision rules

1. Decide the cutoff, data eligibility, retention and minimum meaningful
   improvement before examining the holdout. Keep complete trips together;
   discard trips crossing the temporal cutoff. Report excluded crossings and
   the number of unique holdout trips separately from observations.
2. Keep the unadjusted Valhalla estimate as the baseline. Estimate the optional
   additive correction using only the training median of observed minus
   predicted seconds. The command-line default of 20 training trips is only
   an implementation gate, not evidence that 20 trips suffice.
3. Compare unadjusted and corrected errors on the identical held-out trips.
   Report MAE, signed bias and p90 absolute error, with uncertainty estimated
   over paired trips if the sample supports it. If repeat-trip clustering is
   known, account for it; the current local schema cannot establish
   held-out-user or held-out-route generalisation. Do not collect identifiers
   just to meet this goal; obtain a separate design approval if needed.
4. Do not turn on the correction based on synthetic evidence or a single small
   split. Do not compare ETA errors from alternate routes nobody drove or from
   different unpaired populations, and do not claim superiority to another
   provider without comparable observations and matching permissions.

## Synthetic smoke run

On five fabricated rows (two training, two holdout, one crossing), the CLI
excluded one crossing. With the temporary test gate of two training trips it
returned a +45 s correction, with holdout MAE 45 s unadjusted and 5 s adjusted.
With the default gate of 20 it omitted the adjustment. This is a contrived
smoke test of arithmetic and time splitting, not evidence of improved ETA.

Run on a locally approved observations file only:

```bash
uv run python -m scripts.evaluate_eta --input /local/observations.json \
  --cutoff 2026-01-02T00:00:00Z
```
