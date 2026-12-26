#!/usr/bin/env bash
# usage: bash reproduce-stock-pressure-plate-support.sh <native checkout> <compiler> [--owners]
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
    source='module pressure_plate_fixture\n'+'\n'.join(helper(n,f) for n in ['class_names','shape_classes','survive_classes'])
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
        if a=="BasePressurePlateBlock" and b=="BasePressurePlateBlock"{
            println("minecraft:{entries[i]}|{a}|{b}")
        }
    }
}
'''
else:
    source='''module pressure_plate_fixture
const SURVIVE_PRESSURE_PLATE:i32=1
const SHAPE_DOWN_SURVIVE:i32=1
const DOWN:i32=0
const UP:i32=1
const CENTER:i32=1
const RIGID:i32=2
pub struct Ids{air_state:u32=0u32}
pub struct Facts{ids:Ids=Ids{}}
impl Facts{
    pub fn in_unstable_bottom_center(self,_state:u32)->bool{return self.ids.air_state!=0u32}
}
pub struct Env{facts:Facts=Facts{}}
pub struct Level{below:u32=0u32,checks:i32=0}
impl Level{
    pub fn state(self,_f:Facts,x:i32,y:i32,z:i32)->u32 ! String{
        if x!=0 or z!=0 or y!=-1{panic("unexpected support location")};return self.below
    }
}
fn sturdy_face(_f:Facts,_r:Level,state:u32,_x:i32,_y:i32,_z:i32,face:i32,support:i32)->bool{
    if face!=UP{panic("unexpected face")}
    if support==RIGID{return state==1u32 or state==2u32}
    if support==CENTER{return state==1u32 or state==3u32}
    panic("unexpected support type")
}
'''+helper('sturdy_there',s)+'\n'+helper('supports_center',s)+'''
fn can_survive(e:Env,r:Level,_state:u32,x:i32,y:i32,z:i32)->bool ! String{
    let Env { facts: f, .. } = e
    if f.ids.air_state!=0u32{panic("invalid mock air")}
    let kind=SURVIVE_PRESSURE_PLATE
'''+branch('SURVIVE_PRESSURE_PLATE',s)+'''
    return false
}
fn shape_as(e:Env,r:Level,state:u32,x:i32,y:i32,z:i32,d:i32)->u32 ! String{
    let Env{facts:f,..}=e
    let kind=SHAPE_DOWN_SURVIVE
'''+branch('SHAPE_DOWN_SURVIVE',sh)+'''
    return state
}
pub fn main() ! String{
    let e=Env{}
    for state in 20u32..82u32{
        for direction in 0..6{
            for below in 0u32..5u32{
                let level=Level{below:below}
                let result=try shape_as(e,level,state,0,0,0,direction)
                println("{state}|{direction}|{below}|{result}")
            }
        }
    }
}
'''
(p/'src/pressure_plate_fixture.calx').write_text(source)
PY
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/pressure_plate_fixture.calx -o fixture >&2
if [[ ${3:-} == --owners ]]; then LC_ALL=C ./fixture | sort; else ./fixture; fi
