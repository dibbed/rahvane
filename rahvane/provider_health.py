"""Per-process provider cooldowns; all transitions are synchronous on the event loop."""


class ProviderHealth:
    def __init__(self):
        self.failures = 0
        self.open_until = None
        self.probing = False
        self.generation = 0

    def acquire(self, now: float) -> int | None:
        if self.open_until is not None:
            if now < self.open_until or self.probing:
                return None
            self.probing = True
        return self.generation

    def finish(
        self, ticket: int, status: str | None, now: float, retry_after_s: float = 0
    ) -> None:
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
