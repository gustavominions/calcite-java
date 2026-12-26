#!/usr/bin/env bash
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src,cache,tmp}
for file in worldgen/shapes world/block_facts registry/builtin; do
    git -C "$repo" show "$revision:src/$file.calx" > "$work/${file##*/}.calx"
done
python3 - "$work" "${3:-}" <<'PY'
import re,sys
from pathlib import Path
p=Path(sys.argv[1]);sh=(p/'shapes.calx').read_text();f=(p/'block_facts.calx').read_text();b=(p/'builtin.calx').read_text()
def helper(name,txt):return re.search(r'^(?:pub )?fn '+name+r'\b.*?\n\}',txt,re.M|re.S).group().replace('<R: BlockAccess>','').replace('r: R','r: Level').replace('! Thrown','! String')
if sys.argv[2]=='--owners':
    names=re.search(r'^        5 => (\[.*\]),$',b,re.M).group(1)
    source='module concrete_fixture\n'+'\n'.join(helper(n,f) for n in ['class_names','shape_classes'])
    source+='\nfn blocks()->List<String>{return '+names+'}\n'
    source+='''
pub fn main(){
    let names=class_names();let entries=blocks();let shape=shape_classes()
    for i in 0..entries.len(){if names[usize(shape[i])]=="ConcretePowderBlock"{println("minecraft:{entries[i]}")}}
}
'''
else:
    branch=re.search(r'^    if kind == SHAPE_CONCRETE_POWDER \{.*?\n    \}',sh,re.M|re.S).group().replace('return try shape_as(e, mut r, SHAPE_FALLING, state, x, y, z, d, neighbour)','return state')
    source='''module concrete_fixture
const UP:i32=1
const NORTH:i32=2
const SOUTH:i32=3
const WEST:i32=4
const EAST:i32=5
const FULL:i32=0
const SHAPE_CONCRETE_POWDER:i32=1
pub struct Facts{dummy:u32=0u32}
impl Facts{
    pub fn fluid_in(self,state:u32,fluid:str)->bool{return self.dummy==0u32 and fluid=="minecraft:water" and (state==1u32 or state==2u32 or state==3u32)}
    pub fn default_state(self,block:u32)->u32{return self.dummy+block}
}
pub struct Env{facts:Facts=Facts{}}
pub struct Level{mask:u32=0u32,below:u32=0u32}
impl Level{
    pub fn state(self,_f:Facts,x:i32,y:i32,z:i32)->u32 ! String{
        if y==-1{return self.below}
        let d=if y==1{UP}else if z==-1{NORTH}else if z==1{SOUTH}else if x==-1{WEST}else if x==1{EAST}else{panic("bad neighbor")}
        return (self.mask>>((d-1)*2))&3u32
    }
}
fn opposite(d:i32)->i32{return d^1}
fn step_x(d:i32)->i32{return if d==4{-1}else if d==5{1}else{0}}
fn step_y(d:i32)->i32{return if d==0{-1}else if d==1{1}else{0}}
fn step_z(d:i32)->i32{return if d==2{-1}else if d==3{1}else{0}}
fn sturdy_face(_f:Facts,_r:Level,state:u32,x:i32,y:i32,z:i32,face:i32,support:i32)->bool{
    if support!=FULL or x!=step_x(opposite(face)) or y!=step_y(opposite(face)) or z!=step_z(opposite(face)){panic("wrong water face")}
    return state==2u32
}
fn concrete_of(f:Facts,powder:u32)->u32 ! String{return powder+100u32+f.dummy}
'''+helper('touches_liquid',sh)+'''
fn shape_contact(e:Env,r:Level,state:u32,x:i32,y:i32,z:i32)->u32 ! String{
    let Env{facts:f,..}=e
    let block=state
    let kind=SHAPE_CONCRETE_POWDER
'''+branch+'''
    return state
}
pub fn main() ! String{
    let e=Env{}
    for state in 20u32..36u32{
        for mask in 0u32..1024u32{
            for below in 0u32..2u32{
                let r=Level{mask:mask,below:below}
                let next=try shape_contact(e,r,state,0,0,0)
                println("{state}|{mask}|{below}|{next}")
            }
        }
    }
}
'''
(p/'src/concrete_fixture.calx').write_text(source)
PY
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/concrete_fixture.calx -o fixture >&2
if [[ ${3:-} == --owners ]]; then LC_ALL=C ./fixture | sort; else ./fixture; fi
