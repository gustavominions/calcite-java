#!/usr/bin/env bash
# usage: bash reproduce-structure-chunk-bits.sh <native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src,cache,tmp}
git -C "$repo" show 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0:src/worldgen/references.calx > "$work/references.calx"
python3 - "$work" <<'PY'
from pathlib import Path
import sys
p=Path(sys.argv[1]);s=(p/'references.calx').read_text()
source='''module structure_chunk_bits_fixture
'''+s[s.index('pub fn chunk_key'):s.index('/// A chunk\'s references to one structure')]+'''
pub fn main(){
    var a=StartsCame()
    for i in 0..100000{
        let x=i*73%257-128
        let z=(i*97+i/7)%257-128
        let k=chunk_key(x,z)
        if i%5<3{a.alone.insert(k)}
        else{a.alone.remove(k)}
        if i%13==0{a.made.insert(chunk_key(x/2,z/2))}
        if i%37==0{a.made.remove(chunk_key(x/2,z/2))}
        let px=x+(i%9)-4
        let pz=z+(i%11)-5
        let b0=if a.alone.contains(chunk_key(px,pz)){1}else{0}
        let b1=if a.made.any_in_box(px-3,px+7,pz-2,pz+5){2}else{0}
        let b2=if a.contains(px,pz){4}else{0}
        let b3=if a.alone.contains(k){8}else{0}
        println("{b0+b1+b2+b3}")
    }
}
'''
(p/'src/structure_chunk_bits_fixture.calx').write_text(source)
PY
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build src/structure_chunk_bits_fixture.calx -o fixture >&2
./fixture
