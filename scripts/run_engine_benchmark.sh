#!/usr/bin/env bash
# One engine per invocation, on a fresh disposable Linux runner.
set -euo pipefail
cd "$(dirname "$0")/.."
engine="${1:?engine required}"
case "$engine" in
  valhalla) port=18002 ;;
  osrm) port=18003 ;;
  graphhopper) port=18004 ;;
  *) exit 2 ;;
esac
root="$PWD/data/engine-comparison"
work="$root/$engine"
mkdir -p "$root"
mkdir "$work"
report="$work/report"
mkdir "$report"
fixture="$PWD/tests/fixtures/osm"
(cd "$fixture" && sha256sum -c SHA256SUMS)
cp "$fixture/gorgan-261205.osm.pbf" "$work/gorgan.osm.pbf"
sha256sum "$work/gorgan.osm.pbf" > "$report/input.sha256"
uname -a > "$report/host.txt"
lscpu >> "$report/host.txt"
free -b >> "$report/host.txt"
pid=""
container=""
cleanup() {
  if [[ -n "$container" ]]; then docker rm -f "$container" >/dev/null 2>&1 || true
  elif [[ -n "$pid" ]]; then kill "$pid" 2>/dev/null || true; wait "$pid" 2>/dev/null || true
  fi
}
trap cleanup EXIT
measure_build() {
  local name="$1"
  shift
  /usr/bin/time -f '%e' -o "$report/$name.seconds" "$@" > "$report/$name.log" 2>&1
}
graph_size() {
  find "$@" -type f -printf '%s\n' | awk '{total+=$1} END {printf "%.0f\n",total}' > "$report/graph.bytes"
}
case "$engine" in
  valhalla)
    cp "$fixture/iran-country-v426.osm.pbf" "$work/country.osm.pbf"
    sha256sum "$work/country.osm.pbf" >> "$report/input.sha256"
    printf '%s\n' 'pyvalhalla==3.8.3 --hash=sha256:7dd3277502451df842f7e13f123b607e9a8380352e80c0cdff2bc4411b5c9fea' > "$work/requirements.txt"
    uv venv --python 3.12 "$work/venv"
    uv pip install --python "$work/venv/bin/python" --require-hashes --no-deps --only-binary=:all: -r "$work/requirements.txt"
    "$work/venv/bin/valhalla_build_config" --mjolnir-tile-dir "$work/tiles" --mjolnir-tile-extract "$work/tiles.tar" --mjolnir-admin "$work/admin.sqlite" --mjolnir-timezone "$work/timezone.sqlite" --mjolnir-concurrency 2 --httpd-service-listen tcp://127.0.0.1:18002 > "$work/valhalla.json"
    native="$work/venv/lib/python3.12/site-packages/valhalla/bin"
    measure_build admin "$native/valhalla_build_admins" -c "$work/valhalla.json" "$work/country.osm.pbf"
    measure_build tiles "$native/valhalla_build_tiles" -j 2 -c "$work/valhalla.json" "$work/gorgan.osm.pbf"
    graph_size "$work/tiles" "$work/admin.sqlite"
    printf '%s\n' 'Valhalla 3.8.3; country-qualified; auto; two service threads' > "$report/version.txt"
    "$native/valhalla_service" "$work/valhalla.json" 2 > "$report/server.log" 2>&1 &
    pid=$!
    ;;
  osrm)
    image='ghcr.io/project-osrm/osrm-backend:v6.0.0@sha256:729461bcc9ae9e6aafa92c0f93db9b060a32e85d5e72092c01ae4a4a9f1eb564'
    docker pull "$image"
    printf '%s\n' "$image; car.lua; MLD; two routing threads" > "$report/version.txt"
    build=(docker run --rm --network none --cpus 2 --cap-drop ALL --security-opt no-new-privileges --user "$(id -u):$(id -g)" -v "$work:/data" "$image")
    measure_build extract "${build[@]}" osrm-extract -t 2 -p /opt/car.lua /data/gorgan.osm.pbf
    measure_build partition "${build[@]}" osrm-partition -t 2 /data/gorgan.osrm
    measure_build customize "${build[@]}" osrm-customize -t 2 /data/gorgan.osrm
    graph_size "$work"/gorgan.osrm*
    container=$(docker run --detach --network host --cpus 2 --cap-drop ALL --security-opt no-new-privileges --user "$(id -u):$(id -g)" -v "$work:/data:ro" "$image" osrm-routed --ip 127.0.0.1 --port "$port" --threads 2 --algorithm mld /data/gorgan.osrm)
    pid=$(docker inspect --format '{{.State.Pid}}' "$container")
    ;;
  graphhopper)
    jar="$work/graphhopper-web-11.1.jar"
    curl --fail --location --retry 2 --max-time 120 'https://github.com/graphhopper/graphhopper/releases/download/11.1/graphhopper-web-11.1.jar' -o "$jar"
    printf '%s  %s\n' '8462f758d9ea49edaded557cec5c687a0a24f004ec371cd4daaeb0534824ea33' "$jar" | sha256sum -c -
    printf '%s\n' 'GraphHopper 11.1; car.json; CH with turn costs; JVM two active processors and 1 GiB max heap' > "$report/version.txt"
    java -version >> "$report/version.txt" 2>&1
    cat > "$work/config.yml" <<EOF
graphhopper:
  datareader.file: "$work/gorgan.osm.pbf"
  graph.location: "$work/graph"
  profiles:
    - name: car
      custom_model_files: [car.json]
      turn_costs:
        vehicle_types: [motorcar, motor_vehicle]
        u_turn_costs: 60
  profiles_ch:
    - profile: car
  profiles_lm: []
  graph.encoded_values: car_access, car_average_speed, road_access
  import.osm.ignored_highways: footway,construction,cycleway,path,steps
  prepare.ch.threads: 1
server:
  application_connectors:
    - type: http
      port: 18004
      bind_host: 127.0.0.1
  admin_connectors:
    - type: http
      port: 18005
      bind_host: 127.0.0.1
  request_log:
    appenders: []
EOF
    java_cmd=(java -Xmx1g -XX:ActiveProcessorCount=2 -jar "$jar")
    measure_build import "${java_cmd[@]}" import "$work/config.yml"
    graph_size "$work/graph"
    "${java_cmd[@]}" server "$work/config.yml" > "$report/server.log" 2>&1 &
    pid=$!
    ;;
esac
# A socket probe does not run a route. The initial requests are not a controlled cold-cache test.
for _ in {1..60}; do
  if (echo >/dev/tcp/127.0.0.1/"$port") 2>/dev/null; then break; fi
  kill -0 "$pid"
  sleep 1
done
(echo >/dev/tcp/127.0.0.1/"$port") 2>/dev/null
uv run python -m scripts.compare_engines --engine "$engine" --pid "$pid" --cases tests/scenarios/gorgan.json > "$report/routes.json"
if [[ ! -f "$root/exploratory-cases.json" ]]; then
  bash scripts/prepare_web_map.sh "$work/gorgan.osm.pbf" "$root/roads.geojson"
  uv run python -m scripts.explore_engine_coverage --roads "$root/roads.geojson" --cases "$root/exploratory-cases.json"
fi
cp "$root/exploratory-cases.json" "$report/exploratory-cases.json"
uv run python -m scripts.explore_engine_coverage --engine "$engine" --cases "$root/exploratory-cases.json" > "$report/exploratory.json"
if [[ "$engine" == valhalla ]]; then
  uv run python -m scripts.check_graph --url http://127.0.0.1:18002 --cases tests/scenarios/gorgan.json --country IR --side right > "$report/qualification.json"
fi
