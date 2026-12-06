# Android route planner

Rahvane retains the FastAPI and Valhalla backend. The native Kotlin/Compose client uses MapLibre Android to draw route geometry, search the local OSM name index, select endpoints and request ranked alternatives. The map can load local road linework from the authenticated GET /v1/map/roads endpoint. Set RAHVANE_ROADS_PATH=data/gorgan/roads.geojson on the backend, then use the map download button. Without this file the map shows route geometry only. This is not a full cartographic basemap. Its one-shot location action requires foreground permission and rejects fixes with accuracy worse than 100 m. It does not record trips or request background location.

Build with JDK 17 and Android SDK platform 36:

```sh
cd android
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

On Windows use gradlew.bat. CI builds a debug APK; a successful build does not prove installation, device rendering or GPS behavior. The debug APK may connect over HTTP only to emulator host 10.0.2.2 or loopback. Use the corrected graph described in [local engine validation](local-engine.md), not the original graph. Start the existing backend on port 8000 and use the operator's access token. A physical phone can use adb reverse tcp:8000 tcp:8000 with the debug client and a controlled USB connection. Release networking requires HTTPS; never expose the development API publicly. The token is entered at runtime and held in memory, not compiled into the app or saved in preferences. No external provider secrets belong in the client.

The app currently requires a running backend to compute routes, search and load local linework. The map can be saved explicitly for offline viewing in app-private storage. Offline routing, background navigation, turn-by-turn instructions, speech, rerouting and device-level validation are still pending. The initial debug build is for engineering evaluation, not a production release.


## Maneuver preview

For the qualified Iran graph in [local engine validation](local-engine.md), the operator can set `RAHVANE_GUIDANCE_COUNTRY=IR`. Android requests `include_guidance: true` when planning. The backend only returns a preview for a single-leg Valhalla route reporting Iran and right-hand driving, with a bounded, well-formed depart-to-arrive sequence and endpoints close to the route geometry. If the preview cannot be parsed, the ordinary route remains available. The feature is disabled by default; no third-party provider instructions are inferred.

The planner can show up to the first 50 steps before departure. Known maneuvers have Persian labels, unknown types/modifiers are explicitly unavailable. Distances are engine step distances, not live distances to a turn. This does not certify individual maneuvers or road legality. The preview has no GPS synchronization, voice prompts, or automatic rerouting and must not be used as live driving guidance. Field validation is still required.


## Foreground route monitoring

The experimental monitor runs only while the planner is visible. It requires precise foreground GPS permission and stops on pause, exit or explicit stop. It rejects stale, mocked and low-accuracy fixes; three outside samples spanning at least six seconds are required before reporting a possible deviation. The local calculation measures distance to line segments, not road identity, driving direction or route legality. Nearby parallel roads, intersections, bridges and GPS errors can still be ambiguous. It does not report verified arrival. Experimental upcoming instructions require exact step anchors and unambiguous forward progress.

Automatic rerouting is off by default. If enabled, a confirmed geometric deviation can send the current fix and existing destination to the configured backend. Attempts are separated by at least 30 seconds; if the request fails, the previous geometry remains visible with an error. No background GPS, location history or telemetry is added. The optional voice alert uses an installed Persian voice that does not require network access; if none is available, the app remains silent. Voice may also announce a known upcoming maneuver once, between roughly 70 and 180 metres along the geometry, when progress is unambiguous. It stays silent for unknown steps and when progress is uncertain. This is not field-validated voice navigation.

The default location request interval is two seconds; the optional longer interval requests five seconds and ten metres of displacement. Actual sampling is controlled by Android. Battery impact has not been measured. The current map and route remain in memory during a network failure. The downloaded road map can also be saved and reopened across app restarts, but a new route still requires the server. Road-level map matching, offline routing and field validation remain separate tasks. Unit tests use synthetic samples; the emulator checks foreground start/stop alongside a real route request.


### Progress anchors

The server includes a shape_index only when all OSRM step geometries, after removal of consecutive duplicate vertices, exactly reconstruct the route in order. A bad or absent step shape leaves all anchors null, while the pre-trip preview remains usable. A local replay of six routes from the corrected Gorgan graph found 70/70 anchored steps. These were fixed synthetic route requests on real OSM data, not recorded journeys.

The Android progress estimate uses bounded segment projections and cumulative geometric distance. Multiple plausible projections far apart along the route, implausible forward jumps, reverse motion, stale samples, and proximity to a maneuver within the uncertainty margin suppress the cue. A fresh forward movement is required before estimates resume. This is not road-level map matching; parallel carriageways and real-world lane restrictions are not resolved. Do not rely on this experimental feature for driving.


## Offline map

After downloading the local roads, use the save button to keep a copy in the app's private directory. The saved map can be opened or deleted without an access token or network connection. The app verifies the bounded GeoJSON linework before rendering or writing, and replaces the previous file atomically. The cache holds one OSM road extract only, not tokens, GPS samples, destinations or route history. Android backup is disabled. A saved map may be out of date; refresh it explicitly when online. OSM attribution remains visible.

The map is not an offline routing graph, nor does it provide offline search. The backend remains necessary for new routing requests, including rerouting. Full device-local routing is not part of this cache.
