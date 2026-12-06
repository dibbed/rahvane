#!/usr/bin/env bash
set -eu

if [ "$#" -ne 2 ]; then
    echo "Usage: $0 input.osm.pbf output.geojson" >&2
    exit 2
fi

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
mkdir -p "$(dirname "$2")"
osmium tags-filter "$1" w/highway -o "$work/roads.osm.pbf"
osmium export "$work/roads.osm.pbf" --geometry-types=linestring -f geojson -o "$2" --overwrite
