#!/usr/bin/env bash
# usage: bash reproduce-native-aquifer-nearest.sh <native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src,cache,tmp}
git -C "$repo" show 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0:src/worldgen/terrain_fast.calx > "$work/terrain_fast.calx"
python3 - "$work" <<'PY'
from pathlib import Path
import sys
p=Path(sys.argv[1]);s=(p/'terrain_fast.calx').read_text()
core=s[s.index('@inline\npub unsafe fn aquifer_nearest12'):s.index('pub unsafe fn classify_tile_density')]
source='''module aquifer_nearest_fixture
'''+core+'''
pub fn main(){
    for i in 0..65536{
        let y=i%401-80
        var near_y:[i32;12]=[0;12]
        var xz:[i32;12]=[0;12]
        var d:[i32;12]=[0;12]
        for j in 0..12{
            let dx=(i*17+j*7)%45-22
            let dz=(i*37+j*13)%45-22
            near_y[usize.wrap(j)]=if i%4==0{y} else {y+(i*11+j*5)%37-18}
            xz[usize.wrap(j)]=if i%8==0{25} else {dx*dx+dz*dz}
        }
        let pair=unsafe{aquifer_nearest12(near_y.as_ptr(),xz.as_ptr(),y,d.as_mut_ptr())}
        let k1=i32.wrap(pair)
        let k2=i32.wrap(pair>>32)
        let k3=unsafe{aquifer_next12(d.as_ptr(),k2)}
        let k4=unsafe{aquifer_next12(d.as_ptr(),k3)}
        println("{k1}|{k2}|{k3}|{k4}")
    }
}
'''
(p/'src/aquifer_nearest_fixture.calx').write_text(source)
PY
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build src/aquifer_nearest_fixture.calx -o fixture >&2
./fixture
