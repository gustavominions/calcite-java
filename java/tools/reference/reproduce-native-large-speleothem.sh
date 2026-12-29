#!/usr/bin/env bash
# usage: bash reproduce-native-large-speleothem.sh <native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src,cache,tmp}
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
git -C "$repo" show "$revision:src/worldgen/caves.calx" >"$work/caves.calx"
git -C "$repo" show "$revision:src/worldgen/providers.calx" >"$work/providers.calx"
python3 - "$work" <<'PY'
from pathlib import Path
import re,sys
p=Path(sys.argv[1]);s=(p/'caves.calx').read_text();v=(p/'providers.calx').read_text()
height=re.search(r'^fn spike_height\b.*?\n\}',s,re.M|re.S).group()
between=re.search(r'^pub fn float_between\b.*?\n\}',v,re.M|re.S).group().replace('<T: RandomSource>','').replace('r: mut T','draw: f32').replace('r.next_float()','draw')
out='''module drip_fixture
import std.java.math.{pow,log}
'''+height+'\n'+between+'''
pub fn main(){
    // Existing registered large_dripstone provider samples and legal 24-bit float draws.
    let draws=[16777212,7456538,10324438,12582908,0,8388608]
    for m in 0..6{
        let radius=if m%3==0 {3} else if m%3==1 {4} else {6}
        let down_b=f64(float_between(0.0f32,0.3f32,0.9f32))
        let up_b=f64(float_between(0.0f32,0.4f32,1.0f32))
        let scale=f64(float_between(0.75f32,0.4f32,2.0f32))
        let shrink_draw=f32.nearest(draws[usize.wrap(m)])*0.000000059604644775390625f32
        var next_count=0
        println("case|{m}|{radius}")
        for side in 0..2{
            let blunt=if side==0 {down_b} else {up_b}
            for dx in -radius..radius+1{
                for dz in -radius..radius+1{
                    let d2=dx*dx+dz*dz
                    let current=f32.nearest(f64(f32.nearest(d2)).sqrt())
                    if current>f32.nearest(radius){continue}
                    let before=i32.saturate(spike_height(f64(current),f64(radius),scale,blunt))
                    let after=if before>0{
                        next_count+=2
                        i32.saturate(f32.nearest(before)*float_between(shrink_draw,0.8f32,1.0f32))
                    }else{0}
                    println("{side},{dx},{dz},{before},{after}")
                }
            }
        }
        println("draws|{next_count}")
    }
    // All practical heights and the most sensitive threshold-adjacent raw draws.
    for h in 1..201{
        for n in draws{
            let draw=f32.nearest(n)*0.000000059604644775390625f32
            let scale=float_between(draw,0.8f32,1.0f32)
            let result=i32.saturate(f32.nearest(h)*scale)
            println("{h},{n},{scale.to_bits()},{result}")
        }
    }
}
'''
(p/'src/drip_fixture.calx').write_text(out)
PY
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build src/drip_fixture.calx -o fixture >&2
./fixture
