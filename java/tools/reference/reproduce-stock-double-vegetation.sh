#!/usr/bin/env bash
# usage: bash reproduce-stock-double-vegetation.sh <native checkout> <compiler>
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
p=Path(sys.argv[1]);s=(p/'survive.calx').read_text();sh=(p/'shapes.calx').read_text()
survive=re.search(r'^    if kind == SURVIVE_DOUBLE_PLANT \{.*?\n    \}',s,re.M|re.S).group()
place=re.search(r'^    if kind == PLACE_ON_VEGETATION \{.*?\n    \}',s,re.M|re.S).group()
shape=re.search(r'^    if kind == SHAPE_DOUBLE_PLANT \{.*?\n    \}',sh,re.M|re.S).group()
double=re.search(r'^fn double_plant\b.*?\n\}',s,re.M|re.S).group().replace('<R: BlockAccess>','').replace('r: R','r: Level').replace('! Thrown','! String')
source='''module double_vegetation_fixture
const UP:i32=1
const DOWN:i32=0
const SURVIVE_DOUBLE_PLANT:i32=1
const PLACE_ON_VEGETATION:i32=1
const SHAPE_DOUBLE_PLANT:i32=1
pub struct Ids{air_state:u32=0u32}
pub struct Facts{ids:Ids=Ids{},soil:u32=5u32}
impl Facts{
    pub fn block(self,state:u32)->u32{
        return if state>0u32 and state<self.soil {if state<=2u32{1u32}else{3u32}} else {state}
    }
    pub fn is(self,state:u32,block:u32)->bool{return self.block(state)==block}
    pub fn get_name(self,state:u32,key:str)->String?{
        if key!="half"{panic("unexpected property")}
        if state==self.soil or state==0u32 or state>self.soil{return none}
        return some(if (state&1u32)==1u32{String("lower")}else{String("upper")})
    }
    pub fn in_supports_vegetation(self,state:u32)->bool{return state==self.soil}
}
pub struct Env{facts:Facts=Facts{}}
pub struct Level{below:u32=0u32}
impl Level{
    pub fn state(self,_f:Facts,_x:i32,y:i32,_z:i32)->u32 ! String{
        if y!=-1{panic("unexpected read")}
        return self.below
    }
}
fn may_place_on(e:Env,r:Level,_state:u32,x:i32,y:i32,z:i32)->bool ! String{
    let Env{facts:f,..}=e
    let below=try r.state(f,x,y,z)
    let kind=PLACE_ON_VEGETATION
'''+place+'''
    return false
}
'''+double+'''
fn can_survive(e:Env,r:Level,state:u32,x:i32,y:i32,z:i32)->bool ! String{
    let kind=SURVIVE_DOUBLE_PLANT
'''+survive+'''
    return false
}
fn shape_as(e:Env,r:Level,state:u32,x:i32,y:i32,z:i32,d:i32,neighbour:u32)->u32 ! String{
    let Env{facts:f,..}=e
    let block=f.block(state)
    let kind=SHAPE_DOUBLE_PLANT
'''+shape+'''
    return state
}
pub fn main() ! String{
    let e=Env{}
    // Mock state IDs: two dry plant kinds, lower/upper; 5 vegetation soil, 6 other.
    for state in 1u32..5u32{
        for d in 0..6{
            for neighbour in 0u32..7u32{
                for below in 0u32..7u32{
                    let level=Level{below:below}
                    let result=try shape_as(e,level,state,0,0,0,d,neighbour)
                    println("{state}|{d}|{neighbour}|{below}|{result}")
                }
            }
        }
    }
}
'''
(p/'src/double_vegetation_fixture.calx').write_text(source)
PY
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/double_vegetation_fixture.calx -o fixture >&2
./fixture
