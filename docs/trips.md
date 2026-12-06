# Opt-in timing observations

Trip timing is disabled unless an operator explicitly sets RAHVANE_TRIPS_PATH to a local SQLite file in a restricted directory (for example data/trips.sqlite). Start the API with access logging disabled. The API does not collect GPS samples, coordinates, names or account identifiers. The current model is a controlled local evaluation tool, not a production telemetry system.

POST /v1/trips accepts explicit consent, provider (currently valhalla only) and the original predicted_s. Start recording at departure, not while browsing alternatives. The response contains an opaque trip ID and a separate random trip token. Keep that token private. POST /v1/trips/{trip_id}/complete accepts followed_route (boolean); send the token in X-Trip-Token and the normal backend bearer token. A false assertion deletes the record. A true assertion stores elapsed server wall-clock seconds and returns an Observation. DELETE /v1/trips/{trip_id} with both credentials deletes the row. No HTTP endpoint lists trips. The database stores a hash of the trip token, not the token itself.

Retention is 30 days from start; expired rows are purged at startup and on store operations. On an idle service, an operator must run the purge command periodically. The store is bounded to 10,000 rows, uses transactions and SQLite secure_delete, and has no backups managed by the application. Disk encryption, restricted OS access, backup deletion, consent history, account-level authorization and distributed retention enforcement remain deployment requirements. SQLite secure_delete is not a guarantee of erasure from backups, filesystem snapshots or journal remnants.

```sh
uv run python -m scripts.export_trips --db data/trips.sqlite --purge-only
uv run python -m scripts.export_trips --db data/trips.sqlite > data/observations.json
uv run python -m scripts.evaluate_eta --input data/observations.json --cutoff 2026-12-01T00:00:00Z
```

Export only on authorized operator request. Exported observations remain sensitive, and deleting the source row does not remove copies. Do not retain exports unnecessarily or commit them. No raw location or actual driven path is collected. Elapsed time includes any delay between departure/completion requests and may differ from driving time. Route adherence and predicted ETA are client assertions, not independently verified measurements. Real data quality and statistical validation are required before using these observations for ETA correction or provider comparison. No live ranking is changed by this feature.
