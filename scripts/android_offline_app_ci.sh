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
adb shell cmd connectivity airplane-mode enable
adb shell svc wifi disable
adb shell svc data disable
cd android
bash gradlew --no-daemon :app:testDebugUnitTest :app:connectedDebugAndroidTest \
  -PrahvaneGpsPreview=true -PrahvaneVoicePreview=true \
  -Pandroid.testInstrumentationRunnerArguments.class=io.rahvane.app.OfflineAppTest
python3 - <<'PY' | tee "$work/reports/offline-app-apk.json"
import json
from pathlib import Path
from zipfile import ZipFile

app = Path("app/build/outputs/apk/debug/app-debug.apk")
with ZipFile(app) as apk:
    names = apk.namelist()
    assert "assets/gorgan/manifest.json" in names
    assert "assets/gorgan/NOTICE.txt" in names
    assert any(n.startswith("assets/gorgan/tiles/") and n.endswith(".gph") for n in names)
    libs = [n for n in names if n.startswith("lib/") and "valhalla" in n.lower()]
    assert any(n.startswith("lib/x86_64/") for n in libs), libs
    assert any(n.startswith("lib/arm64-v8a/") for n in libs), libs
    print(json.dumps({"apkBytes": app.stat().st_size, "nativeLibraries": libs}))
PY
