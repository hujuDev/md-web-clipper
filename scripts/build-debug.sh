#!/usr/bin/env bash
set -euo pipefail

project_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
export ANDROID_HOME="${project_dir}/.android-sdk"
export JAVA_HOME="${project_dir}/.tooling/jdk-21.0.12+8"

if [[ ! -x "${project_dir}/gradlew" || ! -x "${JAVA_HOME}/bin/javac" ]]; then
    echo "Run ./scripts/bootstrap-android.sh first." >&2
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
