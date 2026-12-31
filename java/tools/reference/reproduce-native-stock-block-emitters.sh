#!/bin/sh
# Run from the pinned native source tree; gzip output is deterministic.
set -eu
printf '%s\n' \
  '8e2a95a473631d042e2285ea111f96305e55ff3fe8b86973633cdec789841196  src/world/light.calx' \
  '3e29035eedf6b9950e981e9d87b1231a2fc87b458d7b2746c3e9322876d7de44  src/world/chunk.calx' \
  '0e2530fad124f70c18b9a29501638f025b3d8923d6239a3bcbb69daa27787f7f  src/world/block_palette.calx' \
  | sha256sum -c >&2
tmp=$(mktemp)
trap 'rm -f "$tmp"' EXIT HUP INT TERM
"$1" run --stdin src/test/native_stock_block_emitters.calx < java/tools/reference/native_stock_block_emitters_fixture.calx > "$tmp"
gzip -n < "$tmp"
