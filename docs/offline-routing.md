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
a bounded driving-route preview, not live navigation. Only one route is returned, without traffic, alternative ranking or
route-adherence verification. The local native maneuver preview is for
review before departure; automatic spoken turns are not enabled. The UI distinguishes local calculation from
server mode, and local search uses the validated source/places snapshot
(the same schema as the backend index endpoint).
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

### Installed region catalog and mobile controls

The embedded region catalog supports up to 16 distinct package identifiers
and directories. Each entry declares date, bounding box, interior buffer
and asset bytes. The original catalog packaged only Gorgan. The current development build adds Aliabad Katul and a signed remote catalog. The local-copy manager
is described below. The packer and UI agree on
the catalog and each selected region must match its asset manifest.

The optional hybrid mode tries the explicitly configured online server first.
Only connection, DNS, socket timeout or no-route-to-host errors can trigger
fallback. TLS, certificate, cancellation and API errors are excluded, including
when identified in the cause chain of a transport error. A socket timeout
without a more specific cause is not proof of why the connection failed.

Fallback requires explicit opt-in, a zero distance penalty and both endpoints
inside one available region. It checks installed/bundled regions only after
an eligible online failure, preferring the selected region when it covers
both endpoints, otherwise using the newest covering version. Separate maps
are not treated as a connected graph. The native planner cannot honour the
server's distance preference, so a nonzero penalty prevents fallback.
Local mode never silently sends a route to the network. Successful fallback
selects the local map and single native route; the user must explicitly switch
back to online mode. There is no live provider fusion, automatic network
switchback, cross-region routing, or active-session source migration.

The disconnected emulator suite includes a loopback connection failure
followed by native routing in the second bundled region. This is a planning
test, not a physical network-handover or driving test.

The opt-in debug package exposes foreground GPS progress. Estimates are
proportional to initial distance and ETA, not a live ETA predictor. Ambiguous
route crossings and unreliable samples suppress estimates. Qualified server
steps can be shown as estimated upcoming maneuvers; native mobile directions
are only for pre-departure review because per-route country/driving-side
metadata is not available in the native response. Native maneuver indices,
lengths and sequence are checked against the decoded shape. Unknown types
are not spoken. See Valhalla's route API reference for numeric types:
https://valhalla.github.io/valhalla/api/route/api-reference/.

Local speech requires an installed Persian offline Android voice. Each
known step can be played explicitly before travel; no automatic voice turns
or download/network fallback are implemented. The emulator does not prove
that a Persian voice is installed or audible on a physical phone.

The foreground GPS mode can use a longer minimum interval and displacement
(5 s / 5 m instead of 2 s / 0 m). This is an experimental request policy,
not measured battery savings. It stops on pause, route change or settings.
Automatic recalculation is separately opt-in, local-only, requires sustained
valid off-route evidence and permits one attempt per explicitly started
preview. It retires that preview before recalculation and requires the user
to start a new one. It is not continuous turn-by-turn navigation.

Favorites are manually saved, bounded to 50 entries, written atomically in
private app storage, and individually or collectively deletable. No GPS
history or token is saved. The night palette applies to the map and Compose
UI and persists as a local preference. The normal server-only build remains
separate. Physical-device GPS, battery, speech and road-safety evaluation
remain outstanding.

### Trusted local map copies

The settings panel can import a ZIP using the Android document picker.
Only an exact version already authorized by the APK catalog and manifest
is accepted. The archive is not its own trust anchor. Every entry must
match a known path, size and SHA-256 digest; extra, duplicate, missing and
traversal entries fail. The total ZIP is bounded to 64 MB and installation
requires that amount plus the declared unpacked size and 4 MB reserve.
Files are verified in a private staging directory before an atomic rename.
An existing version is immutable; reimport verifies rather than overwrites
it. A failed import leaves the existing copy intact. Removal atomically
retires the local copy, leaving the built-in APK data available. The
local files are verified again before use by the native engine.

The pack builder exports a matching ZIP alongside the tested APK with
`--archive PATH`. Use the archive and APK from the same CI run. A different
build may have different graph bytes. The offline engine selects the
preferred installed region if both endpoints are covered, otherwise the
newest known covering region. The bundled build now also prepares the separately bounded Aliabad Katul snapshot. Both bundled regions passed the network-disabled Android integration suite at commit a06ab71 (run 47858306663).
The settings panel also accepts an explicit direct HTTPS link for the
same authorized archive. Transfers are bounded to 64 MB and five minutes
(with ten-second connect/read timeouts), accept no credentials, query
tokens or compression, and follow at most one redirect from a Rahvane GitHub release URL to its HTTPS release asset host, and pause on request or activity pause.
A partial file resumes only with the same URL, a strong ETag and exact
206 Content-Range; a full 200 response restarts from zero. The partial
file is private cache data and can be cleared; the user must enter the
same link again after restart. Installation still requires every trusted
manifest digest. The initial public map archive is available at
https://github.com/dibbed/rahvane/releases/tag/maps-gorgan-261205-acc669e.
The direct archive is matched to the specific APK manifest; a build with
different tile bytes may not accept it under the bundled version ID.

### Signed catalog updates

The development app trusts the embedded ECDSA P-256 public key. An
operator-signed catalog can authorize additional map version identifiers
and file manifests without an APK rebuild. The signed payload is verified
before parsing its map entries. Only this project's GitHub release URLs
are accepted for signed catalog entries. Sequence numbers cannot decrease;
equal sequences must contain identical payload bytes. Existing version
identities and file hashes cannot change, and an installed map cannot
disappear from the new catalog until its local copy is removed. New map
versions use distinct archive-derived IDs. Uninstalled versions are listed
but excluded from automatic routing. The bundled maps remain usable if
catalog validation fails.

The first development catalog:
https://github.com/dibbed/rahvane/releases/tag/maps-catalog-v1.
In settings, refresh the provided release URL or import a signed catalog
JSON, then select and download the desired map. Use the same signed URL
for a partial transfer. An installed remote map is read only after checking
each file against its signed manifest; deletion does not change built-in
maps. Versioned releases remain immutable. The development app defaults to the
stable `maps-catalog-current` release URL; the operator updates that asset
only after signing and publishing the next immutable sequence. Refresh is
user-initiated, not background polling or automatic migration. Sequence 2
preserves the original Gorgan version and adds Aliabad Katul:
https://github.com/dibbed/rahvane/releases/tag/maps-catalog-v2.
The current endpoint:
https://github.com/dibbed/rahvane/releases/download/maps-catalog-current/catalog.json.

`scripts/sign_map_catalog.py` verifies every archive file against the
qualified APK before constructing a new version and signing the catalog.
Run from the repository root with an operator-controlled P-256 private key
outside the checkout and OpenSSL. The public development key is in
`android/app/src/debug/assets/map-catalog-public.der`. The current private
development key was generated locally and is not distributed or used by CI.
Release offline builds require an operator-supplied independent P-256
public key and separate catalog channel. They must not inherit the debug
trust root. See [production catalog key custody](map-release-operations.md).
Production signing and physical-device approval remain release gates.

The offline app CI downloads the exact pinned public catalog and map bytes
into the test APK only, disables network, verifies the real signature,
installs the external version, computes a route and removes the version.
The transport's TLS and range behavior is covered by JVM tests. The
additional online instrumentation test fetches immutable catalog v2,
pauses and resumes the public Aliabad archive, installs it and routes,
and rejects the older signed catalog. The online test runs before the
disconnected suite.
 No remote pack is accepted merely because its own manifest hashes match.
