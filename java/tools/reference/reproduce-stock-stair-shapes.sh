#!/usr/bin/env bash
# usage: bash reproduce-stock-stair-shapes.sh <native checkout> <compiler> [--owners]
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
def helper(name,txt):return re.search(r'^(?:pub )?fn '+name+r'\b.*?\n\}',txt,re.M|re.S).group().replace('<R: BlockAccess + RandomSource>','').replace('<R: BlockAccess + RandomSource>','').replace('<R: BlockAccess>','').replace('r: mut R','r: mut Level').replace('r: mut R','r: mut Level').replace('r: R','r: Level').replace('! Thrown','! String')
if sys.argv[2]=='--owners':
    f=(p/'block_facts.calx').read_text(); b=(p/'builtin.calx').read_text()
    names=re.search(r'^        5 => (\[.*\]),$',b,re.M).group(1)
    source='module stair_fixture\n'+'\n'.join(helper(n,f) for n in ['class_names','shape_classes','survive_classes'])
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
        if a=="StairBlock"{
            println("minecraft:{entries[i]}|{a}|{b}")
        }
    }
}
'''
else:
    source='''module stair_fixture
const SHAPE_STAIR:i32=1
const DOWN:i32=0
const UP:i32=1
const EAST:i32=5
const WEST:i32=4
const WATER_FLUID:i32=1
pub struct Facts{dummy:u32=0u32}
impl Facts{
    pub fn block(self,state:u32)->u32{return state+self.dummy}
    pub fn is_a(self,state:u32,name:str)->bool{return self.dummy==0u32 and name=="StairBlock" and state!=0u32}
    pub fn state_facing(self,state:u32)->i32{return 2+i32.wrap((state-self.dummy-1u32)%8u32)/2}
    pub fn get_name(self,state:u32,_name:String)->String?{return some(if (state-self.dummy)%2u32==1u32{String("bottom")}else{String("top")})}
    pub fn state_waterlogged(self,state:u32)->bool{return self.dummy==0u32 and state>8u32}
    pub fn with_name(self,state:u32,_name:String,value:String)->u32 ! String{
        let v=if value=="straight"{0u32}else if value=="outer_left"{1u32}else if value=="outer_right"{2u32}else if value=="inner_left"{3u32}else{4u32}
        return state+self.dummy+16u32*v
    }
}
pub struct Env{facts:Facts=Facts{}}
pub struct Level{neighbors:List<u32>,water:i32=0}
impl Level{
    pub fn state(self,_f:Facts,x:i32,y:i32,z:i32)->u32 ! String{
        if y!=0{panic("unexpected y")}
        let i=if z==-1{0}else if z==1{1}else if x==-1{2}else if x==1{3}else{panic("unexpected neighbor")}
        return self.neighbors[usize.wrap(i)]
    }
    pub fn schedule_fluid(mut self,fluid:i32,x:i32,y:i32,z:i32){if fluid!=WATER_FLUID or x!=0 or y!=0 or z!=0{panic("invalid schedule")};self.water+=1}
}
fn step_x(d:i32)->i32{return if d==4{-1}else if d==5{1}else{0}}
fn step_z(d:i32)->i32{return if d==2{-1}else if d==3{1}else{0}}
fn opposite(d:i32)->i32{return d^1}
fn clockwise(d:i32)->i32{return if d==2{5}else if d==5{3}else if d==3{4}else{2}}
fn direction_value(_f:Facts,_state:u32,_name:String)->i32 ! String{panic("missing facing")}
'''+helper('facing_of',s)+'\n'+helper('axis_x',sh)+'\n'+helper('takes_shape',sh)+'\n'+helper('stairs_shape',sh)+'''
fn shape_as(e:Env,r:mut Level,state:u32,x:i32,y:i32,z:i32,d:i32)->u32 ! String{
    let Env{facts:f,..}=e
    let kind=SHAPE_STAIR
'''+branch('SHAPE_STAIR',sh)+'''
    return state
}
pub fn main() ! String{
    let e=Env{}
    for state in 1u32..17u32{
        for n in 0u32..9u32{for s in 0u32..9u32{for w in 0u32..9u32{for a in 0u32..9u32{
            var level=Level{neighbors:[n,s,w,a]}
            let result=try shape_as(e,mut level,state,0,0,0,2)
            println("{state}|{n}|{s}|{w}|{a}|{result}|{level.water}")
        }}}}
        for d in 0..2{
            var level=Level{neighbors:[0u32,0u32,0u32,0u32]}
            let result=try shape_as(e,mut level,state,0,0,0,d)
            println("V|{state}|{d}|{result}|{level.water}")
        }
    }
}
'''
(p/'src/stair_fixture.calx').write_text(source)
PY
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/stair_fixture.calx -o fixture >&2
if [[ ${3:-} == --owners ]]; then LC_ALL=C ./fixture | sort; else ./fixture; fi
