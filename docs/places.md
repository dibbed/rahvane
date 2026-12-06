# Local place search

The authenticated POST `/v1/places/search` accepts a JSON query (2–120 characters) and a limit (1–20). It returns named OSM features and representative coordinates, not complete street addresses or verified entrances. Both the web planner and a future Android client can use the same endpoint.

## Prepare a local index

Using Osmium and the existing Gorgan extract, run from the project root (Linux or WSL):

```sh
osmium tags-filter data/gorgan/gorgan-261205.osm.pbf n/name n/name:fa n/name:en -o data/gorgan/named-nodes.osm.pbf --overwrite
osmium export data/gorgan/named-nodes.osm.pbf --geometry-types=point --add-unique-id=type_id -f geojson -o data/gorgan/named-nodes.geojson --overwrite
bash scripts/prepare_web_map.sh data/gorgan/gorgan-261205.osm.pbf data/gorgan/roads.geojson
uv run python -m scripts.build_places --points data/gorgan/named-nodes.geojson --roads data/gorgan/roads.geojson --output data/gorgan/places.json
```

Set `RAHVANE_PLACES_PATH=data/gorgan/places.json` before starting the API. Without the index the endpoint returns 503; an explicitly configured invalid index fails startup. A search with no match returns an empty array. The operator owns the file path; clients cannot choose it. Requests use POST rather than putting query text in URLs. No query retention is implemented. Keep OSM derivatives outside Git and comply with the ODbL and attribution obligations.

Persian search normalizes Arabic Yeh/Kaf, Persian and Arabic digits, combining marks, joiners and whitespace. It checks Persian, default and English names and alternate names, prioritizing exact matches, then prefixes, then token matches. Road results use a vertex on the OSM way; multiple segments may share a name and a result may not be a suitable vehicle entrance. Do not treat this as comprehensive geocoding. The bounded in-memory index is intended for a city extract, not a national search service.

## Observed local results (2026-12-06)

The Gorgan extract produced 5,847 distinct named entries (932 point features and 4,915 road features). The index occupied 682,671 bytes. Four query strings repeated 100 times each averaged 3.58 ms for the in-process search, excluding HTTP, startup and concurrent load. This is a local observation, not a latency SLA.

A phone-sized Edge browser test searched for the Arabic-character spelling of خیابان جامی, selected the matching Persian road, and requested a real route through the local FastAPI and Valhalla services. All six browser tests passed locally, including two live tests. The browser test is not a native Android or physical-device test.

## Mobile direction

The product target is native Android navigation, not a desktop-only website. Keep routing and search contracts shared across clients. The roadmap calls for evaluating Kotlin, Jetpack Compose, MapLibre Android and Ferrostar after the backend and routing value are established. Native builds, device GPS, maneuver guidance, rerouting and offline routing are not implemented yet. Android SDK was not found at the standard local Windows SDK location; confirm the toolchain before attempting an APK. Do not expose the current loopback development API on a public network or embed provider secrets in an app. Production authentication and encrypted transport are prerequisites for phone connectivity outside a controlled local development setup.
