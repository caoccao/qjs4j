#!/usr/bin/env bash
set -euo pipefail

api=$(adb shell getprop ro.build.version.sdk | tr -d '\r')
if [[ "$api" != "$ANDROID_TEST_API" ]]; then
  printf 'Expected Android API %s, got %s\n' "$ANDROID_TEST_API" "$api" >&2
  exit 1
fi

remote=/data/local/tmp/qjs4j-smoke.jar
trap 'adb shell rm -f "$remote" || true' EXIT
adb push build/android-smoke/qjs4j-smoke.jar "$remote"
adb shell dalvikvm -Xmx256m -cp "$remote" AndroidSmoke 2>&1 | tee build/android-smoke/art.log
grep -Fxq 'Android ART smoke OK' build/android-smoke/art.log
