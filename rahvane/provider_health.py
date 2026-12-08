"""Per-process provider cooldowns; all transitions are synchronous on the event loop."""


from typing import Literal

from pydantic import BaseModel

Status = Literal["ok", "timeout", "rate_limited", "unavailable", "invalid_response", "no_route"]


class ProviderHealthSnapshot(BaseModel):
    provider: str
    circuit: Literal["closed", "open", "half_open"]
    retry_after_s: float
    probe_inflight: bool
    completed: int
    blocked: int
    cancelled: int
    inflight: int
    last_status: Status | None


class ProviderHealthResponse(BaseModel):
    providers: list[ProviderHealthSnapshot]


class ProviderHealth:
    def __init__(self):
        self.failures = 0
        self.open_until = None
        self.probing = False
        self.generation = 0
        self.completed = 0
        self.blocked = 0
        self.cancelled = 0
        self.inflight = 0
        self.last_status: Status | None = None

    def snapshot(self, provider: str, now: float) -> ProviderHealthSnapshot:
        circuit: Literal["closed", "open", "half_open"] = "closed"
        remaining = 0.0
        if self.open_until is not None:
            remaining = max(0.0, self.open_until - now)
            circuit = "open" if remaining > 0 else "half_open"
        return ProviderHealthSnapshot(
            provider=provider, circuit=circuit, retry_after_s=remaining,
            probe_inflight=self.probing, completed=self.completed,
            blocked=self.blocked, cancelled=self.cancelled, inflight=self.inflight,
            last_status=self.last_status,
        )

    def acquire(self, now: float) -> int | None:
        if self.open_until is not None:
            if now < self.open_until or self.probing:
                self.blocked += 1
                return None
            self.probing = True
        self.inflight += 1
        return self.generation

    def finish(
        self, ticket: int, status: Status | None, now: float, retry_after_s: float = 0
    ) -> None:
        self.inflight -= 1
        if status is None:
            self.cancelled += 1
        else:
            self.completed += 1
            self.last_status = status
        # Even an already-in-flight response can carry a newer service limit.
        # Never allow an older response to shorten that limit or close the circuit.
        if status == "rate_limited" or (status == "unavailable" and retry_after_s > 0):
            self._open(now, max(30, retry_after_s))
            return
        if ticket != self.generation:
            return
        probe = self.probing
        self.probing = False
        if status is None:
            return  # Caller cancellation is not a provider failure.
        if status in ("ok", "no_route"):
            self.failures = 0
            self.open_until = None
        elif status in ("timeout", "unavailable"):
            self.failures += 1
            if probe or self.failures >= 3:
                self._open(now, 30)
        elif probe:
            self._open(now, 30)
        else:
            self.failures = 0

    def _open(self, now: float, delay: float):
        self.generation += 1
        self.open_until = max(self.open_until or 0, now + delay)
        self.failures = 0
        self.probing = False
