#!/bin/sh
set -eu
printf '%s\n' \
  '3e29035eedf6b9950e981e9d87b1231a2fc87b458d7b2746c3e9322876d7de44  src/world/chunk.calx' \
  '0e2530fad124f70c18b9a29501638f025b3d8923d6239a3bcbb69daa27787f7f  src/world/block_palette.calx' \
  '9d18bdff38c6e654d250a72778db5d543f8da23d07707484b095dbccfecb84d6  src/world/biome_palette.calx' \
  | sha256sum -c >&2
tmp=$(mktemp)
trap 'rm -f "$tmp"' EXIT HUP INT TERM
"$1" run --stdin src/test/native_section_append_fixture.calx < java/tools/reference/native_section_append_fixture.calx > "$tmp"
gzip -n < "$tmp"
