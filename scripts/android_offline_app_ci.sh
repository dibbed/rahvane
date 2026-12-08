#!/usr/bin/env bash
# Build and test the separately identified Gorgan app in a disposable emulator.
set -euo pipefail
cd "$(dirname "$0")/.."
[[ "${GITHUB_ACTIONS:-}" == true ]]
mapfile -t serials < <(adb devices | awk 'NR > 1 && $2 == "device" {print $1}')
[[ ${#serials[@]} == 1 && "${serials[0]}" == emulator-* ]]
export ANDROID_SERIAL="${serials[0]}"
bash scripts/cloud_prepare.sh
work="$PWD/data/cloud-ci"
export RAHVANE_OFFLINE_APP_PACK="$work/offline-app-assets"
uv run python -m scripts.pack_offline_app "$work" "$RAHVANE_OFFLINE_APP_PACK" --archive "$work/gorgan-pack.zip" | tee "$work/reports/offline-app-pack.json"
RAHVANE_CLOUD_REGION=aliabad bash scripts/cloud_prepare.sh
other="$PWD/data/cloud-ci-aliabad"
uv run python -m scripts.pack_offline_app "$other" "$other/offline-app-assets" \
  --region aliabad --archive "$work/aliabad-pack.zip" --combine-into "$RAHVANE_OFFLINE_APP_PACK" | tee "$work/reports/offline-app-aliabad.json"
# The signed public archive is a test-only input; it is not included in the app assets.
export RAHVANE_CATALOG_TEST_ASSETS="$work/catalog-test"
mkdir -p "$RAHVANE_CATALOG_TEST_ASSETS"
curl -fsSL --max-time 60 --max-filesize 1500000 --proto '=https' --proto-redir '=https' \
  https://github.com/dibbed/rahvane/releases/download/maps-catalog-v1/catalog.json \
  -o "$RAHVANE_CATALOG_TEST_ASSETS/catalog.json"
curl -fsSL --max-time 60 --max-filesize 64000000 --proto '=https' --proto-redir '=https' \
  https://github.com/dibbed/rahvane/releases/download/maps-gorgan-261205-acc669e/gorgan-pack.zip \
  -o "$RAHVANE_CATALOG_TEST_ASSETS/signed-gorgan.zip"
(cd "$RAHVANE_CATALOG_TEST_ASSETS" && printf '%s\n' \
  '91d18b00d02afc476a3b96c501badc2a31e7645b744e1406788fca2afa3b8988  catalog.json' \
  'ea42da269885026bc0d1336013b1e43eed24e0ff1eb2a10fc42c7e7baaaa5367  signed-gorgan.zip' | sha256sum -c -)
# Exercise actual public HTTPS on the emulator before testing disconnected operation.
cd android
bash gradlew --no-daemon :app:testDebugUnitTest :app:connectedDebugAndroidTest \
  -PrahvaneGpsPreview=true -PrahvaneVoicePreview=true \
  -Pandroid.testInstrumentationRunnerArguments.class=io.rahvane.app.PublicMapDownloadTest
mkdir -p "$work/reports/public-map-download"
cp -R app/build/outputs/androidTest-results/connected/. "$work/reports/public-map-download/"
# Reset only the disposable emulator's test app; the offline suite starts with catalog v1.
if adb shell pm path io.rahvane.app.offline | grep -q '^package:'; then
  adb shell pm clear io.rahvane.app.offline
fi
adb shell cmd connectivity airplane-mode enable
adb shell svc wifi disable
adb shell svc data disable
bash gradlew --no-daemon :app:connectedDebugAndroidTest \
  -PrahvaneGpsPreview=true -PrahvaneVoicePreview=true \
  -Pandroid.testInstrumentationRunnerArguments.class=io.rahvane.app.OfflineAppTest
# Verify the offline release boundary using only temporary test material.
bash ../scripts/check_release_catalog.sh "$work/reports"
python3 - <<'PY' | tee "$work/reports/offline-app-apk.json"
import json
from pathlib import Path
from zipfile import ZipFile

app = Path("app/build/outputs/apk/debug/app-debug.apk")
with ZipFile(app) as apk:
    names = apk.namelist()
    assert "assets/map-catalog-public.der" in names
    assert "assets/catalog.json" not in names and "assets/signed-gorgan.zip" not in names
    for region in ("gorgan", "aliabad"):
        assert f"assets/{region}/manifest.json" in names
        assert f"assets/{region}/NOTICE.txt" in names
        assert any(n.startswith(f"assets/{region}/tiles/") and n.endswith(".gph") for n in names)
    libs = [n for n in names if n.startswith("lib/") and "valhalla" in n.lower()]
    assert any(n.startswith("lib/x86_64/") for n in libs), libs
    assert any(n.startswith("lib/arm64-v8a/") for n in libs), libs
    print(json.dumps({"apkBytes": app.stat().st_size, "nativeLibraries": libs}))
PY
