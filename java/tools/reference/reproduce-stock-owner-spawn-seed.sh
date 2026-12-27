#!/usr/bin/env bash
# Usage: bash reproduce-stock-owner-spawn-seed.sh <native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
rev=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
if ! git -C "$repo" cat-file -e "$rev^{commit}" 2>/dev/null; then rev=HEAD; fi
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src/random,src/java,cache,tmp}
for row in \
  'src/random/source.calx f166d18ecc8dd870989c4621b36e710b85d4f76a' \
  'src/random/legacy.calx 955a36745df75a7a739bd9e67b7c15d5ac3dbea6' \
  'src/random/worldgen.calx c7befc948b80178dfb2fbe3080e3309351d654c4' \
  'src/java/text.calx 2c0c02702724d8e5c98379453c9adc08fb4be1e4'
do
  read -r path sha <<< "$row"
  [[ "$(git -C "$repo" rev-parse "$rev:$path")" == "$sha" ]]
  git -C "$repo" show "$rev:$path" > "$work/$path"
done
cat > "$work/src/stock_owner_spawn_seed.calx" <<'CALX'
module stock_owner_spawn_seed
import random.legacy.{LegacyRandom}
import random.worldgen.{WorldgenRandom}
pub fn main() {
    for seed in [5i64,12i64,20261207i64,-42i64] {
        for x in -4..4 {
            for z in -4..4 {
                // Network's spawn_original_mobs seed and first stock pack draw.
                var r = WorldgenRandom.new(LegacyRandom.new(0))
                let decoration = r.set_decoration_seed(seed,x*16,z*16)
                let draw = r.next_float()
                println("{seed}|{x}|{z}|{decoration}|{draw.to_bits()}|{if draw>=0.1f32 {1} else {0}}")
            }
        }
    }
}
CALX
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp" CALX_JOBS=1
"$compiler" build src/stock_owner_spawn_seed.calx -o fixture >&2
./fixture
