#!/usr/bin/env bash
# usage: bash reproduce-native-tree-shape.sh <native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src,cache,tmp}
git -C "$repo" show 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0:src/worldgen/shapes.calx > "$work/shapes.calx"
python3 - "$work" <<'PY'
from pathlib import Path
import re,sys
p=Path(sys.argv[1]);s=(p/'shapes.calx').read_text()
core=s[s.index('pub struct Shape {'):s.index('/// `StructureTemplate.updateShapeAtEdge`')]
edge=re.search(r'^pub fn update_edges\b.*?\n\}',s,re.M|re.S).group()
line=re.search(r'^fn update_line\b.*?\n\}',s,re.M|re.S).group()
edge=edge.replace('e: Env, r: mut Region, ','').replace(' ! Thrown','').replace('try update_line(e, mut r, flags,','update_line(flags,')
line=line.replace('e: Env, r: mut Region, ','').replace(' ! Thrown','').replace('try update_face(e, mut r, flags,','update_face(flags,')
source='''module tree_shape_fixture
const WEST:i32=4
const DOWN:i32=0
const NORTH:i32=2
fn opposite(d:i32)->i32{return d^1}
fn update_face(flags:i32,d:i32,x:i32,y:i32,z:i32){
    _=flags
    println("{x},{y},{z},{d}")
}
'''+core+edge+'\n'+line+'''
pub fn main(){
    for mode in 0..64{
        let xs=1+(mode*7)%13
        let ys=1+(mode*11)%21
        let zs=1+(mode*13)%17
        let min_x=-33+mode%5
        let min_y=-64+mode%7
        let min_z=31-mode%9
        var shape=Shape.new(min_x,min_y,min_z,xs,ys,zs)
        for x in 0..xs{
            for y in 0..ys{
                for z in 0..zs{
                    if mode%7==0 or (x*17+y*13+z*7+mode)%9<3{
                        shape.fill(min_x+x,min_y+y,min_z+z)
                    }
                }
            }
        }
        println("shape|{mode}")
        update_edges(shape,3)
    }
}
'''
(p/'src/tree_shape_fixture.calx').write_text(source)
PY
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build src/tree_shape_fixture.calx -o fixture >&2
./fixture
