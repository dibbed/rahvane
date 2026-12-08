# Cloud integration

No VPS or publicly accessible service is required. GitHub-hosted standard
Ubuntu runners build the graph, run the API and browser against loopback,
and discard the runner after the job. See GitHub Actions billing and usage:
https://docs.github.com/en/actions/concepts/billing-and-usage.
Storage limits and applicable artifact/cache billing still apply. No paid
runner, persistent deployment, account signup or external provider key is
configured.

The Cloud integration workflow runs on the initial feature branch push,
relevant PRs targeting main/development, or manual dispatch once it is on
the default branch. The gorgan job performs:

1. Verify the SHA-256 of the small, attributed and versioned Gorgan and
   national-boundary fixtures. Build a fresh Gorgan graph using the pinned pyvalhalla
   wheel. Verify country IR and right-hand driving before further checks.
2. Build the public road linework, named place index and recorded-address
   index from the same extract. Run the entire Python suite with the
   Gorgan acceptance tests enabled.
3. Check two directed-edge alternatives with canonical endpoint lengths.
   Run synthetic GPS matching on public fixture route geometry.
4. Benchmark 60 requests per concurrency setting (1, 4, 8) against the
   in-process API and real Valhalla HTTP service. Separately test 30
   requests per setting over actual loopback HTTP through Uvicorn, with
   authorization, body validation, ranking, opt-in receipt replay and
   deletion checks. These are bounded engineering workloads, not
   production capacity or external load tests.
5. Build the real web map and run the complete browser suite, including
   the two opt-in Gorgan browser tests, against that same API.
6. Publish only test XML and bounded aggregate reports; no tokens,
   raw GPS observations, SQLite files, OSM inputs or derived tiles are
   uploaded as reports.

Reusable jobs execute the existing Monaco emulator live integration
(with synthetic GPS foreground checks), and separate network-disabled
native routing tests for Monaco and Gorgan. They exercise the test-only offline engine, not a
released offline navigation feature. Android is not field-validated.
The regular unit/build and image security workflows remain independent
deployment gates; cloud integration does not waive them.

The first hosted run rejected a changed live national-boundary response.
To make test runs independent of daily archive expiry and avoid repeated
bulk downloads, the repository contains only three small, metadata-stripped
public OSM fixture files (about 1.7 MB total), in a separately attributed
[fixture directory](../tests/fixtures/osm/README.md). The full Iran extract,
raw country XML, generated graph, place index, road linework and any timing
database remain outside Git. Every run verifies the exact fixture hashes.
A changed fixture must be reviewed and qualified; never silently use
latest map data. The date is a pinned engineering input, not a claim about
current road or traffic conditions.

The reports contain fixed synthetic public origin/destination scenarios;
the ETA unit tests use synthetic observations, not real travel. No
commercial provider, live traffic feed, or comparative accuracy claim is
included. Tests run only on disposable loopback services. Do not expose
these services through tunnels or deploy the development image publicly.

## Run and inspect

The initial workflow is triggered by its feature branch push. In GitHub
Actions, open Cloud integration and inspect the Gorgan job summary,
gorgan-cloud-report artifact and Android reports. Once the workflow is
merged into the default branch, Run workflow is available in Actions.
Artifacts expire after seven days. The source fixtures remain versioned in Git. A failed stage is a failed check,
not evidence of later stages passing. Missing reports mean those stages
did not complete.

The pinned Gorgan synthetic replay uses target-samples 20; Monaco uses 24.
These are fixed fixture-specific strides, not adaptive map matching parameters.
A Gorgan stride of 24 exceeded the 15-second allowed sample interval on the
qualified route. The API validation rules remain unchanged.

Linux process reports record kernel high-water RSS and cumulative CPU
time for the engine and Uvicorn processes. CPU deltas cover the HTTP and
browser stage, while peak RSS covers the process lifetime. Measurements
exclude the browser, build tools and in-process benchmark clients. They
are not whole-machine memory measurements or production capacity.
