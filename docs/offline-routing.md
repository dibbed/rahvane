# Offline graph feasibility

This test isolates the **Linux Valhalla engine**, not the Rahvane Android app.
The original server-backed app can display locally saved road linework but requires its backend. A separate experimental build now includes a fixed Gorgan pack; see below. Locally bundled routing tiles are separate
from the Android map cache.

## Reproduce the offline engine check

Prepare a local Valhalla binary and country-aware routing tiles using the
regular graph workflow. The config must bind Valhalla to 127.0.0.1:18003.
Run from the graph workspace (relative tile paths are resolved there). This
requires Linux or WSL2 with user/network namespaces, iproute2, Python 3 and curl:

```bash
unshare -Urn bash /path/to/rahvane/scripts/check_offline_graph.sh \
  data/valhalla-linux/valhalla/bin/valhalla_service \
  data/gorgan/valhalla-country.json \
  /path/to/rahvane/tests/scenarios/gorgan.json IR right
```

The script refuses to run on a network namespace that contains an interface
other than loopback. It starts a fresh engine and queries three public test
scenarios via loopback, checking route geometry, country and driving side.

On 2026-12-06, Valhalla 3.8.3 on WSL Ubuntu 22.04 returned six geometries and
70 maneuver steps for the three Gorgan scenarios (urban: 29, short: 22,
reverse: 19). The local tiles directory contained 2,915,432 bytes, excluding
the source extract, admin database, binaries and any mobile packaging. This
checks declared route metadata, not maneuver correctness or route legality.

## Android decision gate

Keep the existing server-backed path. A separate prototype can evaluate
[Rallista's upstream-linked Valhalla mobile adapter](https://github.com/Rallista/valhalla-mobile)
against the same public fixture, without integrating it into a release.
BRouter is a separate alternative and would require different routing graphs
and profile validation. Before enabling offline routing in Rahvane, verify an
Android emulator route with networking disabled, reject points outside the
packaged region, measure app/graph size and cold start, and review native
dependencies, route equivalence and OpenStreetMap attribution and [ODbL
requirements](https://www.openstreetmap.org/copyright). The original feasibility probe bundles graph data only in the test APK. No personal device is required for the prototype.

## Android CI fixtures

Dispatch Android live integration with the offline probe enabled. Select
Monaco for the small smoke test or Gorgan to fetch the pinned Geofabrik Iran
extract and crop it on the runner before building the test graph. Both regions run in Cloud integration. The workflow
checks the source SHA-256, includes no location history, and does not upload
the extract, tile data, or test APK. The server-backed app does not bundle tiles; the separately identified Gorgan preview is built by its own job.

Both fixtures use public test coordinates, with two pairs inside the
graph and one outside. The offline test also reopens the engine with an
empty tiles directory. The negative cases must produce Valhalla code 171
(no nearby routable edges), not just any exception. After the outside
request is rejected, the original inside route must still be unchanged.
This is a feasibility check, not an administrative
metadata, routing legality, or app-release validation. Map data copyright
[OpenStreetMap contributors](https://www.openstreetmap.org/copyright);
source extracts are from [Geofabrik](https://download.geofabrik.de/).

The offline CI probe compares each public in-coverage request against the
Linux Valhalla build using local-only settings. Before comparing routes, both
runtimes independently hash the sorted graph paths and tile contents, and
Android rejects a mismatch. The digest covers fixture identity, not licensing
or suitability for release.
Logs report whether encoded geometry hashes match and the signed changes in
kilometers and seconds (Android minus Linux). This reports disagreements
rather than masking them or using two fixtures to set a release threshold.
## Gorgan installable offline preview

The opt-in build uses application ID `io.rahvane.app.offline` and starts in
local mode with the fixed December 5, 2026 Gorgan fixture. The engine is
native Valhalla mobile 0.6.1, previously qualified on an emulator. This is
a bounded driving-route preview, not live navigation. Only one route is
returned, without traffic, alternative ranking, voice instructions or
route-adherence verification. The UI distinguishes local calculation from
server mode, and local search uses the bundled named-place/address index.
No token or external service is needed in local mode.

`scripts/cloud_prepare.sh` builds the same map, country-qualified graph and
place index used in cloud integration. `scripts/pack_offline_app.py` creates
a bounded asset manifest and hashes every map/graph file. The APK embeds
the pack; each native route call verifies tiles before copying them into
private temporary storage, removes network tile options and cleans up.
Coordinates outside the interior region or routes snapping endpoints
more than 100 m away are rejected. The graph can still be incomplete
near boundaries; the snapshot is not a current road or traffic database.

The offline-app CI job disables network on its single hosted emulator,
runs the application UI and local search without a server, checks
out-of-area rejection, and inspects the APK for native ARM64 and x86_64
libraries. The debug APK is uploaded only after the job passes; a normal
build still uses the server-only adapter and does not include native tiles.
Physical-device tests, release signing and full native dependency license
and security review remain required before a public production release.
The packaged map data are attributed to OpenStreetMap contributors under
ODbL 1.0; the reproducible source snapshots and provenance are under
[tests/fixtures/osm](../tests/fixtures/osm/README.md).
