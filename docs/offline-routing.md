# Offline graph feasibility

This test isolates the **Linux Valhalla engine**, not the Rahvane Android app.
The app can display locally saved road linework; it cannot yet calculate a
route without reaching its backend. Locally bundled routing tiles are separate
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
requirements](https://www.openstreetmap.org/copyright). No graph is bundled
or redistributed here. No personal device is required for the prototype.

## Android CI fixtures

Dispatch Android live integration with the offline probe enabled. Select
Monaco for the small smoke test or Gorgan to fetch the pinned Geofabrik Iran
extract and crop it on the runner before building the test graph. The
Gorgan case is manual only; ordinary CI still uses Monaco. The workflow
checks the source SHA-256, includes no location history, and does not upload
the extract, tile data, or test APK. The ordinary app does not bundle tiles.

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