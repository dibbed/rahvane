#!/usr/bin/env bash
# Build the pinned Gorgan graph and place index in a disposable runner.
set -euo pipefail
cd "$(dirname "$0")/.."
work="$PWD/data/cloud-ci"
fixture="$PWD/data/cloud-fixture"
mkdir -p "$work/reports" "$fixture"
download() {
  local url="$1" path="$2" sha="$3" timeout="$4"
  if [[ ! -f "$path" ]]; then
    curl --fail --location --connect-timeout 10 --max-time "$timeout" \
      --retry 2 --retry-max-time "$timeout" --output "$path.tmp" "$url"
    echo "$sha  $path.tmp" | sha256sum -c -
    mv "$path.tmp" "$path"
  fi
  echo "$sha  $path" | sha256sum -c -
}
download https://download.geofabrik.de/asia/iran/iran-261205.osm.pbf \
  "$fixture/iran.osm.pbf" 958470185c3a806b63000dd82e516f6fc961ac9ee1f2c37e2211a803a2d918c3 420
osmium extract --bbox 54.32,36.75,54.55,36.93 --strategy smart \
  -S types=restriction,multipolygon -o "$work/gorgan.osm.pbf" "$fixture/iran.osm.pbf" --overwrite

# National boundary is deliberately separate from the clipped regional graph.
# Do not cache or publish the raw API XML, which may contain contributor metadata.
country="$work/iran-country.osm"
trap 'rm -f "$country" "$country.tmp"' EXIT
download https://api.openstreetmap.org/api/0.6/relation/304938/full \
  "$country" 06eceb3c1c59c691bb07ef59d20f7854669c9e86f5b483621ff57b95df810217 120
osmium sort "$country" -o "$work/country-sorted.osm.pbf" --overwrite
osmium cat -c user -c uid -c changeset "$work/country-sorted.osm.pbf" -o "$work/country.osm.pbf" --overwrite
rm -f "$country" "$work/country-sorted.osm.pbf"

printf '%s\n' 'pyvalhalla==3.8.3 --hash=sha256:7dd3277502451df842f7e13f123b607e9a8380352e80c0cdff2bc4411b5c9fea' > "$work/engine-requirements.txt"
uv venv --python 3.12 "$work/engine"
uv pip install --python "$work/engine/bin/python" --require-hashes --no-deps --only-binary=:all: -r "$work/engine-requirements.txt"
"$work/engine/bin/valhalla_build_config" --mjolnir-tile-dir "$work/tiles" --mjolnir-tile-extract "$work/tiles.tar" --mjolnir-admin "$work/admin.sqlite" --mjolnir-timezone "$work/timezone.sqlite" --mjolnir-concurrency 2 --httpd-service-listen tcp://127.0.0.1:18002 > "$work/valhalla.json"
native="$work/engine/lib/python3.12/site-packages/valhalla/bin"
"$native/valhalla_build_admins" -c "$work/valhalla.json" "$work/country.osm.pbf" > "$work/admin.log" 2>&1 || { tail -30 "$work/admin.log"; exit 1; }
"$native/valhalla_build_tiles" -j 2 -c "$work/valhalla.json" "$work/gorgan.osm.pbf" > "$work/build.log" 2>&1 || { tail -30 "$work/build.log"; exit 1; }
osmium tags-filter "$work/gorgan.osm.pbf" n/name n/name:fa n/name:en -o "$work/named-nodes.osm.pbf" --overwrite
osmium export "$work/named-nodes.osm.pbf" --geometry-types=point -f geojson -o "$work/named-nodes.geojson" --overwrite
osmium tags-filter "$work/gorgan.osm.pbf" n/addr:housenumber -o "$work/address-nodes.osm.pbf" --overwrite
osmium export "$work/address-nodes.osm.pbf" --geometry-types=point -f geojson -o "$work/address-nodes.geojson" --overwrite
bash scripts/prepare_web_map.sh "$work/gorgan.osm.pbf" "$work/roads.geojson"
uv run python -m scripts.build_places --points "$work/named-nodes.geojson" --roads "$work/roads.geojson" --addresses "$work/address-nodes.geojson" --output "$work/places.json"
sha256sum "$work/gorgan.osm.pbf" "$work/country.osm.pbf" > "$work/reports/fixture-hashes.txt"
osmium --version > "$work/reports/osmium-version.txt"
