#!/usr/bin/env bash
set -euo pipefail

# Keep device paths and the remote classpath intact when adb runs from Git Bash.
export MSYS_NO_PATHCONV=1

out=build/android-smoke
log="$out/art.log"
mkdir -p "$out"
remote=/data/local/tmp/qjs4j-smoke.jar
remote_library=/data/local/tmp/qjs4j-desugar.jar

run_smoke() {
  local api
  printf 'Checking Android device (expected API %s)\n' "$ANDROID_TEST_API"
  if ! api=$(adb shell -T getprop ro.build.version.sdk | tr -d '\r'); then
    echo 'Could not query the Android device over ADB' >&2
    return 1
  fi
  if [[ "$api" != "$ANDROID_TEST_API" ]]; then
    printf 'Expected Android API %s, got %s\n' "$ANDROID_TEST_API" "$api" >&2
    return 1
  fi

  trap 'adb shell -T rm -f "$remote" "$remote_library" || true' EXIT
  echo 'Uploading DEX archives'
  adb push "$out/qjs4j-smoke.jar" "$remote" || return
  adb push "$out/qjs4j-desugar.jar" "$remote_library" || return
  printf 'Running dalvikvm on Android API %s\n' "$api"
  adb shell -T dalvikvm -Xmx256m -cp "$remote:$remote_library" AndroidSmoke "$api"
}

if run_smoke 2>&1 | tr -d '\r' | tee "$log"; then
  :
else
  status=$?
  printf 'Android smoke command failed (exit %s)\n' "$status" | tee -a "$log" >&2
  exit "$status"
fi
if ! grep -Fxq 'Android ART smoke OK' "$log"; then
  echo 'dalvikvm exited without the Android ART smoke success marker' | tee -a "$log" >&2
  exit 1
fi
