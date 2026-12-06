#!/usr/bin/env bash
# Run inside an isolated Linux network namespace; intentionally refuses normal networking.
set -euo pipefail
if (( $# != 5 )); then
  echo "Usage: check_offline_graph.sh VALHALLA_BINARY CONFIG CASES COUNTRY SIDE" >&2
  exit 2
fi
ip -j link show | python3 -c 'import json,sys; links=[i["ifname"] for i in json.load(sys.stdin)]; print("interfaces:", links); sys.exit(0 if links == ["lo"] else "Expected loopback-only network namespace")'
ip link set lo up
test -z "$(ip route show default)"
test -z "$(ip -6 route show default)"
log=$(mktemp)
"$1" "$2" 1 >"$log" 2>&1 &
pid=$!
trap 'kill "$pid" 2>/dev/null || true; rm -f "$log"' EXIT
base=http://127.0.0.1:18003
for i in $(seq 1 32); do
  kill -0 "$pid" || { tail -20 "$log"; exit 1; }
  if curl --noproxy "*" --silent --fail --max-time 1 "$base/status" >/dev/null; then break; fi
  sleep 0.25
done
curl --noproxy "*" --silent --fail --max-time 2 "$base/status"
echo
python3 - "$3" "$base" "$4" "$5" <<'PY'
import json
import sys
import urllib.request
from time import perf_counter

with open(sys.argv[1], encoding="utf-8") as file:
    cases = json.load(file)
if not isinstance(cases, list) or not 1 <= len(cases) <= 100:
    sys.exit("Expected 1 to 100 scenarios")
country, side = sys.argv[3:]
if side not in {"left", "right"} or len(country) != 2:
    sys.exit("Expected a two-letter country and left or right driving side")
opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
geometries = 0
for scenario in cases:
    case = scenario["request"]
    query = {
        "locations": [case["origin"], case["destination"]],
        "costing": "auto",
        "alternates": case.get("alternates", 1),
        "units": "kilometers",
        "format": "osrm",
        "shape_format": "geojson",
        "steps": True,
    }
    request = urllib.request.Request(
        sys.argv[2] + "/route", data=json.dumps(query).encode(),
        headers={"Content-Type": "application/json"},
    )
    start = perf_counter()
    with opener.open(request, timeout=5) as response:
        body = response.read(8_000_001)
    if len(body) > 8_000_000:
        sys.exit("Route response exceeded 8 MB")
    payload = json.loads(body)
    if payload.get("code") != "Ok" or not payload.get("routes"):
        sys.exit("No successful route")
    count = 0
    for route in payload["routes"]:
        if len(route["geometry"]["coordinates"]) < 2 or not route["legs"]:
            sys.exit("Route missing geometry or legs")
        for leg in route["legs"]:
            if not leg["admins"] or any(a["iso_3166_1"] != country for a in leg["admins"]):
                sys.exit("Unexpected route country")
            if not leg["steps"] or any(s["driving_side"] != side for s in leg["steps"]):
                sys.exit("Unexpected driving side")
            count += len(leg["steps"])
        geometries += 1
    print(scenario["name"], len(payload["routes"]), count, round((perf_counter() - start) * 1000, 1))
print("total_geometries", geometries)
PY
