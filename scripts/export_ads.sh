#!/bin/bash
# Copyright 2026 Felix Knauff
# SPDX-License-Identifier: Apache-2.0
# S3-01m: copies SemaPod's database from the connected phone (debug build, run-as), exports the ad corpus into
# testdata/ads-local/ (git-ignored) and deletes the copy again. See scripts/export_ads.py.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
for f in semapod.db semapod.db-wal semapod.db-shm; do
  adb exec-out run-as app.semapod cat "databases/$f" > "$tmp/$f" 2>/dev/null || rm -f "$tmp/$f"
done
[ -s "$tmp/semapod.db" ] || { echo "no database copied (phone connected? debug build installed?)" >&2; exit 1; }
python3 -I "$here/export_ads.py" "$tmp/semapod.db" "${1:-$here/../testdata/ads-local}"
