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
client configuration would allow them. No automatic retries are enabled
in this alpha: retrying a failed route inside a short deadline can amplify
load or consume a commercial quota. Per-provider backoff, circuit
breakers, rate quotas and historical health tracking should be introduced
with a measured need and an approved live provider contract.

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
