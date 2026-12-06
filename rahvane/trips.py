import hashlib
import secrets
import sqlite3
from contextlib import contextmanager
from datetime import UTC, datetime, timedelta
from pathlib import Path
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field

from rahvane.evaluation import Duration, Observation

RETENTION = timedelta(days=30)
MAX_TRIPS = 10_000


class StartTrip(BaseModel):
    model_config = ConfigDict(extra="forbid", allow_inf_nan=False)
    consent: bool = Field(strict=True)
    provider: Literal["valhalla"]
    predicted_s: Duration

    def model_post_init(self, context):
        if not self.consent:
            raise ValueError("Explicit consent is required")


class Completion(BaseModel):
    model_config = ConfigDict(extra="forbid")
    followed_route: bool = Field(strict=True)


class TripHandle(BaseModel):
    trip_id: str
    trip_token: str


def digest(token: str) -> str:
    return hashlib.sha256(token.encode()).hexdigest()


class TripStore:
    """Local, explicitly opted-in timing records; no location or identity fields."""

    def __init__(self, path: Path):
        self.path = path
        with self.transaction() as db:
            db.execute("""
                CREATE TABLE IF NOT EXISTS trips (
                    id TEXT PRIMARY KEY, token_hash TEXT NOT NULL,
                    provider TEXT NOT NULL, predicted_at TEXT NOT NULL,
                    predicted_s REAL NOT NULL, completed_at TEXT,
                    actual_s REAL
                )
            """)
        self.purge(datetime.now(UTC))

    @contextmanager
    def transaction(self):
        db = sqlite3.connect(self.path, timeout=2)
        try:
            db.row_factory = sqlite3.Row
            db.execute("PRAGMA secure_delete=ON")
            db.execute("BEGIN IMMEDIATE")
            yield db
            db.commit()
        except BaseException:
            db.rollback()
            raise
        finally:
            db.close()

    @staticmethod
    def cleanup(db, now):
        cutoff = (now - RETENTION).astimezone(UTC).isoformat()
        db.execute("DELETE FROM trips WHERE predicted_at <= ?", (cutoff,))

    def purge(self, now):
        with self.transaction() as db:
            self.cleanup(db, now)

    def start(self, body: StartTrip, now: datetime) -> TripHandle:
        handle = TripHandle(trip_id=secrets.token_hex(16), trip_token=secrets.token_urlsafe(32))
        self.purge(now)
        with self.transaction() as db:
            if db.execute("SELECT COUNT(*) FROM trips").fetchone()[0] >= MAX_TRIPS:
                raise OverflowError("Trip storage limit reached")
            db.execute(
                "INSERT INTO trips (id, token_hash, provider, predicted_at, predicted_s) "
                "VALUES (?, ?, ?, ?, ?)",
                (handle.trip_id, digest(handle.trip_token), body.provider,
                 now.astimezone(UTC).isoformat(), body.predicted_s),
            )
        return handle

    @staticmethod
    def owned(db, trip_id, token):
        row = db.execute("SELECT * FROM trips WHERE id = ?", (trip_id,)).fetchone()
        if row is None or not secrets.compare_digest(row["token_hash"], digest(token)):
            raise KeyError("Trip not found")
        return row

    def complete(
        self, trip_id: str, token: str, body: Completion, now: datetime
    ) -> Observation | None:
        self.purge(now)
        with self.transaction() as db:
            row = self.owned(db, trip_id, token)
            if row["completed_at"] is not None:
                raise ValueError("Trip already completed")
            if not body.followed_route:
                db.execute("DELETE FROM trips WHERE id = ?", (trip_id,))
                return None
            predicted_at = datetime.fromisoformat(row["predicted_at"])
            actual = (now - predicted_at).total_seconds()
            observation = Observation(
                trip_id=trip_id, provider=row["provider"], predicted_at=predicted_at,
                completed_at=now, predicted_s=row["predicted_s"], actual_s=actual,
            )
            db.execute(
                "UPDATE trips SET completed_at = ?, actual_s = ? WHERE id = ?",
                (now.astimezone(UTC).isoformat(), actual, trip_id),
            )
            return observation

    def delete(self, trip_id: str, token: str, now: datetime):
        self.purge(now)
        with self.transaction() as db:
            self.owned(db, trip_id, token)
            db.execute("DELETE FROM trips WHERE id = ?", (trip_id,))

    def observations(self, now: datetime) -> list[Observation]:
        """Operator-only local export. Never exposed as an HTTP collection."""
        self.purge(now)
        with self.transaction() as db:
            rows = db.execute(
                "SELECT id AS trip_id, provider, predicted_at, completed_at, "
                "predicted_s, actual_s FROM trips WHERE completed_at IS NOT NULL ORDER BY id"
            ).fetchall()
            return [Observation.model_validate(dict(row)) for row in rows]
