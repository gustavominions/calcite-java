#!/usr/bin/env bash
# usage: bash reproduce-stock-cocoa-support.sh <native checkout> <compiler> [--owners]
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
    source='module cocoa_support_fixture\n'+'\n'.join(helper(n,f) for n in ['class_names','shape_classes','survive_classes'])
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
        if a=="CocoaBlock"{
            println("minecraft:{entries[i]}|{a}|{b}")
        }
    }
}
'''
else:
    source='''module cocoa_support_fixture
const SURVIVE_COCOA:i32=1
const SHAPE_COCOA:i32=1
pub struct Ids{air_state:u32=0u32}
pub struct Facts{ids:Ids=Ids{}}
impl Facts{
    pub fn state_facing(self,state:u32)->i32{return 2+i32.wrap(state-self.ids.air_state-20u32)%4}
    pub fn in_supports_cocoa(self,state:u32)->bool{return self.ids.air_state==0u32 and state<=4u32 and state>=1u32}
}
pub struct Env{facts:Facts=Facts{}}
pub struct Level{below:u32=0u32,face:i32=0}
impl Level{
    pub fn state(self,_f:Facts,x:i32,y:i32,z:i32)->u32 ! String{
        let d=self.face
        if x!=step_x(d) or y!=0 or z!=step_z(d){panic("unexpected cocoa support location")}
        return self.below
    }
}
fn step_x(d:i32)->i32{return if d==4{-1}else if d==5{1}else{0}}
fn step_z(d:i32)->i32{return if d==2{-1}else if d==3{1}else{0}}
fn direction_value(_f:Facts,_state:u32,_name:String)->i32 ! String{panic("missing registered facing")}
'''+helper('facing_of',s)+'''
fn can_survive(e:Env,r:Level,state:u32,x:i32,y:i32,z:i32)->bool ! String{
    let Env{facts:f,..}=e
    let kind=SURVIVE_COCOA
'''+branch('SURVIVE_COCOA',s)+'''
    return false
}
fn shape_as(e:Env,r:Level,state:u32,x:i32,y:i32,z:i32,d:i32)->u32 ! String{
    let Env{facts:f,..}=e
    let kind=SHAPE_COCOA
'''+branch('SHAPE_COCOA',sh)+'''
    return state
}
pub fn main() ! String{
    let e=Env{}
    for state in 20u32..32u32{
        for direction in 0..6{
            for below in 0u32..8u32{
                let level=Level{below:below,face:e.facts.state_facing(state)}
                let result=try shape_as(e,level,state,0,0,0,direction)
                println("{state}|{direction}|{below}|{result}")
            }
        }
    }
}
'''
(p/'src/cocoa_support_fixture.calx').write_text(source)
PY
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/cocoa_support_fixture.calx -o fixture >&2
if [[ ${3:-} == --owners ]]; then LC_ALL=C ./fixture | sort; else ./fixture; fi
