#!/usr/bin/env bash
# usage: bash reproduce-stock-pale-moss-carpet.sh <native checkout> <compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src,cache,tmp}
for file in worldgen/survive worldgen/shapes worldgen/facts; do
    git -C "$repo" show "$revision:src/$file.calx" > "$work/${file##*/}.calx"
done
python3 - "$work" <<'PY'
import re,sys
from pathlib import Path
p=Path(sys.argv[1]);s=(p/'survive.calx').read_text();sh=(p/'shapes.calx').read_text();facts=(p/'facts.calx').read_text()
def branch(name,txt):return re.search(r'^    if kind == '+name+r' \{.*?\n    \}',txt,re.M|re.S).group()
def helper(name,txt):return re.search(r'^(?:pub )?fn '+name+r'\b.*?\n\}',txt,re.M|re.S).group().replace('<R: BlockAccess>','').replace('r: R','r: Level').replace('! Thrown','! String')
source='''module pale_moss_carpet_fixture
const NORTH:i32=2
const SOUTH:i32=3
const WEST:i32=4
const EAST:i32=5
const FULL:i32=0
const SURVIVE_MOSSY_CARPET:i32=1
const SHAPE_MOSSY_CARPET:i32=1
pub struct Ids{air_state:u32=0u32}
pub struct Facts{ids:Ids=Ids{},carpet:u32=100u32}
fn side_index(name:String)->usize{
    return if name=="north"{0}else{if name=="east"{1}else{if name=="south"{2}else{3}}}
}
fn pow(i:usize)->u32{return [1u32,3u32,9u32,27u32][i]}
impl Facts{
    pub fn is(self,state:u32,block:u32)->bool{return block==self.carpet and state>=self.carpet and state<self.carpet+162u32}
    pub fn is_air(self,state:u32)->bool{return state==self.ids.air_state}
    pub fn get_bool(self,state:u32,name:str)->bool{
        if name!="bottom"{panic("unexpected property")}
        return self.is(state,self.carpet) and state-self.carpet>=81u32
    }
    pub fn get_name(self,state:u32,name:String)->String?{
        if not self.is(state,self.carpet){return none}
        let digit=((state-self.carpet)%81u32/pow(side_index(name)))%3u32
        return some(if digit==0u32{String("none")}else{if digit==1u32{String("low")}else{String("tall")}})
    }
    pub fn with_name(self,state:u32,name:String,value:String)->u32 ! String{
        let place=pow(side_index(name))
        let old=((state-self.carpet)%81u32/place)%3u32
        let next=if value=="none"{0u32}else{if value=="low"{1u32}else{2u32}}
        return state-old*place+next*place
    }
}
pub struct Env{facts:Facts=Facts{}}
pub struct Level{below:u32=0u32,above:u32=0u32,mask:i32=0}
impl Level{
    pub fn state(self,_f:Facts,x:i32,y:i32,z:i32)->u32 ! String{
        if y<0{return self.below}
        if y>0{return self.above}
        let side=if z<0{0}else{if x>0{1}else{if z>0{2}else{3}}}
        return if (self.mask & (1<<side))!=0{1u32}else{0u32}
    }
}
fn opposite(d:i32)->i32{return d^1}
fn sturdy_face(_f:Facts,_r:Level,state:u32,_x:i32,_y:i32,_z:i32,_face:i32,support:i32)->bool{
    if support!=FULL{panic("unexpected support")}
    return state==1u32
}
fn collision_face_full_at(_f:Facts,_r:Level,_state:u32,_x:i32,_y:i32,_z:i32,_face:i32)->bool{return false}
'''+helper('horizontal',facts)+'\n'+helper('step_x',facts)+'\n'+helper('step_z',facts)+'\n'+helper('direction_property',s)+'\n'+helper('attaches_at',s)+'\n'+helper('mossy_updated',sh)+'\n'+helper('mossy_has_faces',sh)+'''
fn can_survive(e:Env,r:Level,state:u32,x:i32,y:i32,z:i32)->bool ! String{
    let Env{facts:f,..}=e
    let block=f.carpet
    let kind=SURVIVE_MOSSY_CARPET
'''+branch('SURVIVE_MOSSY_CARPET',s)+'''
    return false
}
fn shape_as(e:Env,r:Level,state:u32,x:i32,y:i32,z:i32)->u32 ! String{
    let Env{facts:f,..}=e
    let block=f.carpet
    let kind=SHAPE_MOSSY_CARPET
'''+branch('SHAPE_MOSSY_CARPET',sh)+'''
    return state
}
pub fn main() ! String{
    let e=Env{}
    let below=[0u32,1u32,181u32,221u32,200u32,140u32]
    let above=[0u32,221u32,140u32,132u32,100u32]
    for state in 100u32..262u32{
        for mask in 0..16{
            for b in 0..below.len(){
                for a in 0..above.len(){
                    let level=Level{below:below[b],above:above[a],mask:mask}
                    let result=try shape_as(e,level,state,0,0,0)
                    println("{state}|{mask}|{b}|{a}|{result}")
                }
            }
        }
    }
}
'''
(p/'src/pale_moss_carpet_fixture.calx').write_text(source)
PY
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/pale_moss_carpet_fixture.calx -o fixture >&2
./fixture
