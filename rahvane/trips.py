import hashlib
import secrets
import sqlite3
from collections import OrderedDict
from contextlib import contextmanager
from datetime import UTC, datetime, timedelta
from pathlib import Path
from threading import Lock
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field

from rahvane.evaluation import Duration, Observation, PredictionSource

RETENTION = timedelta(days=30)
MAX_TRIPS = 10_000
RECEIPT_TTL_S = 300
MAX_RECEIPTS = 1024


class StartTrip(BaseModel):
    model_config = ConfigDict(extra="forbid", allow_inf_nan=False)
    consent: bool = Field(strict=True)
    provider: Literal["valhalla"]
    predicted_s: Duration
    prediction_receipt: str | None = Field(default=None, min_length=1, max_length=128)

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


class PredictionReceipts:
    """Process-local, single-use references to issued ETAs, without route coordinates."""

    def __init__(self):
        self._entries: OrderedDict[str, tuple[str, float, float]] = OrderedDict()
        self._lock = Lock()

    def issue(self, provider: str, predicted_s: float, now: float) -> str:
        token = secrets.token_urlsafe(32)
        with self._lock:
            while self._entries and next(iter(self._entries.values()))[2] <= now:
                self._entries.popitem(last=False)
            if len(self._entries) >= MAX_RECEIPTS:
                self._entries.popitem(last=False)
            self._entries[token] = (provider, predicted_s, now + RECEIPT_TTL_S)
        return token

    def consume(self, token: str, provider: str, predicted_s: float, now: float) -> bool:
        with self._lock:
            entry = self._entries.get(token)
            if entry is None:
                return False
            if entry[2] <= now:
                del self._entries[token]
                return False
            if entry[:2] != (provider, predicted_s):
                return False
            del self._entries[token]
            return True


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
                    actual_s REAL,
                    prediction_source TEXT NOT NULL DEFAULT 'client_reported'
                )
            """)
            if "prediction_source" not in {row["name"] for row in db.execute("PRAGMA table_info(trips)")}:
                db.execute("ALTER TABLE trips ADD COLUMN prediction_source TEXT NOT NULL DEFAULT 'client_reported'")
        self.purge(datetime.now(UTC))

    @contextmanager
    def transaction(self):
        db = sqlite3.connect(self.path, timeout=2)
        try:
            db.row_factory = sqlite3.Row
            db.setconfig(sqlite3.SQLITE_DBCONFIG_DEFENSIVE, True)
            db.execute("PRAGMA trusted_schema=OFF")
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

    def start(
        self, body: StartTrip, now: datetime, *, prediction_source: PredictionSource = "client_reported"
    ) -> TripHandle:
        handle = TripHandle(trip_id=secrets.token_hex(16), trip_token=secrets.token_urlsafe(32))
        self.purge(now)
        with self.transaction() as db:
            if db.execute("SELECT COUNT(*) FROM trips").fetchone()[0] >= MAX_TRIPS:
                raise OverflowError("Trip storage limit reached")
            db.execute(
                "INSERT INTO trips (id, token_hash, provider, predicted_at, predicted_s, prediction_source) "
                "VALUES (?, ?, ?, ?, ?, ?)",
                (handle.trip_id, digest(handle.trip_token), body.provider,
                 now.astimezone(UTC).isoformat(), body.predicted_s, prediction_source),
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
                prediction_source=row["prediction_source"],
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
                "predicted_s, actual_s, prediction_source FROM trips WHERE completed_at IS NOT NULL ORDER BY id"
            ).fetchall()
            return [Observation.model_validate(dict(row)) for row in rows]
