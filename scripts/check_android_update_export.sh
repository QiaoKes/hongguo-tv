#!/usr/bin/env bash
set -euo pipefail

api_level="${1:?API level required}"
package=rocks.aston.hongguotv.mpv.debug
runner="$package.test/rocks.aston.hongguotv.UpdateApkSaverInstrumentation"
evidence="$(mktemp -d)"
trap 'rm -rf "$evidence"' EXIT

adb install android/app/build/outputs/apk/mpv/debug/app-mpv-debug.apk
adb install android/app/build/outputs/apk/androidTest/mpv/debug/app-mpv-debug-androidTest.apk
adb shell am instrument -w -e mode save "$runner" | tee "$evidence/save.log"
grep -q "UPDATE_EXPORT_OK sdk=$api_level mode=save" "$evidence/save.log"
