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
