# Android route planner

Rahvane retains the FastAPI and Valhalla backend. The native Kotlin/Compose client uses MapLibre Android to draw route geometry, search the local OSM name index, select endpoints and request ranked alternatives. The map can load local road linework from the authenticated GET /v1/map/roads endpoint. Set RAHVANE_ROADS_PATH=data/gorgan/roads.geojson on the backend, then use the map download button. Without this file the map shows route geometry only. This is not a full cartographic basemap. Its one-shot location action requires foreground permission and rejects fixes with accuracy worse than 100 m. It does not record trips or request background location.

Build with JDK 17 and Android SDK platform 36:

```sh
cd android
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

On Windows use gradlew.bat. CI builds a debug APK; a successful build does not prove installation, device rendering or GPS behavior. The debug APK may connect over HTTP only to emulator host 10.0.2.2 or loopback. Use the corrected graph described in [local engine validation](local-engine.md), not the original graph. Start the existing backend on port 8000 and use the operator's access token. A physical phone can use adb reverse tcp:8000 tcp:8000 with the debug client and a controlled USB connection. Release networking requires HTTPS; never expose the development API publicly. The token is entered at runtime and held in memory, not compiled into the app or saved in preferences. No external provider secrets belong in the client.

The app requires a running backend to compute routes and download local map data. Saved maps and place indexes can be reopened offline. The map can be saved explicitly for offline viewing in app-private storage. Offline routing, background navigation, turn-by-turn instructions, speech, rerouting and device-level validation are still pending. The initial debug build is for engineering evaluation, not a production release.


## Maneuver preview

For the qualified Iran graph in [local engine validation](local-engine.md), the operator can set `RAHVANE_GUIDANCE_COUNTRY=IR`. Android requests `include_guidance: true` when planning. The backend only returns a preview for a single-leg Valhalla route reporting Iran and right-hand driving, with a bounded, well-formed depart-to-arrive sequence and endpoints close to the route geometry. If the preview cannot be parsed, the ordinary route remains available. The feature is disabled by default; no third-party provider instructions are inferred.

The planner can show up to the first 50 steps before departure. Known maneuvers have Persian labels, unknown types/modifiers are explicitly unavailable. Distances are engine step distances, not live distances to a turn. This does not certify individual maneuvers or road legality. The preview has no GPS synchronization, voice prompts, or automatic rerouting and must not be used as live driving guidance. Field validation is still required.


## Offline map

After downloading the local roads, use the save button to keep a copy in the app's private directory. The saved map can be opened or deleted without an access token or network connection. The app verifies the bounded GeoJSON linework before rendering or writing, and replaces the previous file atomically. The cache holds one OSM road extract only, not tokens, GPS samples, destinations or route history. Android backup is disabled. A saved map may be out of date; refresh it explicitly when online. OSM attribution remains visible.

The saved road map is not an offline routing graph. Saved place search uses a separate name index. The backend remains necessary for new routing requests, including rerouting. Full device-local routing is not part of this cache.

## Synthetic reroute replay

The route monitor and test-only emulator replay check the distance-based rules
with a deterministic clock and synthetic samples near public Monaco fixture
points. The harness must make no request before opt-in, for an ambiguous
parallel position, for an early departure, for a stale fix, or during the
retry cooldown. After sustained departure it checks one request against the
same loopback Valhalla fixture as the planner.

The replay harness and reroute gate stay in Gradle test source sets. They do not request
Android location permissions or activate foreground monitoring, rerouting, voice prompts,
tracking, or telemetry in the app. It is not a GPS-provider,
road-level map-matching, on-road safety, or battery test.

## Debug-only foreground GPS preview

The ordinary APK and all release variants leave this preview disabled. A
developer can opt in using `-PrahvaneGpsPreview=true` when building the debug
variant. After planning a route, an explicit button starts local sampling
with precise foreground permission. Granting permission does not start
sampling by itself. Stop, route changes and leaving the foreground cancel
the registration. While a fix is fresh, the preview can report geometric
proximity, uncertainty, or possible sustained deviation from the selected
line. It never certifies a street or a lane. The indication expires ten
seconds after the sampled fix, even if the provider stops delivering updates.
No sample is recorded or sent and the app does not reroute, speak, or
provide driving guidance. The reroute gate remains test-only.

The manually dispatched Android workflow accepts a separate GPS preview
input. It grants permission and checks start, pause and no automatic restart
on the hosted emulator. The ordinary CI build still checks that the control
is absent by default. This is a lifecycle test, not a physical GPS test.

### Saved place search

Download the local name index explicitly, then select the saved-index search option. The cache can be deleted without an API token. Search works with an unreachable backend and no token, but new route requests still require the routing backend. Saved names and coordinates are map data, not a history of user searches or trips. See [local place search](places.md) for size and coverage limits.

## Debug-only Persian voice sample

Build the debug app with `-PrahvaneVoicePreview=true` to enable one
explicit pre-departure speech sample from the maneuver preview. The
ordinary debug build and release build leave it disabled. Only known
Persian maneuver labels are sent to the installed Android TTS engine;
road names, coordinates and tokens are not passed. A voice must advertise
Persian, local synthesis and installed data. There is no network-voice
fallback or automatic voice download. The engine is stopped when the
preview closes, the route changes, GPS preview starts or the activity
leaves the foreground. This is not live voice navigation and remains
subject to actual device, locale, audio and driving-safety validation.
See the [Android TTS engine contract](https://developer.android.com/reference/android/speech/tts/TextToSpeech.Engine).

## Planner interaction

The map-first Persian planner keeps connection settings and saved map/place
management separate from route selection. Coordinates stay editable; named
search results also retain their label for the selected endpoint. The map
requires explicit point-picking mode. The primary route action and
selectable route cards use localized distance and ETA labels; the
recommendation explanation is only shown when the server supplies a
consistent ranking. No live traffic or route legality is implied.

On a wide display the map and scrollable controls are side by side. The
portrait layout keeps the map above the controls; loading and request
messages stay above the two panes. Server and token remain session-only.
The release build starts with empty endpoints rather than demo coordinates.

The hosted Monaco instrumentation test exercises settings, saved data,
search and real route selection, and writes screenshots of the home and
route states to its additional test outputs. The screenshots contain
public fixture routes and no visible credentials. These are emulator
checks, not a usability study or physical-device validation.

The primary route action remains visible below the scrolling controls on
compact phones. Coordinate and connection inputs use left-to-right text
direction within the Persian UI. A map viewport resize refits the current
route or loaded region after layout, with padding bounded by map size.
The emulator test checks the actual visible selected line in the map image
(not just route-card semantics) before saving its route screenshot.

See [mobile offline controls](offline-routing.md#installed-region-catalog-and-mobile-controls) for the debug region catalog, progress, one-shot reroute, hybrid fallback, local favorites and night mode.


## Online maneuver geometry

When the qualified Valhalla response includes step LineStrings that reconstruct
the complete route in order, the API attaches optional zero-based shape indices
to its maneuvers. Consecutive duplicate coordinates do not change the original
index space. Missing or inconsistent step geometry leaves the preview available
without anchors. Android accepts the indices only as a complete, strictly
increasing sequence matching the route coordinates and endpoints. Older servers
remain compatible. These are geometry anchors, not proof of road legality or
physical GPS accuracy; existing foreground navigation restrictions still apply.
