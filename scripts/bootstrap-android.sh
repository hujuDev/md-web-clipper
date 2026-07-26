#!/usr/bin/env bash
set -euo pipefail

project_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
tooling_dir="${project_dir}/.tooling"
sdk_dir="${project_dir}/.android-sdk"
command_tools_version="15859902"
command_tools_sha256="4e4c464f145a7512b57d088ac6c278c03c9eea610886b35a5e0804e74eedf583"
gradle_version="9.4.1"
gradle_sha256="2ab2958f2a1e51120c326cad6f385153bb11ee93b3c216c5fccebfdfbb7ec6cb"
jdk_version="21.0.12+8"
jdk_archive_version="21.0.12_8"
jdk_sha256="e4446ff06a276155697597cc0f1b15da004ff083f4964a35271ecee567177370"

download_verified() {
    local url="$1"
    local destination="$2"
    local expected_sha256="$3"

    if [[ -f "${destination}" ]] &&
        echo "${expected_sha256}  ${destination}" | sha256sum --check --status; then
        return
    fi

    curl --fail --location --show-error --progress-bar \
        "${url}" \
        --output "${destination}"
    echo "${expected_sha256}  ${destination}" | sha256sum --check
}

mkdir -p "${tooling_dir}" "${sdk_dir}"

jdk_dir="${tooling_dir}/jdk-${jdk_version}"
if [[ ! -x "${jdk_dir}/bin/javac" ]]; then
    jdk_archive="${tooling_dir}/OpenJDK21U-jdk_x64_linux_hotspot_${jdk_archive_version}.tar.gz"
    download_verified \
        "https://github.com/adoptium/temurin21-binaries/releases/download/jdk-${jdk_version/+/%2B}/OpenJDK21U-jdk_x64_linux_hotspot_${jdk_archive_version}.tar.gz" \
        "${jdk_archive}" \
        "${jdk_sha256}"
    tar -xzf "${jdk_archive}" -C "${tooling_dir}"
fi
export JAVA_HOME="${jdk_dir}"

sdkmanager="${sdk_dir}/cmdline-tools/latest/bin/sdkmanager"
if [[ ! -x "${sdkmanager}" ]]; then
    command_tools_zip="${tooling_dir}/commandlinetools-linux-${command_tools_version}_latest.zip"
    command_tools_extract="${tooling_dir}/command-line-tools-${command_tools_version}"
    download_verified \
        "https://dl.google.com/android/repository/commandlinetools-linux-${command_tools_version}_latest.zip" \
        "${command_tools_zip}" \
        "${command_tools_sha256}"
    mkdir -p "${command_tools_extract}" "${sdk_dir}/cmdline-tools/latest"
    unzip -q -o "${command_tools_zip}" -d "${command_tools_extract}"
    cp -R "${command_tools_extract}/cmdline-tools/." "${sdk_dir}/cmdline-tools/latest/"
fi

yes | "${sdkmanager}" --sdk_root="${sdk_dir}" --licenses >/dev/null || {
    status="${PIPESTATUS[1]}"
    if [[ "${status}" -ne 0 ]]; then
        exit "${status}"
    fi
}

"${sdkmanager}" \
    --sdk_root="${sdk_dir}" \
    "build-tools;36.0.0" \
    "platform-tools" \
    "platforms;android-36"

if [[ ! -x "${project_dir}/gradlew" ]]; then
    gradle_zip="${tooling_dir}/gradle-${gradle_version}-bin.zip"
    gradle_dir="${tooling_dir}/gradle-${gradle_version}"
    download_verified \
        "https://services.gradle.org/distributions/gradle-${gradle_version}-bin.zip" \
        "${gradle_zip}" \
        "${gradle_sha256}"
    unzip -q -o "${gradle_zip}" -d "${tooling_dir}"
    "${gradle_dir}/bin/gradle" \
        --project-dir "${project_dir}" \
        wrapper \
        --gradle-version "${gradle_version}" \
        --distribution-type bin
fi

echo "Android toolchain ready at ${sdk_dir}"
