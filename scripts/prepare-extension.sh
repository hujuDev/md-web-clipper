#!/usr/bin/env bash
set -euo pipefail

project_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
upstream_dir="${project_dir}/upstream/obsidian-clipper"

if [[ ! -f "${upstream_dir}/package-lock.json" ]]; then
    echo "Missing pinned upstream checkout at ${upstream_dir}" >&2
    exit 1
fi

cd "${upstream_dir}"
npm ci --no-audit --no-fund
node --test "${project_dir}/extension/reliable-defuddle.test.mjs"
./node_modules/.bin/webpack \
    --config "${project_dir}/scripts/webpack.firefox.mvp.cjs" \
    --env BROWSER=firefox \
    --mode production
node "${project_dir}/scripts/rebrand-extension.mjs"
