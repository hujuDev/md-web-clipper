#!/usr/bin/env bash
set -euo pipefail

project_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
package="dev.huju.geckoclipper"
serial=""
apk=""
wait_seconds=35

usage() {
    cat <<'EOF'
Usage: ./scripts/smoke-adb.sh --serial SERIAL --apk APK [--adb ADB] [--wait-seconds N]

Installs the debug APK, then verifies plain launch, a cold URL share, and a
second URL share delivered to the same activity after it was backgrounded.
Logs are saved under diagnostics/.
EOF
}

if [[ -n "${ADB:-}" ]]; then
    adb="${ADB}"
elif [[ -x "${project_dir}/.android-sdk/platform-tools/adb" ]]; then
    adb="${project_dir}/.android-sdk/platform-tools/adb"
elif [[ -n "${ANDROID_HOME:-}" && -x "${ANDROID_HOME}/platform-tools/adb" ]]; then
    adb="${ANDROID_HOME}/platform-tools/adb"
elif command -v adb >/dev/null 2>&1; then
    adb="$(command -v adb)"
else
    adb=""
fi

while [[ "$#" -gt 0 ]]; do
    case "$1" in
        --serial)
            serial="${2:-}"
            shift 2
            ;;
        --apk)
            apk="${2:-}"
            shift 2
            ;;
        --adb)
            adb="${2:-}"
            shift 2
            ;;
        --wait-seconds)
            wait_seconds="${2:-}"
            shift 2
            ;;
        --help|-h)
            usage
            exit 0
            ;;
        *)
            echo "Unknown argument: $1" >&2
            usage >&2
            exit 2
            ;;
    esac
done

if [[ -z "${serial}" || -z "${apk}" || -z "${adb}" ]]; then
    usage >&2
    exit 2
fi
if [[ ! -x "${adb}" ]]; then
    echo "ADB is not executable: ${adb}" >&2
    exit 2
fi
if [[ ! -f "${apk}" ]]; then
    echo "APK does not exist: ${apk}" >&2
    exit 2
fi
if [[ ! "${wait_seconds}" =~ ^[1-9][0-9]*$ ]]; then
    echo "--wait-seconds must be a positive integer." >&2
    exit 2
fi

diagnostics_dir="${project_dir}/diagnostics"
safe_serial="${serial//[^A-Za-z0-9_.-]/_}"
mkdir -p "${diagnostics_dir}"

capture_device_info() {
    local destination="${diagnostics_dir}/${safe_serial}-device-info.txt"
    {
        printf 'captured_at=%s\n' "$(date --iso-8601=seconds)"
        printf 'serial=%s\n' "${serial}"
        printf 'android_release='
        "${adb}" -s "${serial}" shell getprop ro.build.version.release
        printf 'android_sdk='
        "${adb}" -s "${serial}" shell getprop ro.build.version.sdk
        printf 'manufacturer='
        "${adb}" -s "${serial}" shell getprop ro.product.manufacturer
        printf 'model='
        "${adb}" -s "${serial}" shell getprop ro.product.model
        printf 'abis='
        "${adb}" -s "${serial}" shell getprop ro.product.cpu.abilist
    } >"${destination}"
}

start_activity() {
    local name="$1"
    shift
    local start_log="${diagnostics_dir}/${safe_serial}-${name}-start.txt"

    if ! timeout 30 "${adb}" -s "${serial}" shell am start "$@" >"${start_log}"; then
        echo "${name}: Android did not complete the activity-start command." >&2
        exit 1
    fi
}

verify_scenario() {
    local name="$1"
    local required_status="$2"
    local expected_pid="${3:-}"
    local crash_log="${diagnostics_dir}/${safe_serial}-${name}-crash.txt"
    local full_log="${diagnostics_dir}/${safe_serial}-${name}-full.txt"

    sleep "${wait_seconds}"
    "${adb}" -s "${serial}" logcat -b crash -d -v threadtime >"${crash_log}"
    "${adb}" -s "${serial}" logcat -d -t 4000 -v threadtime >"${full_log}"

    local pid
    pid="$("${adb}" -s "${serial}" shell pidof -s "${package}" | tr -d '\r')"
    if [[ -z "${pid}" ]]; then
        echo "${name}: ${package} is not running after ${wait_seconds}s." >&2
        exit 1
    fi
    if [[ -n "${expected_pid}" && "${pid}" != "${expected_pid}" ]]; then
        echo "${name}: expected main PID ${expected_pid}, got ${pid}." >&2
        exit 1
    fi
    if [[ -s "${crash_log}" ]]; then
        echo "${name}: Android crash buffer is not empty: ${crash_log}" >&2
        exit 1
    fi
    if grep -Eq \
        "FATAL EXCEPTION|Fatal signal|ANR in ${package}|Process ${package} \\(pid" \
        "${full_log}"; then
        echo "${name}: app failure signature found in ${full_log}" >&2
        exit 1
    fi
    if grep -Eq \
        "Bundled extension installation failed|Clipper install failed" \
        "${full_log}"; then
        echo "${name}: bundled extension failed in ${full_log}" >&2
        exit 1
    fi
    if [[ -n "${required_status}" ]] &&
        ! grep -Fq "MarkdownClipper: ${required_status}" "${full_log}"; then
        echo "${name}: missing status '${required_status}' in ${full_log}" >&2
        exit 1
    fi

    printf '%s: PASS (pid=%s)\n' "${name}" "${pid}"
    scenario_pid="${pid}"
}

"${adb}" -s "${serial}" get-state >/dev/null
"${adb}" -s "${serial}" install -r "${apk}"
capture_device_info

"${adb}" -s "${serial}" logcat -c
"${adb}" -s "${serial}" shell am force-stop "${package}"
start_activity "plain-launch" -W \
    -n "${package}/.MainActivity"
scenario_pid=""
verify_scenario "plain-launch" "Clipper ready"

"${adb}" -s "${serial}" logcat -c
"${adb}" -s "${serial}" shell am force-stop "${package}"
start_activity "cold-share" -W \
    -a android.intent.action.SEND \
    -t text/plain \
    --es android.intent.extra.TEXT "https://example.com/" \
    -n "${package}/.MainActivity"
verify_scenario "cold-share" "Clipper open"
share_pid="${scenario_pid}"

"${adb}" -s "${serial}" shell input keyevent KEYCODE_HOME
sleep 2
"${adb}" -s "${serial}" logcat -c
start_activity "background-hot-share" \
    -a android.intent.action.SEND \
    -t text/plain \
    --es android.intent.extra.TEXT "https://example.org/" \
    -n "${package}/.MainActivity"
verify_scenario "background-hot-share" "Clipper open" "${share_pid}"

printf 'ADB smoke suite passed on %s. Diagnostics: %s\n' \
    "${serial}" \
    "${diagnostics_dir}"
