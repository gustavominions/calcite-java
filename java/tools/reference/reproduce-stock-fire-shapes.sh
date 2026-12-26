#!/usr/bin/env bash
# usage: bash reproduce-stock-fire-shapes.sh <native checkout> <compiler> [--owners]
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
    source='module fire_shapes_fixture\n'+'\n'.join(helper(n,f) for n in ['class_names','shape_classes','survive_classes'])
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
        if a=="FireBlock" or a=="SoulFireBlock"{
            println("minecraft:{entries[i]}|{a}|{b}")
        }
    }
}
'''
else:
    source='''module fire_shapes_fixture
const SURVIVE_FIRE:i32=1
const SURVIVE_SOUL_FIRE:i32=2
const SHAPE_FIRE:i32=1
const SHAPE_SOUL_FIRE:i32=2
const FULL:i32=0
const UP:i32=1
pub struct Ids{air_state:u32=0u32}
pub struct Facts{ids:Ids=Ids{}}
impl Facts{
    pub fn can_burn(self,state:u32)->bool{return state==2u32 and self.ids.air_state==0u32}
    pub fn in_soul_fire_base_blocks(self,state:u32)->bool{return self.ids.air_state==0u32 and (state==3u32 or state==4u32)}
    pub fn get_int(self,state:u32,_name:str)->i32?{return if state>=100u32 and state<=611u32 and self.ids.air_state==0u32{some(i32.wrap((state-100u32)/32u32))}else{none}}
    pub fn named_block(self,name:str)->u32 ! String{return if self.ids.air_state==0u32 and name=="soul_fire"{11u32}else{10u32}}
    pub fn default_state(self,block:u32)->u32{return if block==11u32 and self.ids.air_state==0u32{700u32}else{100u32}}
    pub fn with_bool(self,state:u32,name:str,value:bool)->u32 ! String{
        if self.ids.air_state!=0u32{panic("unexpected facts")}
        let i=if name=="up"{0}else if name=="north"{1}else if name=="south"{2}else if name=="west"{3}else if name=="east"{4}else{panic("bad side")}
        let bit=1u32<<i
        return if value{100u32+((state-100u32)|bit)}else{100u32+((state-100u32)&(~bit))}
    }
    pub fn with_int(self,state:u32,_name:str,age:i32)->u32 ! String{return self.ids.air_state+100u32+u32.wrap(age)*32u32+(state-100u32)%32u32}
}
pub struct Env{facts:Facts=Facts{}}
pub struct Level{below:u32=0u32,mask:u32=0u32}
impl Level{
    pub fn state(self,_f:Facts,x:i32,y:i32,z:i32)->u32 ! String{
        if y==-1{return self.below}
        let i=if y==1{0}else if z==-1{1}else if z==1{2}else if x==-1{3}else if x==1{4}else{panic("unexpected support position")}
        return if self.mask&(1u32<<i)!=0u32{2u32}else{0u32}
    }
}
fn step_x(d:i32)->i32{return if d==4{-1}else if d==5{1}else{0}}
fn step_y(d:i32)->i32{return if d==0{-1}else if d==1{1}else{0}}
fn step_z(d:i32)->i32{return if d==2{-1}else if d==3{1}else{0}}
fn direction_property(d:i32)->str{return if d==1{"up"}else if d==2{"north"}else if d==3{"south"}else if d==4{"west"}else{"east"}}
fn sturdy_face(_f:Facts,_r:Level,state:u32,_x:i32,_y:i32,_z:i32,face:i32,support:i32)->bool{
    if face!=UP or support!=FULL{panic("unexpected geometry")}
    return state==1u32 or state==3u32
}
'''+helper('sturdy_there',s)+'\n'+helper('fire_with_age',sh)+'''
fn can_survive(e:Env,r:Level,state:u32,x:i32,y:i32,z:i32)->bool ! String{
    let Env{facts:f,..}=e
    let kind=if state==700u32{SURVIVE_SOUL_FIRE}else{SURVIVE_FIRE}
'''+branch('SURVIVE_FIRE',s)+'\n'+branch('SURVIVE_SOUL_FIRE',s)+'''
    return false
}
fn shape_as(e:Env,r:Level,state:u32,x:i32,y:i32,z:i32)->u32 ! String{
    let Env{facts:f,..}=e
    let kind=if state==700u32{SHAPE_SOUL_FIRE}else{SHAPE_FIRE}
    let block=11u32
'''+branch('SHAPE_FIRE',sh)+'\n'+branch('SHAPE_SOUL_FIRE',sh)+'''
    return state
}
pub fn main() ! String{
    let e=Env{}
    for age in 0u32..17u32{
        let state=if age==16u32{700u32}else{100u32+age*32u32+31u32}
        for direction in 0..6{
            for below in 0u32..6u32{
                for mask in 0u32..32u32{
                    let level=Level{below:below,mask:mask}
                    let result=try shape_as(e,level,state,0,0,0)
                    println("{state}|{direction}|{below}|{mask}|{result}")
                }
            }
        }
    }
}
'''
(p/'src/fire_shapes_fixture.calx').write_text(source)
PY
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/fire_shapes_fixture.calx -o fixture >&2
if [[ ${3:-} == --owners ]]; then LC_ALL=C ./fixture | sort; else ./fixture; fi
