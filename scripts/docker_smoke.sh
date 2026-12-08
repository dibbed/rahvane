#!/usr/bin/env bash
set -euo pipefail

tmp=$(mktemp -d)
container=
fixture_token=$(python3 -c 'import secrets; print(secrets.token_urlsafe(24))')
cleanup() {
  if [[ -n "$container" ]]; then docker rm -f "$container" >/dev/null; fi
  rm -rf "$tmp"
}
trap cleanup EXIT

cat > "$tmp/roads.geojson" <<'JSON'
{"type":"FeatureCollection","features":[{"type":"Feature","properties":{},"geometry":{"type":"LineString","coordinates":[[54,36],[55,36]]}}]}
JSON
chmod 644 "$tmp/roads.geojson"

docker build --pull --tag rahvane-smoke .
container=$(docker run --detach --publish 127.0.0.1::8000 \
  --read-only --tmpfs /tmp:rw,noexec,nosuid,nodev,size=16m,mode=1777 \
  --cap-drop=ALL --security-opt=no-new-privileges:true \
  --pids-limit=64 --memory=256m --cpus=1 \
  --env "RAHVANE_ACCESS_TOKEN=$fixture_token" \
  --env RAHVANE_ROADS_PATH=/maps/roads.geojson \
  --mount "type=bind,source=$tmp/roads.geojson,target=/maps/roads.geojson,readonly" \
  rahvane-smoke)
test "$(docker exec "$container" id -u)" = 10001
test "$(docker inspect --format '{{.HostConfig.ReadonlyRootfs}}' "$container")" = true
docker exec "$container" sh -c 'grep -Eq "^NoNewPrivs:[[:space:]]+1$" /proc/1/status && grep -Eq "^CapEff:[[:space:]]+0+$" /proc/1/status'
docker exec "$container" sh -c '! touch /app/should-not-write 2>/dev/null'
docker exec "$container" sh -c '! command -v uv >/dev/null 2>&1'
docker exec "$container" sh -c '! command -v sqlite3 >/dev/null 2>&1'
docker exec "$container" sh -c 'version=$(dpkg-query -W -f=\${Version} libsqlite3-0); echo "SQLite package: $version"; dpkg --compare-versions "$version" ge 3.45.1-1ubuntu2.12'
docker exec "$container" /app/.venv/bin/python -c '
import sqlite3
import sys
import tempfile
from pathlib import Path
from rahvane.trips import TripStore
assert sys.version_info[:2] == (3, 12)
print("Python", sys.version.split()[0], "SQLite", sqlite3.sqlite_version)
with tempfile.TemporaryDirectory() as directory:
    store = TripStore(Path(directory) / "smoke.sqlite")
    with store.transaction() as db:
        assert db.getconfig(sqlite3.SQLITE_DBCONFIG_DEFENSIVE)
        assert db.execute("PRAGMA trusted_schema").fetchone()[0] == 0
        assert db.execute("PRAGMA secure_delete").fetchone()[0] == 1
'
test "$(docker inspect --format '{{(index .Mounts 0).RW}}' "$container")" = false

url="http://$(docker port "$container" 8000/tcp)"
for attempt in {1..20}; do
  if curl --silent --fail --max-time 2 "$url/health" > "$tmp/health"; then break; fi
  sleep 1
done
grep -Fxq '{"status":"ok"}' "$tmp/health"
test "$(curl -sS -o /dev/null -w '%{http_code}' --max-time 3 "$url/ready")" = 503
test "$(curl -sS -o /dev/null -w '%{http_code}' --max-time 3 "$url/v1/map/roads?smoke_access_marker")" = 401
curl -fsS --max-time 3 -H "Authorization: Bearer $fixture_token" \
  "$url/v1/map/roads?smoke_access_marker" > "$tmp/response"
cmp "$tmp/roads.geojson" "$tmp/response"
docker logs "$container" > "$tmp/log" 2>&1
grep -q 'Application startup complete' "$tmp/log"
if grep -Fq 'smoke_access_marker' "$tmp/log" || grep -Fq "$fixture_token" "$tmp/log"; then
  echo 'Request details unexpectedly appeared in container logs' >&2
  exit 1
fi
echo 'Container runs as non-root, serves read-only map data and does not log requests.'
