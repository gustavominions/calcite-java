#!/bin/sh
set -eu
printf '%s\n' \
  '90b9d9dbd6a1633e4a9e0931495187acb433e0e9f15bc0a03f33fb54ef6ab0a6  src/world/maps.calx' \
  '3e29035eedf6b9950e981e9d87b1231a2fc87b458d7b2746c3e9322876d7de44  src/world/chunk.calx' \
  '793c342a77d3de6efb7cac105940708d49793ba060add56a04b4cd08bdb356ec  src/worldgen/facts.calx' \
  '7142a7c47e3a8f4dbca26ec2bb8c3703d7b33471112a55f715e0e2fec47dd738  src/worldgen/access.calx' \
  '4ec40cac1ea42c6744cf49b977e43376b34af87382b762902ba7816386f85ef8  src/world/block_level.calx' \
  '9fe92b9319be1c30b3ab9f1ac1570c4397e1d607a7aa2df4004f2e679671de43  src/world/block_facts.calx' \
  'bbcb6ad56e5291cc45cc99fd786047565ba4e66a43b7b4210adf95b9f5c85888  src/world/entity_facts.calx' \
  | sha256sum -c >&2
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT HUP INT TERM
python3 java/tools/reference/build-stock-map-sample-fixture.py . "$tmp/fixture.calx"
"$1" run --stdin src/test/stock_map_sample.calx < "$tmp/fixture.calx" > "$tmp/receipt.tsv"
gzip -n < "$tmp/receipt.tsv"
