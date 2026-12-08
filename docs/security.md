# Local API security boundaries

The development API binds to loopback. Protected endpoints require a backend bearer token; recording trips additionally requires explicit consent and a separate per-trip token to complete or delete. No external provider key is sent to clients.

The /v1/ API accepts at most 16 KiB of request body, including streamed bodies. Body reads are limited to ten seconds. A per-process token bucket admits 120 requests/minute with an initial burst of 120; excess requests return 429 and Retry-After. The bucket is intentionally global, including invalid requests, and is not sufficient for a public multi-tenant deployment. Health checks are outside the bucket. Validation errors no longer echo submitted input and /v1/ responses receive Cache-Control: no-store. There is no cross-origin permission configured. Operator URLs and file paths are not supplied by clients.

Keep access logs off for sensitive endpoints (uvicorn --no-access-log). Use restricted local data directories, encrypted transport and a real authentication lifecycle before connecting phones across networks. A public deployment still needs gateway connection/concurrency limits, distributed per-account rate limits, request and response monitoring without location data, database permissions and retention enforcement, a dependency and image audit, and a threat review. This is not a security certification.

The regression suite covers streamed oversized bodies, 429/Retry-After, validation redaction, bearer checks, timeout and provider failures. Native client permissions, real GPS data, multi-user isolation, backups and production TLS are not validated by these tests.


## Automated audits

The security workflow audits the locked Python runtime requirements and npm dependencies, scans the checked-out Git history with redacted Gitleaks output, and scans the built API image with Grype. Audit findings are not automatically accepted or suppressed. The Java/Android dependency graph, unmerged branch histories, runtime infrastructure, and a full threat assessment are outside these checks. A successful scan is not a security certification.

The original historical Gitleaks exception identifies a constant used by the original loopback-only Docker smoke fixture, introduced in `9be7027`. The current smoke test generates a disposable token. No rules or paths are broadly excluded.

The previous Alpine runtime reported four high-severity sqlite-libs findings on 2026-12-07 (CVE-2026-119586, CVE-2026-119373, CVE-2026-119379, CVE-2026-119374). The Ubuntu 24.04 LTS runtime uses distribution Python 3.12 and requires libsqlite3-0 at least 3.45.1-1ubuntu2.12, the vendor backport for the three library findings. See the [Ubuntu advisory](https://ubuntu.com/security/notices/USN-9511-1). The SQLite command-line shell and build-time uv are excluded from the runtime. The image scan remains a deployment gate without vulnerability exceptions. A successful scan is not production clearance.

## Local resource and database limits

The protected API admits at most 32 concurrent requests per process,
including request-body reads and upstream work. It rejects excess requests
with 503 and Retry-After rather than building an unbounded queue. Admission
is released on normal completion, exceptions and cancellation. The global
rate limit still applies. These are local safeguards, not per-account
isolation or a distributed gateway.

Every trip-store connection enables SQLite defensive mode, disables trusted
schema and retains secure deletion. Only operator-owned database paths and
parameterized, application-defined SQL are supported. These settings reduce
exposure to unsafe database features but are not patches for the reported
SQLite CVEs; the image audit remains a hard gate. SQLite upstream lists
three of the current high-severity library findings as fixed in 3.54.0 and
describes CVE-2026-119586 as a command-line recovery issue
(https://www.sqlite.org/cves.html). The original Alpine experiment and the
Alpine 3.25 trial have not produced a clean scan.

The cloud workflow's original cache key included the public Geofabrik
file SHA-256 prefix, which triggered generic-api-key in commit a1cd91b.
The obsolete download cache was removed after adopting small attributed test fixtures. The exact historical fingerprint
is ignored because it is a verified public checksum prefix, not a credential.
No rule or path is disabled.

The container smoke test also uses a read-only root filesystem, a bounded
noexec temporary filesystem, dropped Linux capabilities, no-new-privileges,
and limits of one CPU, 256 MiB and 64 processes. It verifies the effective
process restrictions and a read-only application directory. These are
local test limits, not recommended production sizing or fixes for package
CVEs. An operator enabling timing storage must mount a private writable
data directory explicitly.
