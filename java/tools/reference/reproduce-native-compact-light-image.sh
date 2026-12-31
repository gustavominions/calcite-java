#!/bin/sh
set -eu
printf '%s\n' \
  '8e2a95a473631d042e2285ea111f96305e55ff3fe8b86973633cdec789841196  src/world/light.calx' \
  'f68171fa2b6f0a7522d7b92484a6e2f94b3027f956f4a0bc50d332d8d11cb366  src/protocol/play.calx' \
  | sha256sum -c >&2
tmp=$(mktemp)
trap 'rm -f "$tmp"' EXIT HUP INT TERM
"$1" run --stdin src/test/native_compact_light_image.calx < java/tools/reference/native_compact_light_image_fixture.calx > "$tmp"
gzip -n < "$tmp"
