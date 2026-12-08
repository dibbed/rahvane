# Routing core boundaries

The initial routing core implements a FastAPI endpoint, shared route
models, a small asynchronous provider contract and an operator-managed
Valhalla instance. Requests and response coordinates use named lat/lon
fields and GeoJSON longitude/latitude pairs respectively; distances are
metres and durations seconds. The Neshan contract adapter and Balad
search adapter remain unregistered, as specified by the
[phase-zero decision](phase-zero.md). No new provider is enabled here.

The router snapshots its configured provider sequence, rejects duplicate
names and invalid deadlines or concurrency values, and starts provider
calls concurrently under the shared semaphore. The deadline includes
time spent waiting for that semaphore. A timeout or rejected batch
cannot make another valid provider result disappear. Caller cancellation
propagates. The reused HTTP client has bounded connections and explicit
timeouts; the Valhalla adapter refuses redirects even if a different
client configuration would allow them.

## Provider health and retry policy

The independent Valhalla adapter permits one additional attempt only
after an HTTPX ConnectTimeout, after a 100 ms backoff. Read timeouts,
connection errors (including certificate failures), HTTP errors, malformed
responses and no-route results are not retried. The router's existing
overall deadline covers the original call, backoff and retry; no new
deadline is granted. Commercial adapters do not inherit this retry.

The per-process router opens a provider circuit for 30 seconds after
three consecutive completed transport failures, or immediately after a
rate-limit response. Valid Retry-After headers on Valhalla 429 or 5xx
responses extend the cooldown. The minimum cooldown is 30 seconds.
Queued requests that time out before entering a provider and caller
cancellation do not count as upstream failures. During the cooldown,
the public status is unavailable and no upstream call is made.
After expiry, one caller may probe the provider; a valid route or
explicit no-route result closes the circuit. Failed probes reopen it.
Other providers remain eligible. Already-in-flight completions cannot
close a newer circuit or shorten a newer service-requested cooldown.

The state is in memory, scoped to a router and its event loop. It is
not a distributed rate limiter, provider quota tracker or persistent
health history. A restart resets the cooldown; already-in-flight calls
are not cancelled by opening a circuit. Provider-specific commercial
rate limits, retries and quotas must be designed against an approved
contract before activation.

### Observing provider health

Authenticated GET /v1/providers/health returns the configured routing
providers and their in-memory circuit state. It does not call an upstream
service, perform a readiness probe or consume the half-open trial.
Responses are non-cacheable. An empty list means no provider is registered.
A closed circuit with a null last_status is unobserved, not proof of health.

The completed and cancelled counters count admitted provider operations
(not HTTP attempts), inflight counts active operations, and blocked counts
admissions refused by the circuit. Requests that expire in the shared
semaphore queue before admission are not included. The last_status is
the most recent completed operation's outcome, even if it belongs to
an earlier circuit generation. Circuit state is authoritative for
admission, not last_status. All counters reset with the process; the
response contains no keys, endpoints, coordinates or raw upstream data.
Use /ready separately for the existing engine status probe.
## Route rejection diagnostics

The public response still reports invalid_response for a geometrically
invalid provider batch. Internal ProviderError instances now carry an
optional stable reason. The exploratory public-fixture report preserves
that reason and counts it separately without exposing user coordinates,
upstream bodies or exception messages in operational logs.

| Reason | Existing acceptance rule |
| --- | --- |
| origin_snap | First geometry point within 250 m of requested origin |
| destination_snap | Last geometry point within 250 m of requested destination |
| implausible_speed | Reported average speed no greater than 55 m/s |
| degenerate_geometry | At least two distinct positions |
| distance_below_shape | Reported distance not shorter than sampled geometry beyond the existing tolerance |

The first failed rule is reported, not every possible defect. Schema
validation happens before these geometric checks. The thresholds have
not changed; this makes earlier exploratory rejections inspectable
without weakening them. Run the independent engine benchmark on the
pinned Gorgan fixture and compare its rejection_reasons output with the
previous [engine report](engine-benchmark.md). Unlabelled points do not
prove that any individual failure is a routing defect.

The [diagnostic run 48005603459](https://github.com/dibbed/rahvane/actions/runs/48005603459)
reproduced the 300-case sample for each engine. All 37 rejections came
from the unchanged endpoint snap limit: Valhalla 5 origin / 3 destination,
OSRM 12 / 8, and GraphHopper 6 / 3. No first-failure speed, degenerate
geometry or distance-below-shape reason was reported. This distinguishes
the rejection mechanism from its underlying cause; road eligibility,
access restrictions and extract coverage still require investigation.
The acceptance threshold was not relaxed.

The current comparison is driving-only, static-cost for the independent
engine. Receipt time is not traffic observation time. Restrictions and
traffic freshness remain unknown; no cross-provider comparability or
road legality is inferred. Per-source travel modes, departure times,
traffic and restriction metadata, and alternative-route identity should
be expanded when an authorized provider and a validated comparison
policy require them. The public route contract remains unchanged.

## Verification

Run the locked Python suite and the independent engine comparison;
the focused tests cover each geometric rejection, redirects, provider
configuration, concurrent entry, deadline while queued, and reporting.
Cloud and Android integration checks remain required before merging.

Real road legality, expanded labelled cases and field accuracy remain
later validation gates. This work does not enable commercial endpoints
or assert superiority over Balad or Neshan.
