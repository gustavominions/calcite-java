#!/usr/bin/env bash
# usage: bash reproduce-stock-ground-cover.sh <native checkout> <compiler> [--owners]
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src,cache,tmp}
for file in worldgen/survive worldgen/shapes world/block_facts registry/builtin; do
    git -C "$repo" show "$revision:src/$file.calx" > "$work/${file##*/}.calx"
done
python3 - "$work" "${3:-}" <<'PY'
import re,sys
from pathlib import Path
p=Path(sys.argv[1]);s=(p/'survive.calx').read_text();sh=(p/'shapes.calx').read_text()
def branch(name,txt):return re.search(r'^    if kind == '+name+r' \{.*?\n    \}',txt,re.M|re.S).group()
def helper(name,txt):return re.search(r'^(?:pub )?fn '+name+r'\b.*?\n\}',txt,re.M|re.S).group().replace('<R: BlockAccess>','').replace('r: R','r: Level').replace('! Thrown','! String')
if sys.argv[2]=='--owners':
    f=(p/'block_facts.calx').read_text(); b=(p/'builtin.calx').read_text()
    names=re.search(r'^        5 => (\[.*\]),$',b,re.M).group(1)
    source='module ground_cover_fixture\n'+'\n'.join(helper(n,f) for n in ['class_names','shape_classes','survive_classes'])
    source+='\nfn blocks()->List<String>{return '+names+'}\n'
    source+='''
pub fn main(){
    let names=class_names()
    let entries=blocks()
    let shape=shape_classes()
    let survive=survive_classes()
    for i in 0..entries.len(){
        let a=names[usize(shape[i])].copy()
        let b=names[usize(survive[i])].copy()
        if (a=="CarpetBlock" and b=="CarpetBlock") or (a=="VegetationBlock" and b=="LeafLitterBlock"){
            println("minecraft:{entries[i]}")
        }
    }
}
'''
else:
    source='''module ground_cover_fixture
const UP:i32=1
const FULL:i32=0
const SURVIVE_CARPET:i32=1
const SURVIVE_LEAF_LITTER:i32=2
const SHAPE_SURVIVE_OR_AIR:i32=1
pub struct Ids{air_state:u32=0u32}
pub struct Facts{ids:Ids=Ids{},air_max:u32=2u32}
impl Facts{
    pub fn is_air(self,state:u32)->bool{return state<=self.air_max}
}
pub struct Env{facts:Facts=Facts{}}
pub struct Level{below:u32=0u32}
impl Level{
    pub fn state(self,_f:Facts,_x:i32,y:i32,_z:i32)->u32 ! String{
        if y!=-1{panic("unexpected support read")}
        return self.below
    }
}
fn sturdy_face(_f:Facts,_r:Level,state:u32,_x:i32,_y:i32,_z:i32,face:i32,support:i32)->bool{
    if face!=UP or support!=FULL{panic("unexpected support geometry query")}
    return state==3u32 or state==8u32 or state==9u32 or state==10u32
}
'''+helper('sturdy_at',s)+'\n'+helper('sturdy_there',s)+'''
fn can_survive(e:Env,r:Level,state:u32,x:i32,y:i32,z:i32)->bool ! String{
    let Env{facts:f,..}=e
    let kind=if state==20u32{SURVIVE_CARPET}else{SURVIVE_LEAF_LITTER}
'''+branch('SURVIVE_CARPET',s)+'\n'+branch('SURVIVE_LEAF_LITTER',s)+'''
    return false
}
fn shape_as(e:Env,r:Level,state:u32,x:i32,y:i32,z:i32)->u32 ! String{
    let Env{facts:f,..}=e
    let kind=SHAPE_SURVIVE_OR_AIR
'''+branch('SHAPE_SURVIVE_OR_AIR',sh)+'''
    return state
}
pub fn main() ! String{
    let e=Env{}
    // Ground support: three air types, stone/fence/leaves/slab/water/honey/magma/moss.
    // State 20 carpet, state 21 leaf litter.
    for state in 20u32..22u32{
        for direction in 0..6{
            for below in 0u32..11u32{
                let level=Level{below:below}
                let result=try shape_as(e,level,state,0,0,0)
                println("{state}|{direction}|{below}|{result}")
            }
        }
    }
}
'''
(p/'src/ground_cover_fixture.calx').write_text(source)
PY
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/ground_cover_fixture.calx -o fixture >&2
if [[ ${3:-} == --owners ]]; then LC_ALL=C ./fixture | sort; else ./fixture; fi
