# Android route planner

Rahvane retains the FastAPI and Valhalla backend. The native Kotlin/Compose client uses MapLibre Android to draw route geometry, search the local OSM name index, select endpoints and request ranked alternatives. The map can load local road linework from the authenticated GET /v1/map/roads endpoint. Set RAHVANE_ROADS_PATH=data/gorgan/roads.geojson on the backend, then use the map download button. Without this file the map shows route geometry only. This is not a full cartographic basemap. Its one-shot location action requires foreground permission and rejects fixes with accuracy worse than 100 m. It does not record trips or request background location.

Build with JDK 17 and Android SDK platform 36:

```sh
cd android
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

On Windows use gradlew.bat. CI builds a debug APK; a successful build does not prove installation, device rendering or GPS behavior. The debug APK may connect over HTTP only to emulator host 10.0.2.2 or loopback. Use the corrected graph described in [local engine validation](local-engine.md), not the original graph. Start the existing backend on port 8000 and use the operator's access token. A physical phone can use adb reverse tcp:8000 tcp:8000 with the debug client and a controlled USB connection. Release networking requires HTTPS; never expose the development API publicly. The token is entered at runtime and held in memory, not compiled into the app or saved in preferences. No external provider secrets belong in the client.

The app currently requires a running backend to compute routes, search and load local linework. The map file is held in memory; no offline map cache is implemented. Offline routing, background navigation, turn-by-turn instructions, speech, rerouting and device-level validation are still pending. The initial debug build is for engineering evaluation, not a production release.
