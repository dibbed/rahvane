import asyncio
from datetime import UTC, datetime, timedelta

import httpx
import pytest

from rahvane.api import create_app
from rahvane.trips import Completion, StartTrip, TripStore

NOW = datetime(2026, 12, 6, 12, tzinfo=UTC)


def start():
    return StartTrip(consent=True, provider="valhalla", predicted_s=300)


def test_consent_required():
    with pytest.raises(ValueError):
        StartTrip(consent=False, provider="valhalla", predicted_s=300)


def test_trip_is_private_and_can_be_deleted(tmp_path):
    store = TripStore(tmp_path / "trips.sqlite")
    trip = store.start(start(), NOW)
    with pytest.raises(KeyError):
        store.complete(trip.trip_id, "wrong", Completion(followed_route=True), NOW + timedelta(seconds=320))
    result = store.complete(trip.trip_id, trip.trip_token, Completion(followed_route=True),
                            NOW + timedelta(seconds=320))
    assert result.actual_s == 320
    assert result.predicted_s == 300
    with pytest.raises(ValueError):
        store.complete(trip.trip_id, trip.trip_token, Completion(followed_route=True),
                       NOW + timedelta(seconds=321))
    store.delete(trip.trip_id, trip.trip_token, NOW + timedelta(seconds=321))
    with pytest.raises(KeyError):
        store.delete(trip.trip_id, trip.trip_token, NOW + timedelta(seconds=322))


def test_unmatched_trip_excluded_and_expiry(tmp_path):
    store = TripStore(tmp_path / "trips.sqlite")
    trip = store.start(start(), NOW)
    assert store.complete(trip.trip_id, trip.trip_token, Completion(followed_route=False),
                          NOW + timedelta(seconds=120)) is None
    with pytest.raises(KeyError):
        store.delete(trip.trip_id, trip.trip_token, NOW + timedelta(seconds=121))
    trip = store.start(start(), NOW)
    store.purge(NOW + timedelta(days=30))
    with pytest.raises(KeyError):
        store.delete(trip.trip_id, trip.trip_token, NOW + timedelta(days=30))


def test_api_is_opt_in_and_requires_both_credentials(tmp_path):
    async def run():
        for path in (None, str(tmp_path / "trips.sqlite")):
            app = create_app(token="test", trips_path=path)
            async with (
                app.router.lifespan_context(app),
                httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client,
            ):
                body = start().model_dump()
                headers = {"Authorization": "Bearer test"}
                assert (await client.post("/v1/trips", json=body)).status_code == 401
                response = await client.post("/v1/trips", json=body, headers=headers)
                assert response.status_code == (201 if path else 503)
                if path:
                    trip = response.json()
                    url = "/v1/trips/" + trip["trip_id"]
                    assert (await client.delete(url, headers=headers)).status_code == 422
                    assert (await client.delete(url, headers={**headers, "X-Trip-Token": "wrong"})).status_code == 404
                    assert (await client.delete(url, headers={**headers, "X-Trip-Token": trip["trip_token"]})).status_code == 204

    asyncio.run(run())


def test_export_contains_only_completed_observations(tmp_path):
    path = tmp_path / "trips.sqlite"
    store = TripStore(path)
    completed = store.start(start(), NOW)
    store.start(start(), NOW)
    store.complete(completed.trip_id, completed.trip_token, Completion(followed_route=True),
                   NOW + timedelta(seconds=330))
    rows = TripStore(path).observations(NOW + timedelta(seconds=331))
    assert len(rows) == 1
    assert rows[0].actual_s == 330
    assert rows[0].trip_id == completed.trip_id
    assert "token" not in rows[0].model_dump_json()
    assert completed.trip_token.encode() not in path.read_bytes()


def test_no_location_fields_are_accepted():
    with pytest.raises(ValueError):
        StartTrip.model_validate({"consent": True, "provider": "valhalla",
                                  "predicted_s": 300, "gps": [36.84, 54.43]})

def test_prediction_receipt_is_single_use_and_bounded():
    from rahvane.trips import PredictionReceipts

    receipts = PredictionReceipts()
    token = receipts.issue("valhalla", 300, 10)
    assert not receipts.consume(token, "valhalla", 301, 11)
    assert receipts.consume(token, "valhalla", 300, 11)
    assert not receipts.consume(token, "valhalla", 300, 12)
    expired = receipts.issue("valhalla", 300, 10)
    assert not receipts.consume(expired, "valhalla", 300, 310)
    first = receipts.issue("valhalla", 300, 400)
    for _ in range(1024):
        receipts.issue("valhalla", 300, 400)
    assert not receipts.consume(first, "valhalla", 300, 401)


def test_existing_trip_database_migrates_without_inventing_provenance(tmp_path):
    import sqlite3

    path = tmp_path / "legacy.sqlite"
    with sqlite3.connect(path) as db:
        db.execute("""CREATE TABLE trips (
            id TEXT PRIMARY KEY, token_hash TEXT NOT NULL, provider TEXT NOT NULL,
            predicted_at TEXT NOT NULL, predicted_s REAL NOT NULL,
            completed_at TEXT, actual_s REAL)""")
        db.execute("INSERT INTO trips VALUES (?, ?, ?, ?, ?, ?, ?)", (
            "old", "hash", "valhalla", NOW.isoformat(), 300,
            (NOW + timedelta(seconds=320)).isoformat(), 320,
        ))
    rows = TripStore(path).observations(NOW + timedelta(seconds=321))
    assert rows[0].prediction_source == "client_reported"


def test_api_can_record_a_server_issued_prediction_without_storing_locations(tmp_path):
    from rahvane.routing import Route, Router

    class LocalProvider:
        name = "valhalla"

        async def routes(self, request):
            return [Route(provider=self.name, duration_s=300, distance_m=1700,
                          geometry=[(54.43, 36.84), (54.44, 36.85)],
                          received_at=datetime.now(UTC))]

    async def run():
        app = create_app(token="test", trips_path=str(tmp_path / "trips.sqlite"))
        async with (
            app.router.lifespan_context(app),
            httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test",
                              headers={"Authorization": "Bearer test"}) as client,
        ):
            app.state.router = Router([LocalProvider()])
            route_request = {"origin": {"lat": 36.84, "lon": 54.43},
                             "destination": {"lat": 36.85, "lon": 54.44}}
            default = (await client.post("/v1/routes", json=route_request)).json()
            assert default["trip_receipts"] is None
            route_request["include_trip_receipts"] = True
            response = await client.post("/v1/routes", json=route_request)
            assert response.status_code == 200
            token = response.json()["trip_receipts"][0]
            body = {**start().model_dump(), "prediction_receipt": token}
            assert (await client.post("/v1/trips", json={**body, "predicted_s": 301})).status_code == 409
            issued = await client.post("/v1/trips", json=body)
            assert issued.status_code == 201
            assert (await client.post("/v1/trips", json=body)).status_code == 409
            trip = issued.json()
            completed = await client.post("/v1/trips/" + trip["trip_id"] + "/complete",
                json={"followed_route": True}, headers={"X-Trip-Token": trip["trip_token"]})
            assert completed.status_code == 200
            assert completed.json()["prediction_source"] == "server_issued"
            assert app.state.trips.observations(datetime.now(UTC))[0].prediction_source == "server_issued"

    asyncio.run(run())

def test_trip_connections_use_sqlite_defensive_mode(tmp_path):
    import sqlite3

    store = TripStore(tmp_path / "trips.sqlite")
    with store.transaction() as db:
        assert db.getconfig(sqlite3.SQLITE_DBCONFIG_DEFENSIVE) is True
        assert db.execute("PRAGMA trusted_schema").fetchone()[0] == 0
        assert db.execute("PRAGMA secure_delete").fetchone()[0] == 1
