#!/bin/bash
# Copyright 2026 Felix Knauff
# SPDX-License-Identifier: Apache-2.0
# S5-40 (ADR-026): writes the public copy of the last commit into an empty directory, without the files that
# .gitattributes marks export-ignore. Stops when something private is left in it. Publishes nothing.
#
# Usage: scripts/public_copy.sh <new directory>
# Private words, one per line (names of shows, devices), go into testdata/ads-local/private-words.txt, which Git ignores.
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
out="${1:?usage: public_copy.sh <new directory>}"
[ ! -e "$out" ] || { echo "$out exists already" >&2; exit 1; }
[ -z "$(git -C "$root" status --porcelain)" ] || { echo "commit first: only committed files are copied" >&2; exit 1; }
mkdir -p "$out"
git -C "$root" archive HEAD | tar -x -C "$out"

found=0
report() { # <what> <grep arguments…>
  local what="$1"; shift
  local hits
  if hits="$(cd "$out" && grep -rIl "$@" . )"; then
    echo "Private, $what:" >&2
    echo "$hits" | sed 's/^/  /' >&2
    found=1
  fi
}
report "a home directory" -E '/(Users|home)/[a-z][a-z0-9_-]+/'
report "a local address" -E '(^|[^0-9.])(192\.168|10\.[0-9]+)\.[0-9]+\.[0-9]+'
report "a mail address" -E '[A-Za-z0-9._%+-]+@(gmail|googlemail|gmx|web|icloud|outlook)\.[a-z]+'
words="$root/testdata/ads-local/private-words.txt"
if [ -s "$words" ]; then report "a word from private-words.txt" -iwF -f "$words"; else echo "no private-words.txt: names not checked" >&2; fi
# Binaries carry the paths of the machine that built them.
if (cd "$out" && grep -rlaE "$HOME/" --include='*.so' . ); then echo "Private, this home directory in a binary" >&2; found=1; fi
for f in secrets.properties local.properties apikey.txt; do [ ! -e "$out/$f" ] || { echo "Private: $f" >&2; found=1; }; done
[ "$found" = 0 ] || { echo "Not fit to publish: $out" >&2; exit 1; }
echo "Public copy in $out: $(find "$out" -type f | wc -l | tr -d ' ') files, nothing private found"
