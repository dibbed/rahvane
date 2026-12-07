# Local place search

The authenticated POST `/v1/places/search` accepts a JSON query (2–120 characters) and a limit (1–20). It returns named OSM features and representative coordinates, not complete street addresses or verified entrances. The web and Android planners use the same endpoint. An optional `near` object (latitude and longitude) ranks equally matching names by great-circle distance. It never replaces exact-name and numbered-street matching. The reference point is sent only when the user explicitly selects proximity ranking; it is not retained by the application.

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

## Android

The native Android planner uses this endpoint. See [Android setup](android.md) for the current APK and emulator checks. The index is not full address or house-number geocoding. The backend remains necessary for online search. Do not expose the loopback development API on a public network or embed provider secrets in an app.

## Offline search on Android

The authenticated GET /v1/places/index exports a validated, bounded snapshot of the configured local OSM name index, including aliases. The endpoint returns 503 when no downloadable index is available. The Android planner can explicitly download, replace or delete this snapshot in its private directory. Offline search uses the saved file even when the server address is unreachable and the token field is empty; it never falls back to a network request. Queries and reference points are not stored. The client preserves Persian digit and compound-number normalization and exact-name priority; Unicode casing outside Persian and ordinary English may differ from the server. The snapshot can be stale, holds at most 50,000 places and 16 MB of JSON, and does not provide complete address geocoding or offline route calculation. Retain OSM attribution and comply with data licensing when distributing extracts.

## Explicit address points

The optional build_places --addresses input accepts point GeoJSON with explicit addr:street and addr:housenumber tags. Only simple numeric and slash-separated numbers are indexed; search requires an exact normalized street-and-number label or alias. Address results identify recorded OSM points, not verified entrances. Updated clients recognize the address kind; older alpha clients may reject such results. The dated Gorgan extract has 51 numbered point features, 48 with a street tag, and 28 with numeric or slash-separated numbers. Coverage is sparse. Do not infer missing house numbers or treat this as comprehensive geocoding.

To prepare the optional input, filter OSM nodes by addr:housenumber, export point GeoJSON with Osmium, then pass the file using --addresses to scripts.build_places. Only street, number and point are used for address entries; no contact metadata is exported in the index.
