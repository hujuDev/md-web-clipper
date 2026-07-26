#!/usr/bin/env bash
set -euo pipefail

project_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
local_android_home="${project_dir}/.android-sdk"
local_java_home="${project_dir}/.tooling/jdk-21.0.12+8"

if [[ -d "${local_android_home}" ]]; then
    export ANDROID_HOME="${local_android_home}"
fi
if [[ -x "${local_java_home}/bin/javac" ]]; then
    export JAVA_HOME="${local_java_home}"
fi

if [[ ! -x "${project_dir}/gradlew" ]]; then
    echo "The Gradle wrapper is missing." >&2
    exit 1
fi
if [[ -n "${JAVA_HOME:-}" && -x "${JAVA_HOME}/bin/javac" ]]; then
    :
elif ! command -v javac >/dev/null 2>&1; then
    echo "A JDK compiler is missing. Set JAVA_HOME or run bootstrap-android.sh." >&2
    exit 1
fi

"${project_dir}/gradlew" \
    --project-dir "${project_dir}" \
    lintDebug \
    testDebugUnitTest \
    assembleDebug

install -m 0644 \
    "${project_dir}/app/build/outputs/apk/debug/app-debug.apk" \
    "${project_dir}/gecko-clipper-mvp-0.1.0-arm64-debug.apk"

echo "APK ready at ${project_dir}/gecko-clipper-mvp-0.1.0-arm64-debug.apk"
