#!/usr/bin/env bash
set -euo pipefail

project_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
adb="${project_dir}/.android-sdk/platform-tools/adb"
diagnostics_dir="${project_dir}/diagnostics"
crash_log="${diagnostics_dir}/gecko-clipper-crash-log.txt"
device_info="${diagnostics_dir}/device-info.txt"

if [[ ! -x "${adb}" ]]; then
    echo "ADB is missing. Run ./scripts/bootstrap-android.sh first." >&2
    exit 1
fi

device_count="$(
    "${adb}" devices |
        awk 'NR > 1 && $2 == "device" { count++ } END { print count + 0 }'
)"
if [[ "${device_count}" -ne 1 ]]; then
    echo "Expected exactly one authorized Android device; found ${device_count}." >&2
    echo "Connect with USB or Android Wireless debugging, then rerun." >&2
    "${adb}" devices -l
    exit 1
fi

mkdir -p "${diagnostics_dir}"
{
    printf 'captured_at=%s\n' "$(date --iso-8601=seconds)"
    printf 'android_release='
    "${adb}" shell getprop ro.build.version.release
    printf 'android_sdk='
    "${adb}" shell getprop ro.build.version.sdk
    printf 'device='
    "${adb}" shell getprop ro.product.manufacturer
    printf 'model='
    "${adb}" shell getprop ro.product.model
    printf 'abis='
    "${adb}" shell getprop ro.product.cpu.abilist
} >"${device_info}"

"${adb}" logcat -b crash -c

printf '\n>>> Open Gecko Clipper exactly as before and wait for it to crash.\n'
read -r -p "    Press Enter after the crash: " _

"${adb}" logcat -b crash -d -v threadtime >"${crash_log}"

if [[ ! -s "${crash_log}" ]]; then
    echo "Android's crash buffer was empty; no crash trace was captured." >&2
    exit 1
fi

printf '\nCaptured:\n  %s\n  %s\n' "${crash_log}" "${device_info}"
