#!/bin/sh
set -eu
printf '%s\n' \
  'bf6a93a770a2ba715526b30b398a7dbc023a04d8d5fc492dafe30e4ddada3877  src/world/ticks.calx' \
  '84d15cd7b90eead3823974480571bfd9102569bc5c8ef062b07bae92f728775a  src/storage/chunk.calx' \
  | sha256sum -c >&2
tmp=$(mktemp)
trap 'rm -f "$tmp"' EXIT HUP INT TERM
"$1" run --stdin src/test/native_tick_slot_fixture.calx < java/tools/reference/native_tick_slot_fixture.calx > "$tmp"
gzip -n < "$tmp"
