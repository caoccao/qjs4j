#!/usr/bin/env bash
set -euo pipefail

# Keep device paths and the remote classpath intact when adb runs from Git Bash.
export MSYS_NO_PATHCONV=1

api=$(adb shell getprop ro.build.version.sdk | tr -d '\r')
if [[ "$api" != "$ANDROID_TEST_API" ]]; then
  printf 'Expected Android API %s, got %s\n' "$ANDROID_TEST_API" "$api" >&2
  exit 1
fi

remote=/data/local/tmp/qjs4j-smoke.jar
remote_library=/data/local/tmp/qjs4j-desugar.jar
trap 'adb shell rm -f "$remote" "$remote_library" || true' EXIT
adb push build/android-smoke/qjs4j-smoke.jar "$remote"
adb push build/android-smoke/qjs4j-desugar.jar "$remote_library"
adb shell dalvikvm -Xmx256m -cp "$remote:$remote_library" AndroidSmoke "$api" 2>&1 | tee build/android-smoke/art.log
grep -Fxq 'Android ART smoke OK' build/android-smoke/art.log
