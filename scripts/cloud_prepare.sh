#!/usr/bin/env bash
# Build the pinned Gorgan graph and place index in a disposable runner.
set -euo pipefail
cd "$(dirname "$0")/.."
region="${RAHVANE_CLOUD_REGION:-gorgan}"
case "$region" in
  gorgan) work="$PWD/data/cloud-ci" ;;
  aliabad) work="$PWD/data/cloud-ci-aliabad" ;;
  *) echo "Unsupported region" >&2; exit 2 ;;
esac
fixture="$PWD/tests/fixtures/osm"
mkdir -p "$work/reports"
(cd "$fixture" && sha256sum -c SHA256SUMS)
cp "$fixture/$region-261205.osm.pbf" "$work/$region.osm.pbf"
cp "$fixture/iran-country-v426.osm.pbf" "$work/country.osm.pbf"

printf '%s\n' 'pyvalhalla==3.8.3 --hash=sha256:7dd3277502451df842f7e13f123b607e9a8380352e80c0cdff2bc4411b5c9fea' > "$work/engine-requirements.txt"
uv venv --python 3.12 "$work/engine"
uv pip install --python "$work/engine/bin/python" --require-hashes --no-deps --only-binary=:all: -r "$work/engine-requirements.txt"
"$work/engine/bin/valhalla_build_config" --mjolnir-tile-dir "$work/tiles" --mjolnir-tile-extract "$work/tiles.tar" --mjolnir-admin "$work/admin.sqlite" --mjolnir-timezone "$work/timezone.sqlite" --mjolnir-concurrency 2 --httpd-service-listen tcp://127.0.0.1:18002 > "$work/valhalla.json"
native="$work/engine/lib/python3.12/site-packages/valhalla/bin"
"$native/valhalla_build_admins" -c "$work/valhalla.json" "$work/country.osm.pbf" > "$work/admin.log" 2>&1 || { tail -30 "$work/admin.log"; exit 1; }
"$native/valhalla_build_tiles" -j 2 -c "$work/valhalla.json" "$work/$region.osm.pbf" > "$work/build.log" 2>&1 || { tail -30 "$work/build.log"; exit 1; }
osmium tags-filter "$work/$region.osm.pbf" n/name n/name:fa n/name:en -o "$work/named-nodes.osm.pbf" --overwrite
osmium export "$work/named-nodes.osm.pbf" --geometry-types=point -f geojson -o "$work/named-nodes.geojson" --overwrite
osmium tags-filter "$work/$region.osm.pbf" n/addr:housenumber -o "$work/address-nodes.osm.pbf" --overwrite
osmium export "$work/address-nodes.osm.pbf" --geometry-types=point -f geojson -o "$work/address-nodes.geojson" --overwrite
bash scripts/prepare_web_map.sh "$work/$region.osm.pbf" "$work/roads.geojson"
uv run python -m scripts.build_places --points "$work/named-nodes.geojson" --roads "$work/roads.geojson" --addresses "$work/address-nodes.geojson" --output "$work/places.json"
sha256sum "$work/$region.osm.pbf" "$work/country.osm.pbf" > "$work/reports/fixture-hashes.txt"
osmium --version > "$work/reports/osmium-version.txt"
