#!/usr/bin/env bash
# usage: bash reproduce-stock-fence-pane-shapes.sh <native checkout> <compiler> [--owners]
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
    source='module fence_pane_fixture\n'+'\n'.join(helper(n,f) for n in ['class_names','shape_classes','survive_classes'])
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
        if a=="FenceBlock" or a=="IronBarsBlock"{
            println("minecraft:{entries[i]}|{a}|{b}")
        }
    }
}
'''
else:
    source='''module fence_pane_fixture
const SHAPE_FENCE:i32=1
const SHAPE_IRON_BARS:i32=2
const DOWN:i32=0
const UP:i32=1
const FULL:i32=0
const WATER_FLUID:i32=1
pub struct Blocks{dummy:u32=0u32}
impl Blocks{
    pub fn name(self,state:u32)->String{
        if self.dummy!=0u32{panic("bad block codec")}
        return if state==4u32{String("minecraft:barrier")}else if state==5u32{String("minecraft:pumpkin")}else if state==13u32{String("minecraft:carved_pumpkin")}else{String("minecraft:ordinary")}
    }
}
pub struct Codec{blocks:Blocks=Blocks{}}
pub struct Facts{codec:Codec=Codec{}}
impl Facts{
    pub fn block(self,state:u32)->u32{return state+self.codec.blocks.dummy}
    pub fn is_a(self,state:u32,name:str)->bool{
        return self.codec.blocks.dummy==0u32 and ((name=="LeavesBlock" and state==2u32) or (name=="FenceGateBlock" and (state==8u32 or state==9u32)) or (name=="IronBarsBlock" and state==10u32))
    }
    pub fn in_shulker_boxes(self,state:u32)->bool{return self.codec.blocks.dummy==0u32 and state==3u32}
    pub fn in_fences_tag(self,state:u32)->bool{return self.codec.blocks.dummy==0u32 and (state==6u32 or state==7u32)}
    pub fn in_wooden_fences(self,state:u32)->bool{return self.codec.blocks.dummy==0u32 and (state==6u32 or (state>=64u32 and state<96u32))}
    pub fn in_walls_tag(self,state:u32)->bool{return self.codec.blocks.dummy==0u32 and state==11u32}
    pub fn state_facing(self,state:u32)->i32{return if self.codec.blocks.dummy==0u32 and state==8u32{2}else{5}}
    pub fn state_waterlogged(self,state:u32)->bool{return self.codec.blocks.dummy==0u32 and state%32u32>=16u32}
    pub fn with_bool(self,state:u32,name:String,value:bool)->u32 ! String{
        if self.codec.blocks.dummy!=0u32{panic("invalid facts")}
        let bit=1u32 << (if name=="north"{0}else if name=="south"{1}else if name=="west"{2}else if name=="east"{3}else{panic("invalid direction")})
        return if value{state|bit}else{state&(~bit)}
    }
}
pub struct Env{facts:Facts=Facts{}}
pub struct Level{water:i32=0}
impl Level{
    pub fn schedule_fluid(mut self,fluid:i32,x:i32,y:i32,z:i32){if fluid!=WATER_FLUID or x!=0 or y!=0 or z!=0{panic("invalid schedule")};self.water+=1}
}
fn step_x(d:i32)->i32{return if d==4{-1}else if d==5{1}else{0}}
fn step_y(d:i32)->i32{return if d==DOWN{-1}else if d==UP{1}else{0}}
fn step_z(d:i32)->i32{return if d==2{-1}else if d==3{1}else{0}}
fn opposite(d:i32)->i32{return d^1}
fn clockwise(d:i32)->i32{return if d==2{5}else if d==5{3}else if d==3{4}else{2}}
fn axis_x(d:i32)->bool{return d>=4}
fn direction_property(d:i32)->String{return if d==2{String("north")}else if d==3{String("south")}else if d==4{String("west")}else{String("east")}}
fn direction_value(_f:Facts,_state:u32,_name:String)->i32 ! String{panic("missing facing")}
fn sturdy_face(_f:Facts,_r:Level,state:u32,x:i32,y:i32,z:i32,face:i32,support:i32)->bool{
    if x!=step_x(opposite(face)) or y!=step_y(opposite(face)) or z!=step_z(opposite(face)) or support!=FULL{panic("unexpected face")}
    return (state>=1u32 and state<=5u32) or state==13u32
}
'''+helper('facing_of',s)+'\n'+helper('exception_for_connection',sh)+'''
fn shape_as(e:Env,r:mut Level,state:u32,x:i32,y:i32,z:i32,d:i32,neighbour:u32)->u32 ! String{
    let Env{facts:f,..}=e
    let kind=if state<128u32{SHAPE_FENCE}else{SHAPE_IRON_BARS}
'''+branch('SHAPE_FENCE',sh)+'\n'+branch('SHAPE_IRON_BARS',sh)+'''
    return state
}
pub fn main() ! String{
    let e=Env{}
    for state in 64u32..160u32{
        for direction in 0..6{
            for neighbour in 0u32..14u32{
                var level=Level{}
                let result=try shape_as(e,mut level,state,0,0,0,direction,neighbour)
                println("{state}|{direction}|{neighbour}|{result}|{level.water}")
            }
        }
    }
}
'''
(p/'src/fence_pane_fixture.calx').write_text(source)
PY
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/fence_pane_fixture.calx -o fixture >&2
if [[ ${3:-} == --owners ]]; then LC_ALL=C ./fixture | sort; else ./fixture; fi
