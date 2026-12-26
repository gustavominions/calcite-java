#!/usr/bin/env bash
# usage: bash reproduce-stock-sign-support.sh <native checkout> <compiler> [--owners]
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
    source='module sign_support_fixture\n'+'\n'.join(helper(n,f) for n in ['class_names','shape_classes','survive_classes'])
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
        if a=="StandingSignBlock" or a=="WallSignBlock" or a=="CeilingHangingSignBlock"{
            println("minecraft:{entries[i]}|{a}|{b}")
        }
    }
}
'''
else:
    sign=re.search(r'^    if kind == SHAPE_STANDING_SIGN or.*?\n    \}',sh,re.M|re.S).group()
    source='''module sign_support_fixture
const SURVIVE_BELOW_SOLID:i32=1
const SURVIVE_WALL_BANNER:i32=2
const SURVIVE_CEILING_HANGING_SIGN:i32=3
const SHAPE_STANDING_SIGN:i32=1
const SHAPE_CEILING_HANGING_SIGN:i32=2
const SHAPE_WALL_SIGN:i32=3
const SHAPE_WALL_HANGING_SIGN:i32=4
const SHAPE_WATERLOGGED_ONLY:i32=5
const UP:i32=1
const DOWN:i32=0
const CENTER:i32=1
const WATER_FLUID:i32=1
pub struct Ids{air_state:u32=0u32}
pub struct Facts{ids:Ids=Ids{}}
impl Facts{
    pub fn state_facing(self,state:u32)->i32{return 2+i32.wrap((state-self.ids.air_state-24u32)/2u32)}
    pub fn state_waterlogged(self,state:u32)->bool{return self.ids.air_state==0u32 and state%2u32==1u32}
    pub fn is_solid(self,state:u32)->bool{return self.ids.air_state==0u32 and (state==1u32 or state==2u32 or state==5u32)}
}
pub struct Env{facts:Facts=Facts{}}
pub struct Level{support:u32=0u32,toward:i32=0,water:i32=0}
impl Level{
    pub fn state(self,_f:Facts,x:i32,y:i32,z:i32)->u32 ! String{
        if x!=step_x(self.toward) or y!=step_y(self.toward) or z!=step_z(self.toward){panic("unexpected support location")};return self.support
    }
    pub fn schedule_fluid(mut self,fluid:i32,x:i32,y:i32,z:i32){if fluid!=WATER_FLUID or x!=0 or y!=0 or z!=0{panic("invalid fluid schedule")};self.water+=1}
}
fn opposite(d:i32)->i32{return d^1}
fn step_x(d:i32)->i32{return if d==4{-1}else if d==5{1}else{0}}
fn step_z(d:i32)->i32{return if d==2{-1}else if d==3{1}else{0}}
fn step_y(d:i32)->i32{return if d==UP{1}else if d==DOWN{-1}else{0}}
fn axis_of(d:i32)->i32{return d/2}
fn clockwise(d:i32)->i32{return if d==2{5}else if d==5{3}else if d==3{4}else{2}}
fn direction_value(_f:Facts,_state:u32,_name:String)->i32 ! String{panic("missing facing")}
fn sturdy_face(_f:Facts,r:Level,state:u32,_x:i32,_y:i32,_z:i32,face:i32,support:i32)->bool{
    if face!=DOWN or r.toward!=UP or support!=CENTER{panic("unexpected support face/type")}
    return state==1u32 or state==3u32 or state==5u32
}
'''+helper('facing_of',s)+'\n'+helper('sturdy_there',s)+'''
fn can_survive(e:Env,r:Level,state:u32,x:i32,y:i32,z:i32)->bool ! String{
    let Env{facts:f,..}=e
    let kind=if state<22u32{SURVIVE_BELOW_SOLID}else if state<24u32{SURVIVE_CEILING_HANGING_SIGN}else{SURVIVE_WALL_BANNER}
'''+branch('SURVIVE_BELOW_SOLID',s)+'\n'+branch('SURVIVE_WALL_BANNER',s)+'\n'+branch('SURVIVE_CEILING_HANGING_SIGN',s)+'''
    return false
}
fn shape_as(e:Env,r:mut Level,kind:i32,state:u32,x:i32,y:i32,z:i32,d:i32,neighbour:u32)->u32 ! String{
    let Env{facts:f,..}=e
'''+sign+'\n'+branch('SHAPE_WATERLOGGED_ONLY',sh)+'''
    return state
}
pub fn main() ! String{
    let e=Env{}
    for state in 20u32..32u32{
        for direction in 0..6{
            for support in 0u32..7u32{
                let kind=if state<22u32{SHAPE_STANDING_SIGN}else if state<24u32{SHAPE_CEILING_HANGING_SIGN}else{SHAPE_WALL_SIGN}
                var level=Level{support:support,toward:if state<22u32{DOWN}else if state<24u32{UP}else{opposite(e.facts.state_facing(state))}}
                let result=try shape_as(e,mut level,kind,state,0,0,0,direction,support)
                println("{state}|{direction}|{support}|{result}|{level.water}")
            }
        }
    }
}
'''
(p/'src/sign_support_fixture.calx').write_text(source)
PY
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/sign_support_fixture.calx -o fixture >&2
if [[ ${3:-} == --owners ]]; then LC_ALL=C ./fixture | sort; else ./fixture; fi
