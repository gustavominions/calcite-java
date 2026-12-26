#!/usr/bin/env bash
# usage: bash reproduce-stock-dead-coral.sh <native checkout> <compiler> [--owners]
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
def helper(name,txt):return re.search(r'^(?:pub )?fn '+name+r'\b.*?\n\}',txt,re.M|re.S).group().replace('<R: BlockAccess + RandomSource>','').replace('<R: BlockAccess>','').replace('r: mut R','r: mut Level').replace('r: R','r: Level').replace('! Thrown','! String')
if sys.argv[2]=='--owners':
    f=(p/'block_facts.calx').read_text(); b=(p/'builtin.calx').read_text()
    names=re.search(r'^        5 => (\[.*\]),$',b,re.M).group(1)
    source='module dead_coral_fixture\n'+'\n'.join(helper(n,f) for n in ['class_names','shape_classes','survive_classes'])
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
        if a=="BaseCoralPlantTypeBlock" or a=="BaseCoralWallFanBlock"{
            println("minecraft:{entries[i]}|{a}|{b}")
        }
    }
}
'''
else:
    source='''module dead_coral_fixture
const FULL:i32=0
const WATER_FLUID:i32=1
const SURVIVE_WALL_ATTACHED_STURDY:i32=1
const SURVIVE_BASE_CORAL_PLANT:i32=2
const SHAPE_BASE_CORAL_PLANT:i32=1
const SHAPE_BASE_CORAL_WALL_FAN:i32=2
pub struct Ids{air_state:u32=0u32}
pub struct Facts{ids:Ids=Ids{}}
impl Facts{
    pub fn state_facing(self,state:u32)->i32{return if state<24u32{UP}else{2+i32.wrap(state-self.ids.air_state-24u32)%4}}
    pub fn state_waterlogged(self,state:u32)->bool{return (state==21u32 or state==23u32 or state>=28u32) and self.ids.air_state==0u32}
}
pub struct Env{facts:Facts=Facts{}}
pub struct Level{below:u32=0u32,face:i32=0,water:i32=0}
impl Level{
    pub fn state(self,_f:Facts,x:i32,y:i32,z:i32)->u32 ! String{
        let d=opposite(self.face)
        if x!=step_x(d) or y!=step_y(d) or z!=step_z(d){panic("unexpected support location")}
        return self.below
    }
    pub fn schedule_fluid(mut self,fluid:i32,x:i32,y:i32,z:i32){
        if fluid!=WATER_FLUID or x!=0 or y!=0 or z!=0{panic("unexpected fluid schedule")}
        self.water+=1
    }
}
fn opposite(d:i32)->i32{return d ^ 1}
fn step_x(d:i32)->i32{return if d==4{-1}else if d==5{1}else{0}}
fn step_y(d:i32)->i32{return if d==0{-1}else if d==1{1}else{0}}
fn step_z(d:i32)->i32{return if d==2{-1}else if d==3{1}else{0}}
fn direction_value(_f:Facts,_state:u32,_name:String)->i32 ! String{panic("missing registered facing")}
fn sturdy_face(_f:Facts,r:Level,state:u32,_x:i32,_y:i32,_z:i32,face:i32,support:i32)->bool{
    if support!=FULL or face!=r.face{panic("unexpected support geometry")}
    return state==1u32 or (state==2u32 and face==DOWN) or (state==3u32 and face==UP)
}
const DOWN:i32=0
const UP:i32=1
'''+helper('facing_of',s)+'\n'+helper('sturdy_at',s)+'\n'+helper('sturdy_there',s)+'\n'+helper('tick_water',sh)+'''
fn can_survive(e:Env,r:Level,state:u32,x:i32,y:i32,z:i32)->bool ! String{
    let Env{facts:f,..}=e
    let kind=if state<24u32{SURVIVE_BASE_CORAL_PLANT}else{SURVIVE_WALL_ATTACHED_STURDY}
'''+branch('SURVIVE_WALL_ATTACHED_STURDY',s)+'\n'+branch('SURVIVE_BASE_CORAL_PLANT',s)+'''
    return false
}
fn shape_as(e:Env,r:mut Level,state:u32,x:i32,y:i32,z:i32,d:i32)->u32 ! String{
    let Env{facts:f,..}=e
    let kind=if state<24u32{SHAPE_BASE_CORAL_PLANT}else{SHAPE_BASE_CORAL_WALL_FAN}
'''+branch('SHAPE_BASE_CORAL_PLANT',sh)+'\n'+branch('SHAPE_BASE_CORAL_WALL_FAN',sh)+'''
    return state
}
pub fn main() ! String{
    let e=Env{}
    for state in 20u32..32u32{
        for direction in 0..6{
            for below in 0u32..5u32{
                var level=Level{below:below,face:e.facts.state_facing(state)}
                let result=try shape_as(e,mut level,state,0,0,0,direction)
                println("{state}|{direction}|{below}|{result}|{level.water}")
            }
        }
    }
}
'''
(p/'src/dead_coral_fixture.calx').write_text(source)
PY
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/dead_coral_fixture.calx -o fixture >&2
if [[ ${3:-} == --owners ]]; then LC_ALL=C ./fixture | sort; else ./fixture; fi
