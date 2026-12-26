#!/usr/bin/env bash
# usage: bash reproduce-stock-wall-shapes.sh <native checkout> <compiler> [--owners]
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
    source='module wall_fixture\n'+'\n'.join(helper(n,f) for n in ['class_names','shape_classes','survive_classes'])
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
        if a=="WallBlock"{
            println("minecraft:{entries[i]}|{a}|{b}")
        }
    }
}
'''
else:
    source='''module wall_fixture
const SHAPE_WALL:i32=1
const DOWN:i32=0
const UP:i32=1
const NORTH:i32=2
const EAST:i32=5
const SOUTH:i32=3
const WEST:i32=4
const WATER_FLUID:i32=1
pub struct Facts{dummy:u32=0u32}
impl Facts{
    pub fn block(self,state:u32)->u32{return state+self.dummy}
    pub fn state_waterlogged(self,state:u32)->bool{return self.dummy==0u32 and state>=262u32}
    pub fn get_name(self,state:u32,name:String)->String?{
        let code=state-self.dummy-100u32
        let p=if name=="north"{1u32}else if name=="east"{3u32}else if name=="south"{9u32}else if name=="west"{27u32}else{panic("bad side")}
        let v=(code/p)%3u32
        return some(if v==0u32{String("none")}else if v==1u32{String("low")}else{String("tall")})
    }
    pub fn with_name(self,state:u32,name:String,value:String)->u32 ! String{
        let code=state-self.dummy-100u32
        let p=if name=="north"{1u32}else if name=="east"{3u32}else if name=="south"{9u32}else if name=="west"{27u32}else{panic("bad side")}
        let v=if value=="none"{0u32}else if value=="low"{1u32}else{2u32}
        return state-(code/p)%3u32*p+v*p
    }
    pub fn is_a(self,state:u32,name:str)->bool{return self.dummy==0u32 and name=="WallBlock" and (state==10u32 or state==11u32)}
    pub fn get_bool(self,state:u32,name:str)->bool{return self.dummy==0u32 and name=="up" and (state==11u32 or (state>=100u32 and (state-100u32)%162u32>=81u32))}
    pub fn with_bool(self,state:u32,name:str,value:bool)->u32 ! String{
        if name!="up"{panic("bad post property")};let code=state-self.dummy-100u32
        return state-((code/81u32)%2u32)*81u32+(if value{81u32}else{0u32})
    }
    pub fn in_wall_post_override(self,state:u32)->bool{return self.dummy==0u32 and state==12u32}
}
pub struct Env{facts:Facts=Facts{}}
pub struct Level{above:u32=0u32,cover:u32=0u32,joined:bool=false,water:i32=0}
impl Level{
    pub fn state(self,_f:Facts,x:i32,y:i32,z:i32)->u32 ! String{if x!=0 or y!=1 or z!=0{panic("unexpected wall neighbor")};return self.above}
    pub fn schedule_fluid(mut self,fluid:i32,x:i32,y:i32,z:i32){if fluid!=WATER_FLUID or x!=0 or y!=0 or z!=0{panic("invalid schedule")};self.water+=1}
}
fn step_x(d:i32)->i32{return if d==WEST{-1}else if d==EAST{1}else{0}}
fn step_z(d:i32)->i32{return if d==NORTH{-1}else if d==SOUTH{1}else{0}}
fn opposite(d:i32)->i32{return d^1}
fn direction_property(d:i32)->String{return if d==NORTH{String("north")}else if d==EAST{String("east")}else if d==SOUTH{String("south")}else{String("west")}}
fn wall_cover_at(_f:Facts,r:Level,state:u32,x:i32,y:i32,z:i32)->u32{if state!=r.above or x!=0 or y!=1 or z!=0{panic("unexpected cover position")};return r.cover}
fn wall_connects(_f:Facts,r:Level,state:u32,x:i32,y:i32,z:i32,d:i32)->bool ! String{
    if x!=step_x(opposite(d)) or y!=0 or z!=step_z(opposite(d)){panic("unexpected join position")};return r.joined and state==1u32
}
'''+helper('wall_side',sh)+'''
fn shape_as(e:Env,r:mut Level,state:u32,x:i32,y:i32,z:i32,d:i32,neighbour:u32)->u32 ! String{
    let Env{facts:f,..}=e
    let kind=SHAPE_WALL
'''+branch('SHAPE_WALL',sh)+'''
    return state
}
pub fn main() ! String{
    let e=Env{}
    for state in 100u32..424u32{
        for d in 0..6{
            for cover in 0u32..32u32{
                for above in [0u32,11u32,12u32]{for j in 0u32..2u32{
                    var r=Level{above:above,cover:cover,joined:j==1u32}
                    let result=try shape_as(e,mut r,state,0,0,0,d,if d==UP{above}else{j})
                    println("{state}|{d}|{cover}|{above}|{j}|{result}|{r.water}")
                }}
            }
        }
    }
}
'''
(p/'src/wall_fixture.calx').write_text(source)
PY
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/wall_fixture.calx -o fixture >&2
if [[ ${3:-} == --owners ]]; then LC_ALL=C ./fixture | sort; else ./fixture; fi
