#!/usr/bin/env bash
# usage: bash reproduce-stock-diode-support.sh <native checkout> <compiler> [--owners]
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
    source='module diode_support_fixture\n'+'\n'.join(helper(n,f) for n in ['class_names','shape_classes','survive_classes'])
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
        if (a=="RepeaterBlock" or a=="ComparatorBlock") and b=="DiodeBlock"{
            println("minecraft:{entries[i]}|{a}|{b}")
        }
    }
}
'''
else:
    source='''module diode_support_fixture
const SHAPE_REPEATER:i32=1
const SHAPE_COMPARATOR:i32=2
const DOWN:i32=0
const UP:i32=1
const RIGID:i32=2
pub struct Ids{air_state:u32=0u32}
pub struct Facts{ids:Ids=Ids{}}
impl Facts{
    pub fn state_facing(self,state:u32)->i32{return 2+i32.wrap((state-self.ids.air_state-20u32)%8u32)/2}
    pub fn with_bool(self,state:u32,name:str,value:bool)->u32 ! String{
        if name!="locked"{panic("unexpected property")}
        return state-state%2u32+(if value{1u32}else{self.ids.air_state})
    }
}
pub struct Env{facts:Facts=Facts{}}
pub struct Level{rigid:bool=false,locked:bool=false}
fn direction_value(_f:Facts,_state:u32,_name:String)->i32 ! String{panic("missing facing")}
fn sturdy_face(_f:Facts,r:Level,_state:u32,x:i32,y:i32,z:i32,face:i32,support:i32)->bool{
    if x!=0 or y!=-1 or z!=0 or face!=UP or support!=RIGID{panic("unexpected support query")};return r.rigid
}
fn repeater_locked(_f:Facts,r:Level,_state:u32,_x:i32,_y:i32,_z:i32)->bool ! String{return r.locked}
fn axis_of(d:i32)->i32{return d/2}
'''+helper('facing_of',s)+'''
fn shape_as(e:Env,r:Level,state:u32,x:i32,y:i32,z:i32,d:i32,neighbour:u32)->u32 ! String{
    let Env{facts:f,..}=e
    let kind=if state<28u32{SHAPE_REPEATER}else{SHAPE_COMPARATOR}
'''+branch('SHAPE_REPEATER',sh)+'\n'+branch('SHAPE_COMPARATOR',sh)+'''
    return state
}
pub fn main() ! String{
    let e=Env{}
    for state in 20u32..36u32{
        for direction in 0..6{
            for rigid in [false,true]{
                for locked in [false,true]{
                    let level=Level{rigid:rigid,locked:locked}
                    let result=try shape_as(e,level,state,0,0,0,direction,0u32)
                    println("{state}|{direction}|{if rigid{1}else{0}}|{if locked{1}else{0}}|{result}")
                }
            }
        }
    }
}
'''
(p/'src/diode_support_fixture.calx').write_text(source)
PY
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/diode_support_fixture.calx -o fixture >&2
if [[ ${3:-} == --owners ]]; then LC_ALL=C ./fixture | sort; else ./fixture; fi
