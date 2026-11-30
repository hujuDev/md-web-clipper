#!/usr/bin/env bash
set -euo pipefail

project_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
local_android_home="${project_dir}/.android-sdk"
local_java_home="${project_dir}/.tooling/jdk-21.0.12+8"

# An SDK and JDK from the environment (Android Studio, ANDROID_HOME,
# local.properties) win; the project-local ones from bootstrap-android.sh are
# the fallback.
if [[ -z "${ANDROID_HOME:-}" && -z "${ANDROID_SDK_ROOT:-}" &&
    ! -f "${project_dir}/local.properties" && -d "${local_android_home}" ]]; then
    export ANDROID_HOME="${local_android_home}"
fi
if [[ -z "${JAVA_HOME:-}" && -x "${local_java_home}/bin/javac" ]]; then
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

extension_content="${project_dir}/app/src/main/assets/extensions/md-clip/content.js"
if [[ ! -f "${extension_content}" ]] ||
    ! grep -F "ReliableDefuddle" "${extension_content}" >/dev/null; then
    echo "Bundled WebExtension is stale. Run ./scripts/prepare-extension.sh first." >&2
    exit 1
fi

"${project_dir}/gradlew" \
    --project-dir "${project_dir}" \
    lintDebug \
    testDebugUnitTest \
    assembleDebug

version_name="$(
    sed -nE 's/^[[:space:]]*versionName = "([^"]+)"/\1/p' \
        "${project_dir}/app/build.gradle.kts" |
        head -n 1
)"

if [[ -z "${version_name}" ]]; then
    echo "Could not determine versionName from app/build.gradle.kts." >&2
    exit 1
fi

apk_dir="${project_dir}/app/build/outputs/apk/debug"
arm64_apk="${apk_dir}/md-clip-${version_name}-arm64-v8a-debug.apk"
x86_64_apk="${apk_dir}/md-clip-${version_name}-x86_64-debug.apk"

for apk in "${arm64_apk}" "${x86_64_apk}"; do
    if ! unzip -t \
        "${apk}" \
        'assets/extensions/md-clip/_locales/en/messages.json' \
        >/dev/null; then
        echo "Bundled WebExtension locale is missing from ${apk}" >&2
        exit 1
    fi
    if ! unzip -p \
        "${apk}" \
        'assets/extensions/md-clip/content.js' |
        grep -F "ReliableDefuddle" >/dev/null; then
        echo "Reliable title extraction is missing from ${apk}" >&2
        exit 1
    fi
done

install -m 0644 \
    "${arm64_apk}" \
    "${project_dir}/md-clip-${version_name}-arm64-debug.apk"
install -m 0644 \
    "${x86_64_apk}" \
    "${project_dir}/md-clip-${version_name}-x86_64-debug.apk"

printf 'APKs ready:\n  %s\n  %s\n' \
    "${project_dir}/md-clip-${version_name}-arm64-debug.apk" \
    "${project_dir}/md-clip-${version_name}-x86_64-debug.apk"
