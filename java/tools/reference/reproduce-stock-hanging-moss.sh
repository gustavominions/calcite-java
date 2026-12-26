#!/usr/bin/env bash
# usage: bash reproduce-stock-hanging-moss.sh <native checkout> <compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src,cache,tmp}
git -C "$repo" show "$revision:src/worldgen/survive.calx" > "$work/survive.calx"
git -C "$repo" show "$revision:src/worldgen/shapes.calx" > "$work/shapes.calx"
python3 - "$work" <<'PY'
import re,sys
from pathlib import Path
p=Path(sys.argv[1]); s=(p/'survive.calx').read_text(); sh=(p/'shapes.calx').read_text()
survive=re.search(r'^    if kind == SURVIVE_HANGING_MOSS \{.*?\n    \}',s,re.M|re.S).group()
shape=re.search(r'^    if kind == SHAPE_HANGING_MOSS \{.*?\n    \}',sh,re.M|re.S).group()
attach=re.search(r'^pub fn attaches_at\b.*?\n\}',s,re.M|re.S).group().replace('<R: BlockAccess>','').replace('r: R','r: Level')
source='''module hanging_moss_fixture
const UP:i32=1
const FULL:i32=0
const SURVIVE_HANGING_MOSS:i32=1
const SHAPE_HANGING_MOSS:i32=1
pub struct Facts{moss:u32=1u32}
impl Facts{
    pub fn block(self,state:u32)->u32{return if state==self.moss or state==self.moss+1u32 {self.moss}else{state}}
    pub fn is(self,state:u32,block:u32)->bool{return self.block(state)==block}
    pub fn with_bool(self,_state:u32,key:str,value:bool)->u32 ! String{
        if key!="tip"{panic("unexpected property")}
        return if value{self.moss+1u32}else{self.moss}
    }
}
pub struct Env{facts:Facts=Facts{}}
pub struct Level{above:u32=0u32,below:u32=0u32,scheduled:i32=0}
impl Level{
    pub fn state(self,_f:Facts,_x:i32,y:i32,_z:i32)->u32 ! String{
        return if y>0 {self.above}else{self.below}
    }
    pub fn schedule_block(mut self,block:u32,_x:i32,_y:i32,_z:i32,delay:i32,priority:i32){
        if block!=1u32 or delay!=1 or priority!=0{panic("unexpected schedule")}
        self.scheduled+=1
    }
}
fn opposite(d:i32)->i32{return d^1}
fn sturdy_face(_f:Facts,_r:Level,state:u32,_x:i32,_y:i32,_z:i32,face:i32,support:i32)->bool{
    if face!=0 or support!=FULL{panic("unexpected support face")}
    return state==3u32 or state==5u32
}
fn collision_face_full_at(_f:Facts,_r:Level,state:u32,_x:i32,_y:i32,_z:i32,face:i32)->bool{
    if face!=0{panic("unexpected collision face")}
    return state==4u32 or state==5u32
}
'''+attach+'''
fn can_survive(e:Env,r:Level,state:u32,x:i32,y:i32,z:i32)->bool ! String{
    let Env{facts:f,..}=e
    let block=f.block(state)
    let kind=SURVIVE_HANGING_MOSS
'''+survive+'''
    return false
}
fn shape_as(e:Env,r:mut Level,state:u32,x:i32,y:i32,z:i32)->u32 ! String{
    let Env{facts:f,..}=e
    let block=f.block(state)
    let kind=SHAPE_HANGING_MOSS
'''+shape+'''
    return state
}
pub fn main() ! String{
    let e=Env{}
    for state in 1u32..3u32{
        for above in 0u32..7u32{
            for below in 0u32..3u32{
                var level=Level{above:above,below:below}
                let support=try can_survive(e,level,state,0,0,0)
                let result=try shape_as(e,mut level,state,0,0,0)
                println("{state}|{above}|{below}|{result}|{level.scheduled}|{if support{1}else{0}}")
            }
        }
    }
}
'''
(p/'src/hanging_moss_fixture.calx').write_text(source)
PY
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/hanging_moss_fixture.calx -o fixture >&2
./fixture
