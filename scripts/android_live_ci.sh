#!/usr/bin/env bash
# Run only in a disposable Linux CI runner with JDK, SDK, emulator, uv and Osmium.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p data/android-ci
work="$PWD/data/android-ci"
curl --fail --location --connect-timeout 10 --max-time 25 --retry 2 --retry-connrefused --retry-max-time 55 --output "$work/monaco.osm.pbf" https://download.geofabrik.de/europe/monaco-261205.osm.pbf
echo "184d87f4c232e3b46cac6ace9f1ae5051808a845c85d59c82211c54d13258893  $work/monaco.osm.pbf" | sha256sum -c -
printf '%s\n' 'pyvalhalla==3.8.3 --hash=sha256:7dd3277502451df842f7e13f123b607e9a8380352e80c0cdff2bc4411b5c9fea' > "$work/engine-requirements.txt"
uv venv --python 3.12 "$work/engine"
uv pip install --python "$work/engine/bin/python" --require-hashes --no-deps --only-binary=:all: -r "$work/engine-requirements.txt"
"$work/engine/bin/valhalla_build_config" --mjolnir-tile-dir "$work/tiles" --mjolnir-tile-extract "$work/tiles.tar" --mjolnir-admin "$work/admin.sqlite" --mjolnir-timezone "$work/timezone.sqlite" --mjolnir-concurrency 2 --httpd-service-listen tcp://127.0.0.1:18002 > "$work/valhalla.json"
native="$work/engine/lib/python3.12/site-packages/valhalla/bin"
"$native/valhalla_build_tiles" -j 2 -c "$work/valhalla.json" "$work/monaco.osm.pbf" > "$work/build.log" 2>&1 || { tail -40 "$work/build.log"; exit 1; }
if [[ "${RAHVANE_ANDROID_MODE:-live}" == offline ]]; then
  # Never manipulate networking outside the single hosted CI emulator.
  [[ "${GITHUB_ACTIONS:-}" == true ]]
  mapfile -t serials < <(adb devices | awk 'NR > 1 && $2 == "device" {print $1}')
  [[ ${#serials[@]} == 1 && "${serials[0]}" == emulator-* ]]
  export ANDROID_SERIAL="${serials[0]}"
  fixture="$work/offline-fixture"
  mkdir -p "$fixture"
  cp -R "$work/tiles" "$fixture/tiles"
  cp "$work/valhalla.json" "$fixture/config.json"
  export RAHVANE_OFFLINE_FIXTURE="$fixture"
  adb shell cmd connectivity airplane-mode enable
  adb shell svc wifi disable
  adb shell svc data disable
  cd android
  bash gradlew --no-daemon :app:connectedDebugAndroidTest \
    -Pandroid.testInstrumentationRunnerArguments.class=io.rahvane.app.OfflineRoutingTest
  adb logcat -d -s RahvaneOfflineProbe:I "*:S" |
    grep -E 'tileBytes=|outside fixture:|missing tiles:' | tee "$work/offline-probe.log"
  grep -q 'outside fixture:' "$work/offline-probe.log"
  grep -q 'missing tiles:' "$work/offline-probe.log"
  grep -q 'tileBytes=' "$work/offline-probe.log"
  exit
fi

osmium tags-filter "$work/monaco.osm.pbf" n/name n/name:fa n/name:en -o "$work/named-nodes.osm.pbf" --overwrite
osmium export "$work/named-nodes.osm.pbf" --geometry-types=point -f geojson -o "$work/named-nodes.geojson" --overwrite
bash scripts/prepare_web_map.sh "$work/monaco.osm.pbf" "$work/roads.geojson"
uv run python -m scripts.build_places --points "$work/named-nodes.geojson" --roads "$work/roads.geojson" --output "$work/places.json"
"$native/valhalla_service" "$work/valhalla.json" 1 > "$work/engine.log" 2>&1 &
engine=$!
api=""
cleanup() {
  if [ -n "$api" ]; then kill "$api" 2>/dev/null || true; fi
  kill "$engine" 2>/dev/null || true
}
trap cleanup EXIT
for i in $(seq 1 30); do
  if curl --silent --fail --max-time 1 http://127.0.0.1:18002/status >/dev/null; then break; fi
  if ! kill -0 "$engine" 2>/dev/null; then tail -30 "$work/engine.log"; exit 1; fi
  sleep 1
done
curl --silent --fail --max-time 3 http://127.0.0.1:18002/status >/dev/null
RAHVANE_ACCESS_TOKEN=android-ci VALHALLA_URL=http://127.0.0.1:18002 RAHVANE_PLACES_PATH="$work/places.json" RAHVANE_ROADS_PATH="$work/roads.geojson" .venv/bin/python -m uvicorn rahvane.api:app --host 127.0.0.1 --port 8000 --no-access-log > "$work/api.log" 2>&1 &
api=$!
for i in $(seq 1 30); do
  if curl --silent --fail --max-time 1 http://127.0.0.1:8000/health >/dev/null; then break; fi
  if ! kill -0 "$api" 2>/dev/null; then tail -30 "$work/api.log"; exit 1; fi
  sleep 1
done
curl --silent --fail --max-time 3 http://127.0.0.1:8000/health
curl --silent --fail --max-time 3 http://127.0.0.1:8000/ready
cd android
bash gradlew --no-daemon :app:connectedDebugAndroidTest
