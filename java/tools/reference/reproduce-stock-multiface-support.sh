#!/usr/bin/env bash
# usage: bash reproduce-stock-multiface-support.sh <native checkout> <compiler> [--owners]
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src,cache,tmp}
for file in worldgen/survive worldgen/shapes worldgen/facts world/block_facts registry/builtin; do
    git -C "$repo" show "$revision:src/$file.calx" > "$work/${file##*/}.calx"
done
python3 - "$work" "${3:-}" <<'PY'
import re,sys
from pathlib import Path
p=Path(sys.argv[1]);s=(p/'survive.calx').read_text();sh=(p/'shapes.calx').read_text();facts=(p/'facts.calx').read_text()
def branch(name,txt):return re.search(r'^    if kind == '+name+r' \{.*?\n    \}',txt,re.M|re.S).group()
def helper(name,txt):return re.search(r'^(?:pub )?fn '+name+r'\b.*?\n\}',txt,re.M|re.S).group().replace('<R: BlockAccess + RandomSource>','').replace('<R: BlockAccess>','').replace('r: R','r: Level').replace('r: mut R','r: mut Level').replace('! Thrown','! String')
if sys.argv[2]=='--owners':
    f=(p/'block_facts.calx').read_text(); b=(p/'builtin.calx').read_text()
    names=re.search(r'^        5 => (\[.*\]),$',b,re.M).group(1)
    source='module multiface_support_fixture\n'+'\n'.join(helper(n,f) for n in ['class_names','shape_classes'])
    source+='\nfn blocks()->List<String>{return '+names+'}\n'
    source+='''
pub fn main(){
    let names=class_names()
    let entries=blocks()
    let shape=shape_classes()
    for i in 0..entries.len(){
        if names[usize(shape[i])]=="MultifaceBlock"{println("minecraft:{entries[i]}")}
    }
}
'''
else:
    source='''module multiface_support_fixture
const DOWN:i32=0
const UP:i32=1
const NORTH:i32=2
const SOUTH:i32=3
const WEST:i32=4
const EAST:i32=5
const FULL:i32=0
const WATER_FLUID:i32=1
const SHAPE_MULTIFACE:i32=1
pub struct Ids{air_state:u32=0u32}
pub struct Facts{ids:Ids=Ids{},base:u32=100u32}
fn bit(name:String)->u32{
    return match name {
        "down"=>1u32, "up"=>2u32, "north"=>4u32, "south"=>8u32, "west"=>16u32, _=>32u32
    }
}
impl Facts{
    pub fn get_bool(self,state:u32,name:String)->bool{return ((state-self.base)%64u32&bit(name))!=0u32}
    pub fn with_bool(self,state:u32,name:String,value:bool)->u32 ! String{
        if value{panic("shape must not create faces")}
        let mask=bit(name)
        return self.base+((state-self.base)&~mask)
    }
    pub fn state_waterlogged(self,state:u32)->bool{return state-self.base>=64u32}
}
pub struct Env{facts:Facts=Facts{}}
pub struct Level{water:i32=0}
impl Level{
    pub fn schedule_fluid(mut self,fluid:i32,_x:i32,_y:i32,_z:i32){
        if fluid!=WATER_FLUID{panic("unexpected fluid")}
        self.water+=1
    }
}
fn opposite(d:i32)->i32{return d^1}
fn sturdy_face(_f:Facts,_r:Level,state:u32,_x:i32,_y:i32,_z:i32,_face:i32,support:i32)->bool{
    if support!=FULL{panic("unexpected support")}
    return state==1u32
}
fn collision_face_full_at(_f:Facts,_r:Level,state:u32,_x:i32,_y:i32,_z:i32,_face:i32)->bool{return state==2u32}
'''+helper('step_x',facts)+'\n'+helper('step_y',facts)+'\n'+helper('step_z',facts)+'\n'+helper('direction_property',s)+'\n'+helper('attaches_at',s)+'\n'+helper('multiface_any',sh)+'\n'+helper('tick_water',sh)+'''
fn shape_as(e:Env,r:mut Level,state:u32,x:i32,y:i32,z:i32,d:i32,neighbour:u32)->u32 ! String{
    let Env{facts:f,..}=e
    let kind=SHAPE_MULTIFACE
'''+branch('SHAPE_MULTIFACE',sh)+'''
    return state
}
pub fn main() ! String{
    let e=Env{}
    // Encoded state: 100 + six-face mask + 64 if wet.
    // Neighbors: air, sturdy full, full collision only, nonfull support.
    for state in 100u32..228u32{
        for d in 0..6{
            for neighbour in 0u32..4u32{
                var level=Level{}
                let result=try shape_as(e,mut level,state,0,0,0,d,neighbour)
                println("{state}|{d}|{neighbour}|{result}|{level.water}")
            }
        }
    }
}
'''
(p/'src/multiface_support_fixture.calx').write_text(source)
PY
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/multiface_support_fixture.calx -o fixture >&2
if [[ ${3:-} == --owners ]]; then LC_ALL=C ./fixture | sort; else ./fixture; fi
