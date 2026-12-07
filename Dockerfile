FROM python:3.12-slim AS base
RUN apt-get update \
    && DEBIAN_FRONTEND=noninteractive apt-get upgrade -y --no-install-recommends \
    && rm -rf /var/lib/apt/lists/*

FROM base AS build
WORKDIR /app
COPY pyproject.toml uv.lock ./
RUN pip install --no-cache-dir uv==0.13.4 && uv sync --locked --no-dev

FROM base
WORKDIR /app
COPY --from=build /app/.venv ./.venv
COPY rahvane ./rahvane
RUN useradd --system --uid 10001 appuser
USER appuser
CMD ["/app/.venv/bin/uvicorn", "rahvane.api:app", "--host", "0.0.0.0", "--no-access-log"]
