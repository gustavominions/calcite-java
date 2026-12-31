#!/bin/sh
# Run from the pinned native source tree.
set -eu
printf '%s\n' \
  '8e2a95a473631d042e2285ea111f96305e55ff3fe8b86973633cdec789841196  src/world/light.calx' \
  '3e29035eedf6b9950e981e9d87b1231a2fc87b458d7b2746c3e9322876d7de44  src/world/chunk.calx' \
  | sha256sum -c >&2
"$1" run --stdin src/test/native_sky_source_mask.calx < java/tools/reference/native_sky_source_mask_fixture.calx
