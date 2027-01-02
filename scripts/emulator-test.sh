#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
# SPDX-License-Identifier: AGPL-3.0-or-later
#
# Start a clean emulator, run the instrumented tests on it, then try the shrunk release build, and keep the full logcat.
# Needs ANDROID_HOME and, for a usable speed, /dev/kvm.
#
# Usage: scripts/emulator-test.sh [Gradle task...]   (default: connectedDebugAndroidTest and the release build)
# Environment: API (default 34), OUT (default build/emulator)
set -euo pipefail
cd "$(dirname "$0")/.."

API="${API:-34}"
OUT="${OUT:-build/emulator}"
IMAGE="system-images;android-$API;aosp_atd;x86_64"  # AOSP without Google apps, made for tests
AVD="feldmark-test-$API"
PORT=5580
export ANDROID_SERIAL="emulator-$PORT"
RELEASE=""
[ $# -gt 0 ] || { RELEASE=1; set -- connectedDebugAndroidTest; }

mkdir -p "$OUT"
SDKMANAGER="$(command -v sdkmanager || ls "$ANDROID_HOME"/cmdline-tools/*/bin/sdkmanager | tail -1)"
AVDMANAGER="$(command -v avdmanager || ls "$ANDROID_HOME"/cmdline-tools/*/bin/avdmanager | tail -1)"
ADB="$ANDROID_HOME/platform-tools/adb"

# `yes` ends with SIGPIPE, which pipefail would report.
(yes || true) | "$SDKMANAGER" --install emulator platform-tools "$IMAGE" > "$OUT/sdkmanager.log"
echo no | "$AVDMANAGER" create avd --force --name "$AVD" --package "$IMAGE" > /dev/null

"$ANDROID_HOME/emulator/emulator" -avd "$AVD" -port "$PORT" -memory 4096 -no-window -no-audio -no-boot-anim \
  -no-snapshot -wipe-data -gpu swiftshader_indirect > "$OUT/emulator.log" 2>&1 &
EMULATOR=$!
LOGCAT=""
# The job log must be enough to understand a failure; the files need a download.
report() {
  echo "==> Failed tests"
  python3 - <<'PY'
import glob
import xml.etree.ElementTree as ET
for path in glob.glob("*/build/outputs/androidTest-results/**/*.xml", recursive=True):
    for case in ET.parse(path).iter("testcase"):
        for failure in case.findall("failure"):
            print(case.get("classname"), case.get("name"))
            print("\n".join((failure.text or "").splitlines()[:25]))
PY
  echo "==> Logcat of the app, crashes and its services (last 400 lines)"
  grep -E 'Feldmark/|AndroidRuntime|DEBUG +:|F libc|feldmark' "$OUT/logcat.txt" | tail -400
}
cleanup() {
  [ $? -eq 0 ] || report || true
  "$ADB" exec-out screencap -p > "$OUT/last-screen.png" 2>/dev/null || true
  "$ADB" emu kill > /dev/null 2>&1 || kill "$EMULATOR" 2>/dev/null || true
  [ -z "$LOGCAT" ] || kill "$LOGCAT" 2>/dev/null || true
  wait "$EMULATOR" 2>/dev/null || true
}
trap cleanup EXIT

echo "==> Waiting for the emulator (API $API)"
for _ in $(seq 150); do
  kill -0 "$EMULATOR" 2>/dev/null || { cat "$OUT/emulator.log"; echo "The emulator stopped."; exit 1; }
  [ "$("$ADB" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break
  sleep 2
done
[ "$("$ADB" shell getprop sys.boot_completed | tr -d '\r')" = 1 ] || { echo "The emulator did not boot."; exit 1; }

"$ADB" logcat -c || true
"$ADB" logcat -v threadtime '*:V' > "$OUT/logcat.txt" &
LOGCAT=$!

echo "==> ./gradlew $*"
./gradlew -Pabis=x86_64 "$@"

if [ -n "$RELEASE" ]; then
  echo "==> The release build"
  ./gradlew -Pabis=x86_64 :app:assembleRelease :replay:installDist
  # Any key will do, and the debug key is public.
  "$ANDROID_HOME/build-tools/36.0.0/apksigner" sign --ks app/debug.p12 --ks-pass pass:android \
    --out "$OUT/release.apk" app/build/outputs/apk/release/app-release-unsigned.apk
  python3 scripts/release-smoke.py "$OUT/release.apk" replay/build/install/replay/bin/replay \
    replay/src/main/resources/recordings/1a6737804/identify-two-cards.txt
fi
