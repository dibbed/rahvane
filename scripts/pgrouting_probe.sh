#!/usr/bin/env bash
# Disposable CI runner only; isolated Unix socket, no TCP listener.
set -euo pipefail
cd "$(dirname "$0")/.."
work=$(mktemp -d)
bin=/usr/lib/postgresql/16/bin
cleanup() {
  "$bin/pg_ctl" -D "$work/db" -m fast stop >/dev/null 2>&1 || true
  rm -rf "$work"
}
trap cleanup EXIT
"$bin/initdb" -D "$work/db" --auth=trust --no-locale >/dev/null
"$bin/pg_ctl" -D "$work/db" -l "$work/server.log" -o "-h '' -k $work -p 15432" -w start
"$bin/psql" -X -h "$work" -p 15432 -d postgres -v ON_ERROR_STOP=1 -f scripts/pgrouting_probe.sql
