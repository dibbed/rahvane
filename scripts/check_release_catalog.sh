#!/usr/bin/env bash
# Called from android/ in a disposable build environment.
set -euo pipefail
reports="$1"
[[ -n "${RAHVANE_OFFLINE_APP_PACK:-}" ]]
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/dev" "$tmp/independent"
cp app/src/debug/assets/map-catalog-public.der "$tmp/dev/"
if env -u RAHVANE_RELEASE_CATALOG_ASSETS -u RAHVANE_RELEASE_CATALOG_URL \
  bash gradlew --no-daemon :app:preReleaseBuild > "$reports/release-key-missing.log" 2>&1; then
  echo 'Missing release key unexpectedly accepted' >&2
  exit 1
fi
grep -Fq 'RAHVANE_RELEASE_CATALOG_ASSETS is required for offline release' "$reports/release-key-missing.log"
if RAHVANE_RELEASE_CATALOG_ASSETS="$tmp/dev" \
  RAHVANE_RELEASE_CATALOG_URL=https://github.com/dibbed/rahvane/releases/download/maps-production-test/catalog.json \
  bash gradlew --no-daemon :app:preReleaseBuild > "$reports/release-key-dev.log" 2>&1; then
  echo 'Development key unexpectedly accepted' >&2
  exit 1
fi
grep -Fq 'A separate production catalog public key is required' "$reports/release-key-dev.log"
# The temporary key is generated only to prove the build gate, not to sign a real release.
umask 077
openssl genpkey -algorithm EC -pkeyopt ec_paramgen_curve:prime256v1 -out "$tmp/test.pem"
openssl pkey -in "$tmp/test.pem" -pubout -outform DER -out "$tmp/independent/map-catalog-public.der"
RAHVANE_RELEASE_CATALOG_ASSETS="$tmp/independent" \
  RAHVANE_RELEASE_CATALOG_URL=https://github.com/dibbed/rahvane/releases/download/maps-production-test/catalog.json \
  bash gradlew --no-daemon :app:preReleaseBuild > "$reports/release-key-independent.log" 2>&1
printf '%s\n' '{"missingRejected":true,"developmentRejected":true,"independentAccepted":true}' > "$reports/offline-app-release-gate.json"
