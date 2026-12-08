FROM ubuntu:24.04 AS base
RUN apt-get update \
    && apt-get upgrade -y \
    && apt-get install -y --no-install-recommends python3 ca-certificates \
    && dpkg --compare-versions "$(dpkg-query -W -f='${Version}' libsqlite3-0)" ge 3.45.1-1ubuntu2.12 \
    && rm -rf /var/lib/apt/lists/*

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
RUN useradd --no-create-home --uid 10001 --shell /usr/sbin/nologin appuser
USER appuser
CMD ["/app/.venv/bin/uvicorn", "rahvane.api:app", "--host", "0.0.0.0", "--no-access-log"]
