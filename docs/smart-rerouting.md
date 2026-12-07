# Smart rerouting (foreground experimental mode)

The existing sustained departure detector requests a local recalculation
only after explicit opt-in and fresh evidence. A session can reserve up
to six attempts, at least 30 seconds apart. Failed recalculations use
30, 60 and 120 second backoff (capped). A successful replacement clears
the consecutive failure count without resetting the session budget.
Pause and resume retain that budget. These are provisional guardrails,
not field-tuned thresholds.

The existing route and destination are preserved during a calculation.
GPS stays registered while the local engine works on an IO thread. A
replacement requires the same session ticket, foreground operation,
fresh off-route evidence, a location within 100 metres of the request
origin, an eligible local route, endpoints within 100 metres of the
request and the current position near the new shape. An invalid result,
return to the previous route, signal loss or session retirement cannot
replace the route. An accepted replacement swaps the estimator and
monitor without restarting the session. The old route remains visible
on failure; off-route progress is withheld.

Coverage and engine availability remain enforced by the offline planner.
No network fallback or live traffic is involved. No background tracking,
automatic voice instruction, persistent trip history or field-verified
road matching is claimed. Native computation is not forcibly interrupted;
a retired result is ignored when the worker returns.

Unit tests exercise repeated departures, backoff, budget, failed results,
and pause/return-to-route retirement. A native emulator replay provides
additional local-engine acceptance coverage. Physical drives are still
needed to tune detection and verify the actual route traveled.
