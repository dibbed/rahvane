#!/usr/bin/env bash
# Disposable runner only; no externally accessible endpoints.
set -euo pipefail
cd "$(dirname "$0")/.."
work="$PWD/data/cloud-ci"
report="$work/reports"
mkdir -p "$report"
native="$work/engine/lib/python3.12/site-packages/valhalla/bin"
engine=""
api=""
cleanup() {
  if [[ -n "$api" ]]; then kill "$api" 2>/dev/null || true; wait "$api" 2>/dev/null || true; fi
  if [[ -n "$engine" ]]; then kill "$engine" 2>/dev/null || true; wait "$engine" 2>/dev/null || true; fi
}
trap cleanup EXIT
wait_ready() {
  local url="$1" pid="$2" log="$3"
  for _ in {1..30}; do
    if curl --silent --fail --max-time 1 "$url" >/dev/null; then return; fi
    if ! kill -0 "$pid" 2>/dev/null; then tail -30 "$log"; return 1; fi
    sleep 1
  done
  curl --silent --fail --max-time 3 "$url" >/dev/null
}
"$native/valhalla_service" "$work/valhalla.json" 1 > "$work/engine.log" 2>&1 &
engine=$!
wait_ready http://127.0.0.1:18002/status "$engine" "$work/engine.log"
curl --silent --fail --max-time 3 http://127.0.0.1:18002/status > "$report/engine-status.json"
uv run python -m scripts.check_graph --url http://127.0.0.1:18002 --cases tests/scenarios/gorgan.json --country IR --side right > "$report/graph.json"
uv run python -m scripts.check_edge_walk --url http://127.0.0.1:18002 --graph-id gorgan-261205-country --origin 36.84 54.43 --destination 36.85 54.44 --segments > "$report/segments.json"
for workers in 1 4 8; do
  uv run python -m scripts.benchmark --url http://127.0.0.1:18002 --cases tests/scenarios/gorgan.json --repeat 20 --concurrency "$workers" > "$report/asgi-load-$workers.json"
done
export RAHVANE_GORGAN_PLACES="$work/places.json"
uv run pytest -q --junitxml="$report/python.xml"
export RAHVANE_ACCESS_TOKEN
RAHVANE_ACCESS_TOKEN=$(uv run python -c 'import secrets; print(secrets.token_urlsafe(32))')
echo "::add-mask::$RAHVANE_ACCESS_TOKEN"
export VALHALLA_URL=http://127.0.0.1:18002
export RAHVANE_GUIDANCE_COUNTRY=IR RAHVANE_ENABLE_MAP_MATCHING=1
export RAHVANE_PLACES_PATH="$work/places.json" RAHVANE_ROADS_PATH="$work/roads.geojson"
export RAHVANE_TRIPS_PATH="$work/synthetic-trips.sqlite"
.venv/bin/python -m uvicorn rahvane.api:app --host 127.0.0.1 --port 8000 --no-access-log > "$work/api.log" 2>&1 &
api=$!
wait_ready http://127.0.0.1:8000/ready "$api" "$work/api.log"
uv run python -m scripts.cloud_resources --engine "$engine" --api "$api" > "$report/resources-before.json"
uv run python -m scripts.check_map_matching --url http://127.0.0.1:8000 --origin 36.84 54.43 --destination 36.85 54.44 --target-samples 20 --expected candidate > "$report/map-matching.txt"
uv run python -m scripts.cloud_probe --cases tests/scenarios/gorgan.json > "$report/http-load.json"
cp "$work/roads.geojson" web/public/local-roads.geojson
(
  cd web
  VITE_LOCAL_ROADS_URL=/local-roads.geojson npm run build
  RAHVANE_WEB_PREVIEW=1 RAHVANE_WEB_TEST_TOKEN="$RAHVANE_ACCESS_TOKEN" PLAYWRIGHT_JUNIT_OUTPUT_FILE="$report/web.xml" npm test -- --reporter=line,junit
)
# Ensure synthetic trip handles were deleted; never upload the database.
uv run python -c 'from pathlib import Path; from datetime import UTC, datetime; from rahvane.trips import TripStore; import os; assert not TripStore(Path(os.environ["RAHVANE_TRIPS_PATH"])).observations(datetime.now(UTC))'

uv run python -m scripts.cloud_resources --engine "$engine" --api "$api" > "$report/resources-after.json"
