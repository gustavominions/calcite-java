#!/bin/sh
set -eu
printf '%s\n' \
  '19bc818d8dad5991dd521ae03a89eb3156514cffc24d0bfb625dbedec8c9cdfb  src/world/poi.calx' \
  '0ddf003aaa85970bb2cf4067efa3e1945246a9fe55582dc904d53ab36c9e9e22  src/storage/poi.calx' \
  '3e29035eedf6b9950e981e9d87b1231a2fc87b458d7b2746c3e9322876d7de44  src/world/chunk.calx' \
  '793c342a77d3de6efb7cac105940708d49793ba060add56a04b4cd08bdb356ec  src/worldgen/facts.calx' \
  'bbcb6ad56e5291cc45cc99fd786047565ba4e66a43b7b4210adf95b9f5c85888  src/world/entity_facts.calx' \
  '9fe92b9319be1c30b3ab9f1ac1570c4397e1d607a7aa2df4004f2e679671de43  src/world/block_facts.calx' \
  | sha256sum -c >&2
tmp=$(mktemp)
trap 'rm -f "$tmp"' EXIT HUP INT TERM
"$1" run --stdin src/test/native_stock_poi_scan.calx < java/tools/reference/native_stock_poi_scan_fixture.calx > "$tmp"
gzip -n < "$tmp"
