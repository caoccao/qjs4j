#!/usr/bin/env bash
set -euo pipefail

sdk=${ANDROID_HOME:?ANDROID_HOME must point to an Android SDK}
if command -v cygpath >/dev/null 2>&1; then
  sdk=$(cygpath -u "$sdk")
fi
min_api=${ANDROID_MIN_API:-29}
compile_api=${ANDROID_COMPILE_API:-35}
compiler="$sdk/build-tools/35.0.0/lib/d8.jar"
android_jar="$sdk/platforms/android-$compile_api/android.jar"
if [[ ! -f "$compiler" || ! -f "$android_jar" ]]; then
  printf 'Install build-tools;35.0.0 and platforms;android-%s first\n' "$compile_api" >&2
  exit 1
fi

engine_jar=${1:-}
if [[ -z "$engine_jar" ]]; then
  shopt -s nullglob
  jars=(build/libs/*.jar)
  if [[ ${#jars[@]} -ne 1 ]]; then
    echo 'Expected exactly one engine JAR from gradle jar' >&2
    exit 1
  fi
  engine_jar=${jars[0]}
fi

out=build/android-smoke
mkdir -p "$out/classes" "$out/tools"
tools=$(cd "$out/tools" && pwd)
library="$tools/desugar_jdk_libs-2.1.5.jar"
configuration="$tools/desugar_jdk_libs_configuration-2.1.5.jar"
maven=https://dl.google.com/dl/android/maven2/com/android/tools
if [[ ! -f "$library" ]]; then
  curl --fail --location --retry 3 --output "$library" \
    "$maven/desugar_jdk_libs/2.1.5/desugar_jdk_libs-2.1.5.jar"
fi
if [[ ! -f "$configuration" ]]; then
  curl --fail --location --retry 3 --output "$configuration" \
    "$maven/desugar_jdk_libs_configuration/2.1.5/desugar_jdk_libs_configuration-2.1.5.jar"
fi
printf '%s  %s\n' \
  d8044befae095781b9a80bf1faa92edc30382d75d437476784c1bf991598a976 "$library" \
  7bc9051b3a1ec19806311dcb6aa9b9ba7ef9c22caa6f4810da55bde285fb7770 "$configuration" \
  | sha256sum --check --status
(cd "$tools" && jar --extract --file "$configuration" META-INF/desugar/d8/desugar.json)
config="$tools/META-INF/desugar/d8/desugar.json"

javac --release 17 -cp "$engine_jar" -d "$out/classes" scripts/android/AndroidSmoke.java
jar --create --file "$out/smoke-classes.jar" -C "$out/classes" .
java -cp "$compiler" com.android.tools.r8.D8 \
  --release --min-api "$min_api" --lib "$android_jar" \
  --desugared-lib "$config" \
  --desugared-lib-pg-conf-output "$out/desugar-rules.pro" \
  --output "$out/qjs4j-smoke.jar" "$engine_jar" "$out/smoke-classes.jar"

# D8 emits bytecode only. Include the segmentation resources normally packaged by the Android Gradle plugin.
dict_path=com/caoccao/qjs4j/utils/unicode/segmentation
unzip -oq "$engine_jar" "$dict_path/*.dict" "$dict_path/*.rules" -d "$out/resources"
jar --update --file "$out/qjs4j-smoke.jar" -C "$out/resources" "$dict_path"

# The configuration JAR also supplies the conversion classes used by rewritten calls.
java -cp "$compiler" com.android.tools.r8.L8 \
  --release --min-api "$min_api" --lib "$android_jar" \
  --desugared-lib "$config" --pg-conf "$out/desugar-rules.pro" \
  --output "$out/qjs4j-desugar.jar" "$library" "$configuration"

{
  printf 'source-revision=%s\nmin-api=%s\ncompile-api=%s\ndesugar-jdk-libs=2.1.5\n' \
    "${ANDROID_SOURCE_REVISION:-unrecorded}" "$min_api" "$compile_api"
  java -cp "$compiler" com.android.tools.r8.D8 --version
  sha256sum "$engine_jar" "$out/qjs4j-smoke.jar" "$out/qjs4j-desugar.jar"
} | tee "$out/build-info.txt"
