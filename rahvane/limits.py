import asyncio
import math
import time

from starlette.datastructures import MutableHeaders
from starlette.responses import JSONResponse
from starlette.types import ASGIApp, Receive, Scope, Send


class ApiLimits:
    """Bounded, per-process limits for the local API, not a distributed gateway."""

    def __init__(
        self, app: ASGIApp, max_body_bytes: int, requests_per_minute: int,
        max_inflight_requests: int = 32,
    ):
        if max_body_bytes < 1 or requests_per_minute < 1 or max_inflight_requests < 1:
            raise ValueError("API limits must be positive")
        self.app = app
        self.max_body_bytes = max_body_bytes
        self.max_inflight_requests = max_inflight_requests
        self.inflight = 0
        self.capacity = requests_per_minute
        self.tokens = float(requests_per_minute)
        self.updated = time.monotonic()

    def admit(self) -> int:
        now = time.monotonic()
        rate = self.capacity / 60
        self.tokens = min(self.capacity, self.tokens + (now - self.updated) * rate)
        self.updated = now
        if self.tokens < 1:
            return max(1, math.ceil((1 - self.tokens) / rate))
        self.tokens -= 1
        return 0

    async def __call__(self, scope: Scope, receive: Receive, send: Send):
        if scope["type"] != "http" or not scope["path"].startswith("/v1/"):
            await self.app(scope, receive, send)
            return

        async def send_private(message):
            if message["type"] == "http.response.start":
                MutableHeaders(scope=message)["Cache-Control"] = "no-store"
            await send(message)

        async def reject(status, detail, headers=None):
            await JSONResponse({"detail": detail}, status_code=status, headers=headers)(
                scope, receive, send_private
            )

        retry_after = self.admit()
        if retry_after:
            await reject(429, "Request limit reached", {"Retry-After": str(retry_after)})
            return

        if self.inflight >= self.max_inflight_requests:
            await reject(503, "Request concurrency limit reached", {"Retry-After": "1"})
            return
        self.inflight += 1
        try:
            await self.serve(scope, receive, send_private, reject)
        finally:
            self.inflight -= 1

    async def serve(self, scope, receive, send_private, reject):
        body = bytearray()
        try:
            async with asyncio.timeout(10):
                while True:
                    message = await receive()
                    if message["type"] == "http.disconnect":
                        return
                    chunk = message.get("body", b"")
                    if len(body) + len(chunk) > self.max_body_bytes:
                        await reject(413, "Request body too large")
                        return
                    body.extend(chunk)
                    if not message.get("more_body", False):
                        break
        except TimeoutError:
            await reject(408, "Request body timed out")
            return

        consumed = False

        async def replay():
            nonlocal consumed
            if consumed:
                return await receive()
            consumed = True
            return {"type": "http.request", "body": bytes(body), "more_body": False}

        await self.app(scope, replay, send_private)
