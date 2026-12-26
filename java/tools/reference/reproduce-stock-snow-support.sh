#!/usr/bin/env bash
# usage: bash reproduce-stock-snow-support.sh <native checkout> <compiler> [--owners]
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
    source='module snow_support_fixture\n'+'\n'.join(helper(n,f) for n in ['class_names','shape_classes','survive_classes'])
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
        if entries[i]=="snow"{
            println("minecraft:{entries[i]}|{a}|{b}")
        }
    }
}
'''
else:
    source='''module snow_support_fixture
const UP:i32=1
const SURVIVE_SNOW_LAYER:i32=1
const SHAPE_SURVIVE_OR_AIR:i32=1
pub struct Ids{air_state:u32=0u32}
pub struct Facts{ids:Ids=Ids{}}
impl Facts{
    pub fn in_cannot_support_snow_layer(self,state:u32)->bool{return self.ids.air_state==0u32 and (state==1u32 or state==2u32)}
    pub fn in_support_override_snow_layer(self,state:u32)->bool{return self.ids.air_state==0u32 and state>=3u32 and state<=5u32}
    pub fn is(self,state:u32,block:u32)->bool{return self.ids.air_state==0u32 and state>=11u32 and state<=18u32 and block==20u32}
    pub fn get_int(self,state:u32,_name:String)->i32?{return if self.ids.air_state==0u32 and state>=11u32 and state<=18u32{some(i32.wrap(state)-10)}else{none}}
}
pub struct Env{facts:Facts=Facts{}}
pub struct Level{below:u32=0u32}
impl Level{
    pub fn state(self,_f:Facts,_x:i32,y:i32,_z:i32)->u32 ! String{
        if y!=-1{panic("unexpected support read")}
        return self.below
    }
}
fn collision_face_full_at(_f:Facts,_r:Level,state:u32,_x:i32,_y:i32,_z:i32,d:i32)->bool{
    if d!=UP{panic("unexpected face")}
    return state==1u32 or state==2u32 or state==6u32 or state==7u32 or state==9u32
}
fn can_survive(e:Env,r:Level,_state:u32,x:i32,y:i32,z:i32)->bool ! String{
    let Env{facts:f,..}=e
    let kind=SURVIVE_SNOW_LAYER
    let block=20u32
'''+branch('SURVIVE_SNOW_LAYER',s)+'''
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
    for state in 20u32..28u32{
        for direction in 0..6{
            for below in 0u32..19u32{
                let level=Level{below:below}
                let result=try shape_as(e,level,state,0,0,0)
                println("{state}|{direction}|{below}|{result}")
            }
        }
    }
}
'''
(p/'src/snow_support_fixture.calx').write_text(source)
PY
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/snow_support_fixture.calx -o fixture >&2
if [[ ${3:-} == --owners ]]; then LC_ALL=C ./fixture | sort; else ./fixture; fi
