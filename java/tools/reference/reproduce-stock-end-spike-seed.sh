#!/usr/bin/env bash
# Usage: bash reproduce-stock-end-spike-seed.sh <native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
rev=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
if ! git -C "$repo" cat-file -e "$rev^{commit}" 2>/dev/null; then rev=HEAD; fi
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src/random,src/java,src/worldgen,cache,tmp}
for row in \
  'src/random/source.calx f166d18ecc8dd870989c4621b36e710b85d4f76a' \
  'src/random/legacy.calx 955a36745df75a7a739bd9e67b7c15d5ac3dbea6' \
  'src/java/text.calx 2c0c02702724d8e5c98379453c9adc08fb4be1e4'
do
  read -r path sha <<< "$row"
  [[ "$(git -C "$repo" rev-parse "$rev:$path")" == "$sha" ]]
  git -C "$repo" show "$rev:$path" > "$work/$path"
done
path=src/worldgen/end.calx
[[ "$(git -C "$repo" rev-parse "$rev:$path")" == e7b0cbe79454cae7353750555de992eb4b535f40 ]]
git -C "$repo" show "$rev:$path" > "$work/end-source.calx"
python3 - "$work" <<'PY'
import sys
from pathlib import Path
work=Path(sys.argv[1])
source=(work/'end-source.calx').read_text()
def fragment(start,end):
    return source[source.index(start):source.index(end)]
(work/'src/worldgen/end.calx').write_text(
    'module worldgen.end\nimport random.legacy.{LegacyRandom}\n'
    'import std.java.math.{cos, sin}\n'+fragment('const PI:', '/// An `end_spike`')+
    fragment('pub fn level_spikes(', '/// `EndSpikeFeature.place`'))
PY
cat > "$work/src/fixture.calx" <<'CALX'
module fixture
import worldgen.end.{level_spikes,spike_tops}
pub fn main() {
    for seed in [5i64,12i64,77i64,0i64,-1i64,-42i64,9223372036854775807i64,-9223372036854775807i64-1i64] {
        let spikes=level_spikes(seed)
        let tops=spike_tops(seed)
        for i in 0usize..spikes.len() {
            let s=spikes[i]
            let (x,z,r)=tops[i]
            println("{seed}|{i}|{s.x}|{s.z}|{s.radius}|{s.height}|{if s.guarded {1} else {0}}|{x}|{z}|{r}")
        }
    }
}
CALX
cd "$work"
export CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp" CALX_JOBS=1
"$compiler" build src/fixture.calx -o fixture >&2
./fixture
