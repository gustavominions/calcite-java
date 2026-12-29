#!/usr/bin/env bash
# usage: bash reproduce-stock-beard-support.sh <native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src,cache,tmp}
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
git -C "$repo" show "$revision:src/worldgen/beardifier.calx" > "$work/beard.calx"
git -C "$repo" show "$revision:src/math/mth.calx" > "$work/mth.calx"
python3 - "$work" <<'PY'
import re,sys
from pathlib import Path
p=Path(sys.argv[1]);s=(p/'beard.calx').read_text()
core=s[s.index('/// `TerrainAdjustment`'):s.index('    /// Bounds of what it gives')]
inv=re.search(r'^pub fn fast_inv_sqrt\b.*?\n\}',(p/'mth.calx').read_text(),re.M|re.S).group()
source='''module beard_support_fixture
import std.java.math.{pow}
'''+inv+'\n'+core+'''
}
pub fn main(){
    let kernel=beard_kernel()
    let box=Extent{min_x:-2,min_y:-16,min_z:-2,max_x:2,max_y:-12,max_z:2}
    for mode in 0..8{
        var g=Gathered.new()
        if mode==0{g.add_rigid(box,1,64)}
        if mode==1{g.add_rigid(box,2,64)}
        if mode==2{g.add_rigid(box,3,-48)}
        if mode==3{g.add_rigid(box,3,64)}
        if mode==4{g.add_rigid(box,4,64)}
        if mode==5{g.add_junction(4,70,6)}
        if mode==6{
            g.add_rigid(box,1,64)
            g.add_rigid(box,2,64)
            g.add_rigid(box,3,-48)
            g.add_rigid(box,4,0)
            g.add_junction(4,70,6)
        }
        if mode==7{g.add_rigid(box,0,64)}
        if let b=g.finish(kernel.copy()){
            let a=b.affected
            println("{mode}|{a.min_x},{a.min_y},{a.min_z},{a.max_x},{a.max_y},{a.max_z}")
            for xi in 0..25{
                for yi in 0..101{
                    for zi in 0..25{
                        let v=b.sample(xi*2-16,yi*2-96,zi*2-16)
                        println("{v.to_bits()}")
                    }
                }
            }
            if mode==5{
                for x in -8..16{
                    for y in 58..82{
                        for z in -6..18{
                            println("{b.sample(x,y,z).to_bits()}")
                        }
                    }
                }
            }
        }else{
            println("{mode}|none")
        }
    }
}
'''
(p/'src/beard_support_fixture.calx').write_text(source)
PY
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build src/beard_support_fixture.calx -o fixture >&2
./fixture
