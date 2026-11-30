#!/usr/bin/env bash
set -euo pipefail

project_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
upstream_dir="${project_dir}/upstream/obsidian-clipper"

if [[ ! -f "${upstream_dir}/package-lock.json" ]]; then
    echo "Missing pinned upstream checkout at ${upstream_dir}" >&2
    exit 1
fi

cd "${upstream_dir}"
# The pinned upstream lockfile disagrees with its package.json (@emnapi/*), so
# `npm ci` would refuse it. Install exactly from our corrected copy, then put
# upstream's file back so the submodule stays untouched.
trap 'git -C "${upstream_dir}" checkout --quiet -- package-lock.json' EXIT
cp "${project_dir}/extension/upstream-package-lock.json" package-lock.json
npm ci --no-audit --no-fund
node --test "${project_dir}/extension/reliable-defuddle.test.mjs"
./node_modules/.bin/webpack \
    --config "${project_dir}/scripts/webpack.firefox.mvp.cjs" \
    --env BROWSER=firefox \
    --mode production
node "${project_dir}/scripts/rebrand-extension.mjs"
