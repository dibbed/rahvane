FROM alpine:3.25@sha256:69447917796609cfd4bc55d0e4989e311549510ca3c5ee4eb768e25dce5f78bc AS base
RUN apk upgrade --no-cache && apk add --no-cache python3 ca-certificates

FROM base AS build
COPY --from=ghcr.io/astral-sh/uv:0.13.4@sha256:9f130421e930bfbdc563c00740466603f8723158e90297d07957c2294640262b /uv /usr/local/bin/uv
WORKDIR /app
COPY pyproject.toml uv.lock ./
ENV UV_PYTHON_DOWNLOADS=never
RUN uv sync --locked --no-dev --python /usr/bin/python3

FROM base
WORKDIR /app
COPY --from=build /app/.venv ./.venv
COPY rahvane ./rahvane
RUN adduser -D -H -u 10001 appuser
USER appuser
CMD ["/app/.venv/bin/uvicorn", "rahvane.api:app", "--host", "0.0.0.0", "--no-access-log"]
