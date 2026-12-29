#!/usr/bin/env bash
# usage: bash reproduce-stock-legacy-blend.sh <native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src,cache,tmp}
git -C "$repo" show 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0:src/worldgen/blending.calx > "$work/blending.calx"
python3 - "$work" <<'PY'
from pathlib import Path
import re,sys
p=Path(sys.argv[1]);s=(p/'blending.calx').read_text()
helper=lambda name:re.search(r'^(?:pub )?fn '+name+r'\b.*?\n\}',s,re.M|re.S).group()
methods=s[s.index('impl OldChunk {'):s.index('/// The old chunk `data` is,')]
core=s[s.index('pub struct BlendTables {'):s.index('/// `sideByGenerationAge')]
source='''module legacy_blend_fixture
const AIR_STATE:u32=0u32
fn has(mask:u8,flag:u8)->bool{return mask&flag!=0u8}
'''+s[s.index('pub const NO_VALUE'):s.index('// `zeroIfNegative`.')]+s[s.index('fn zero_if_negative'):s.index('/// What the blender needs')]+'''
pub struct Blending {
    min_section:i32
    max_section:i32
    heights:List<f32>?
}
pub struct OldChunk {
    blending:Blending
    surface:List<i32>?
    columns:List<List<u32>>
    biome_columns:List<List<i32>>
}
'''+methods+helper('saved_column_heights')+'\n'+core+helper('height_to_offset')+'''
pub fn main(){
    for mode in 0..5 {
        let bottom=if mode==4 {-80} else {0}
        let top=if mode==4 {-48} else {32}
        var columns=List<List<u32>>()
        var biomes=List<List<i32>>()
        var longs:List<i64>=[0i64;37]
        var primed=List<i32>()
        for i in 0..COLUMNS {
            let low=if mode==4 {-64+i32.wrap(i)%8} else {5+i32.wrap(i)}
            let high=if mode==4 {-52+i32.wrap(i)%3} else {20+i32.wrap(i)%5}
            let wet=if mode==4 {-55} else {13}
            var c=List<u32>()
            for y in bottom..top {
                let stone=(y<=low and y>=-64) or y==high
                c.push(if stone {1u32} else if y==wet {2u32} else {0u32})
            }
            columns.push(c)
            biomes.push([0;8])
            let at=usize.wrap(column_block(column_x(i))+16*column_block(column_z(i)))
            longs[at/7]=longs[at/7] | (i64(low+65)<<i64.wrap((at%7)*9))
            primed.push(high+1)
        }
        var heights:List<i32>?=none
        if mode==1 {
            let saved=saved_column_heights(longs,-64,384)!
            var h=List<i32>()
            for i in 0..COLUMNS {
                h.push(saved[usize.wrap(column_block(column_x(i))+16*column_block(column_z(i)))])
            }
            heights=some(h)
        } else if mode==2 {
            assert(saved_column_heights([0i64],-64,384)==none)
            heights=some(primed)
        } else if mode==3 { heights=some(primed) }
        let old=OldChunk{blending:Blending{min_section:bottom>>4,max_section:top>>4,heights:none},surface:heights,
                         columns:columns,biome_columns:biomes}
        // Native facts.is_ground excludes both water and air; only the
        // synthetic stone state is a native SURFACE_BLOCKS member.
        let tables=BlendTables{ground:[false,true,false],surface:[false,true,false]}
        let data=calculate(old,tables,255u8)
        for i in 0..COLUMNS {
            let x=column_x(i)
            let z=column_z(i)
            let offset=f32.nearest(height_to_offset(f64(data.height_at(x,z))))
            var row="{mode}|{i}|{offset.to_bits()}"
            for y in (bottom/8)..=(top/8) {
                let d=data.density_at(x,y,z)
                row="{row}|{d.to_bits()}"
            }
            println(row)
        }
    }
}
'''
source=re.sub(r'^const (HEIGHT_CELLS|DENSITY_CHUNKS|STEP_X|STEP_Z):.*$','',source,flags=re.M)
source=source.replace('    fn cells(self)', '    pub fn cells(self)')
(p/'src/legacy_blend_fixture.calx').write_text(source)
PY
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build src/legacy_blend_fixture.calx -o fixture >&2
./fixture
