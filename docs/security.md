# Local API security boundaries

The development API binds to loopback. Protected endpoints require a backend bearer token; recording trips additionally requires explicit consent and a separate per-trip token to complete or delete. No external provider key is sent to clients.

The /v1/ API accepts at most 16 KiB of request body, including streamed bodies. Body reads are limited to ten seconds. A per-process token bucket admits 120 requests/minute with an initial burst of 120; excess requests return 429 and Retry-After. The bucket is intentionally global, including invalid requests, and is not sufficient for a public multi-tenant deployment. Health checks are outside the bucket. Validation errors no longer echo submitted input and /v1/ responses receive Cache-Control: no-store. There is no cross-origin permission configured. Operator URLs and file paths are not supplied by clients.

Keep access logs off for sensitive endpoints (uvicorn --no-access-log). Use restricted local data directories, encrypted transport and a real authentication lifecycle before connecting phones across networks. A public deployment still needs gateway connection/concurrency limits, distributed per-account rate limits, request and response monitoring without location data, database permissions and retention enforcement, a dependency and image audit, and a threat review. This is not a security certification.

The regression suite covers streamed oversized bodies, 429/Retry-After, validation redaction, bearer checks, timeout and provider failures. Native client permissions, real GPS data, multi-user isolation, backups and production TLS are not validated by these tests.


## Automated audits

The security workflow audits the locked Python runtime requirements and npm dependencies, scans the checked-out Git history with redacted Gitleaks output, and scans the built API image with Grype. Audit findings are not automatically accepted or suppressed. The Java/Android dependency graph, unmerged branch histories, runtime infrastructure, and a full threat assessment are outside these checks. A successful scan is not a security certification.

The one historical Gitleaks exception identifies a constant used by the original loopback-only Docker smoke fixture, introduced in `9be7027`. The current smoke test generates a disposable token. No rules or paths are broadly excluded.

The Alpine runtime removes build-time uv and applies available OS updates. On 2026-12-07 Grype still reported four high-severity sqlite-libs findings (CVE-2026-119586, CVE-2026-119373, CVE-2026-119379, CVE-2026-119374), without a fixed package version. The image scan fails and must remain a deployment gate. Local development checks are not production clearance.

## Alpine 3.25 runtime update

The stable Alpine 3.25 package index on 2026-12-07 listed Python 3.14.10
and SQLite 3.54.1. The image now uses the distribution Python, with the
pinned uv executable confined to the build stage. The container smoke
checks the actual linked SQLite version and confirms the CLI is absent.
Python tests run on both 3.12 and 3.14 in CI; the runtime dependency audit
uses 3.14.

SQLite lists 3.54.0 as the fixed release for CVE-2026-119373,
CVE-2026-119374 and CVE-2026-119379. CVE-2026-119586 concerns the
command-line shell rather than the core library. Grype has an open
[report](https://github.com/anchore/grype/issues/3884) about matching
that CLI finding to Alpine sqlite-libs. See [SQLite advisories](https://www.sqlite.org/cves.html)
and the [Alpine 3.25 release](https://www.alpinelinux.org/posts/alpine-3.25.0-released/).
The scan remains a gate: do not infer a clean image from the package
version or suppress findings before checking the actual image inventory.
