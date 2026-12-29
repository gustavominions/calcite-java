#!/usr/bin/env bash
# usage: bash reproduce-stock-blend-density.sh <native checkout> <calx compiler>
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
density=re.search(r'^    pub fn density\(self, block_x:.*?\n    \}',s,re.M|re.S).group()
# Same native scalar density method with a single owned old chunk's
# interior/edge reader replacing the general multi-chunk lookup.
density=density.replace('    pub fn density(self,','fn density(data:BlendingData,').replace('self.value(cell_x, cell_y, cell_z, true)','data.density_at(cell_x,cell_y,cell_z)').replace('''        for n in self.dense {
            densities_about(n.data.value, n.x << 2, n.z << 2, cell_x, cell_y, cell_z, mut total, mut weighted, mut closest)
        }''','''        densities_about(data,0,0,cell_x,cell_y,cell_z,mut total,mut weighted,mut closest)''')
source='''module blend_density_fixture
const AIR_STATE:u32=0u32
'''+s[s.index('pub const NO_VALUE'):s.index('// `zeroIfNegative`.')]+s[s.index('fn zero_if_negative'):s.index('/// What the blender needs')]+'''
pub struct Blending { min_section:i32,max_section:i32,heights:List<f32>? }
pub struct OldChunk { blending:Blending,surface:List<i32>?,columns:List<List<u32>>,biome_columns:List<List<i32>> }
'''+methods+core+helper('has')+'\n'+helper('length3')+'\n'+helper('clamp')+'\n'+helper('densities_about')+'\n'+density+'''
pub fn main(){
    for mode in 0..2{
        var columns=List<List<u32>>()
        var biomes=List<List<i32>>()
        for _ in 0..16{
            var col=List<u32>()
            for y in 0..128{
                let v=if mode==0 {if y<64 {1u32} else {0u32}}
                    else {if y==0 or y==64 {1u32} else if y<64 {2u32} else {0u32}}
                col.push(v)
            }
            columns.push(col)
            biomes.push([0;32])
        }
        let old=OldChunk{blending:Blending{min_section:0,max_section:8,heights:none},surface:none,columns:columns,biome_columns:biomes}
        // Actual pinned native stock facts: stone and bamboo have ordinary
        // collision, but only stone is in SURFACE_BLOCKS. Bamboo is not logs.
        let tables=BlendTables{ground:[false,true,true],surface:[false,true,false]}
        let d=calculate(old,tables,255u8)
        for x in 0..5{
            for z in 0..5{
                for y in 0..17{
                    for input in [-0.2f32,-0.1f32,0.0f32,0.1f32,0.2f32]{
                        println("{density(d,x*4,y*8,z*4,input).to_bits()}")
                    }
                }
            }
        }
    }
}
'''
source=re.sub(r'^const (HEIGHT_CELLS|DENSITY_CHUNKS|STEP_X|STEP_Z):.*$','',source,flags=re.M)
(p/'src/blend_density_fixture.calx').write_text(source)
PY
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build src/blend_density_fixture.calx -o fixture >&2
./fixture
