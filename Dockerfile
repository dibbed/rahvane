FROM python:3.12-slim
WORKDIR /app
COPY pyproject.toml uv.lock ./
RUN pip install --no-cache-dir uv==0.8.4 && uv sync --locked --no-dev
COPY rahvane ./rahvane
RUN useradd --system --uid 10001 appuser
USER appuser
CMD ["/app/.venv/bin/uvicorn", "rahvane.api:app", "--host", "0.0.0.0", "--no-access-log"]
