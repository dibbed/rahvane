# Local web client

The React and TypeScript client uses MapLibre GL JS for a local route-planning interface. It displays the backend's ranked candidates, distances, uncalibrated ETA, score and provider status. Users can enter latitude and longitude (including Persian digits) or select points on the map. Route selection is separate from route ranking. Named-place search uses an optional independent OSM index; see [place search](places.md).

## Run

Start the local Valhalla instance and the authenticated backend as described in the README. The backend must listen on 127.0.0.1:8000. Install Node 22.18+ and npm, then:

```sh
cd web
npm ci
npm run dev
```

Open http://127.0.0.1:15173 and enter the backend's access token. The dev server proxies API requests to the local backend. The token stays in component memory and is never placed in a Vite environment variable or browser storage. Do not enter a commercial provider's key. Both servers are loopback-only development services, not a production deployment.

The dev port avoids a Windows reserved range observed during development. For a build, use `npm run build`; `npm run preview` serves the build locally at port 4173 with the same proxy. MapLibre v6 needs its worker URL set explicitly for Vite; see the [official setup guide](https://maplibre.org/maplibre-gl-js/docs/).

## Local road map

The default style has no external basemap. To draw the roads from an existing, appropriately licensed OSM extract, install Osmium and run from the project root (Linux or WSL):

```sh
bash scripts/prepare_web_map.sh data/gorgan/gorgan-261205.osm.pbf web/public/local-roads.geojson
```

In `web/.env.local` set `VITE_LOCAL_ROADS_URL=/local-roads.geojson`. Restart Vite after changing the environment. Alternatively, configure `VITE_MAP_STYLE_URL` to an operator-approved MapLibre style; it takes precedence over local linework. Do not place secrets in either variable. Retain all source attribution and check the OSM ODbL obligations before distributing derivative data. The local GeoJSON is ignored by Git. It contains highway linework, not a full cartographic basemap or a searchable place index.

The Gorgan road file was generated from the same dated extract as the local graph; its observed size was 2,025,462 bytes and SHA-256 was `9bf6a5e16b24a736d430d77fa34863b5d55ddb1e413fbbffae6b6dea31d42bbf`.

## Checks

```sh
npm run build
npx playwright install chromium
npm test
```

Set `RAHVANE_WEB_PREVIEW=1` to test the built client rather than the dev server. Browser tests use synthetic route responses for ranking, selection, authorization and input validation, plus map clicking. The live test is disabled by default; run it only against a local Gorgan graph, backend and configured `/local-roads.geojson`. Set `RAHVANE_WEB_TEST_TOKEN` to the backend access token and `PLAYWRIGHT_CHANNEL=msedge` when testing with an installed Edge browser. Optionally set `RAHVANE_WEB_SCREENSHOT=1` to keep local screenshots in the ignored test-results directory. Do not publish screenshots that reveal sensitive trips or credentials.

On 2026-12-06 the live browser test reached the local FastAPI service, received alternatives from Valhalla and rendered the real Gorgan linework. All four browser tests passed on Windows with Edge against both the dev server and the built client preview, including the opt-in live test. The desktop and mobile layouts were inspected after fixing the route bounds on resize. The browser does not call external routing services.

## Limits

Full address and house-number geocoding, calibrated ETA, provider activation, comparative traffic freshness, road-level verification, GPS navigation and public deployment are not implemented in the web client. The initial local map has no road labels or complete POI coverage. Production reverse-proxy, TLS, authentication lifecycle, limits, monitoring and accessibility testing remain separate work. The map bundle still triggers a size warning; measure load performance before optimizing it.
