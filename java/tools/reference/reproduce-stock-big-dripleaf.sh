#!/usr/bin/env bash
# usage: bash reproduce-stock-big-dripleaf.sh <native checkout> <compiler> [--owners]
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
    source='module big_dripleaf_fixture\n'+'\n'.join(helper(n,f) for n in ['class_names','shape_classes','survive_classes'])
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
        if a=="BigDripleafBlock" or a=="BigDripleafStemBlock"{
            println("minecraft:{entries[i]}|{a}|{b}")
        }
    }
}
'''
else:
    source='''module big_dripleaf_fixture
const SURVIVE_BIG_DRIPLEAF:i32=1
const SURVIVE_BIG_DRIPLEAF_STEM:i32=2
const SHAPE_BIG_DRIPLEAF:i32=1
const SHAPE_BIG_DRIPLEAF_STEM:i32=2
const DOWN:i32=0
const UP:i32=1
const WATER_FLUID:i32=1
pub struct Ids{air_state:u32=0u32,big_dripleaf:u32=10u32,big_dripleaf_stem:u32=11u32}
pub struct Facts{ids:Ids=Ids{}}
impl Facts{
    pub fn block(self,state:u32)->u32{return if state>=200u32{self.ids.big_dripleaf_stem}else if state>=100u32{self.ids.big_dripleaf}else{state}}
    pub fn is(self,state:u32,block:u32)->bool{return self.block(state)==block}
    pub fn in_supports_big_dripleaf(self,state:u32)->bool{return self.block(state)==1u32}
    pub fn state_waterlogged(self,state:u32)->bool{return self.block(state)>=10u32 and state%2u32==1u32}
    pub fn default_state(self,block:u32)->u32{return if block==self.ids.big_dripleaf_stem{200u32}else{100u32}}
    pub fn get_name(self,state:u32,name:String)->String?{
        if self.block(state)!=self.ids.big_dripleaf{panic("expected leaf")}
        let v=if name=="facing"{((state-100u32)%8u32)/2u32}else if name=="waterlogged"{state%2u32}else{panic("unexpected property")}
        return some(if v==0u32{String("0")}else if v==1u32{String("1")}else if v==2u32{String("2")}else{String("3")})
    }
    pub fn try_name(self,state:u32,name:String,value:String)->u32{
        if self.block(state)!=self.ids.big_dripleaf_stem{panic("expected stem")}
        let v=if value=="0"{0u32}else if value=="1"{1u32}else if value=="2"{2u32}else{3u32}
        if name=="facing"{return 200u32+v*2u32+state%2u32}
        if name=="waterlogged"{return state-state%2u32+v}
        panic("unexpected copy property")
    }
}
pub struct Env{facts:Facts=Facts{}}
pub struct Level{below:u32=0u32,above:u32=0u32,water:i32=0,block_tick:i32=0}
impl Level{
    pub fn state(self,_f:Facts,x:i32,y:i32,z:i32)->u32 ! String{
        if x!=0 or z!=0{panic("unexpected support location")}
        if y==-1{return self.below}
        if y==1{return self.above}
        panic("unexpected support height")
    }
    pub fn schedule_fluid(mut self,fluid:i32,_x:i32,_y:i32,_z:i32){if fluid!=WATER_FLUID{panic("unexpected fluid")}; self.water+=1}
    pub fn schedule_block(mut self,block:u32,_x:i32,_y:i32,_z:i32,delay:i32,priority:i32){
        if block!=11u32 or delay!=1 or priority!=0{panic("unexpected stem tick")}
        self.block_tick+=1
    }
}
'''+helper('tick_water',sh)+'\n'+helper('copy_properties',sh)+'''
fn can_survive(e:Env,r:Level,state:u32,x:i32,y:i32,z:i32)->bool ! String{
    let Env{facts:f,..}=e
    let block=f.block(state)
    let kind=if block==f.ids.big_dripleaf{SURVIVE_BIG_DRIPLEAF}else{SURVIVE_BIG_DRIPLEAF_STEM}
'''+branch('SURVIVE_BIG_DRIPLEAF',s)+'\n'+branch('SURVIVE_BIG_DRIPLEAF_STEM',s)+'''
    return false
}
fn shape_as(e:Env,r:mut Level,state:u32,x:i32,y:i32,z:i32,d:i32,neighbour:u32)->u32 ! String{
    let Env{facts:f,..}=e
    let block=f.block(state)
    let kind=if block==f.ids.big_dripleaf{SHAPE_BIG_DRIPLEAF}else{SHAPE_BIG_DRIPLEAF_STEM}
'''+branch('SHAPE_BIG_DRIPLEAF',sh)+'\n'+branch('SHAPE_BIG_DRIPLEAF_STEM',sh)+'''
    return state
}
pub fn main() ! String{
    let e=Env{}
    for i in 0u32..40u32{
        let state=if i<32u32{100u32+i}else{200u32+i-32u32}
        for direction in 0..6{
            for below in [0u32,1u32,2u32,100u32,200u32]{
                for above in [0u32,2u32,100u32,200u32]{
                    var level=Level{below:below,above:above}
                    let result=try shape_as(e,mut level,state,0,0,0,direction,above)
                    println("{state}|{direction}|{below}|{above}|{result}|{level.water}|{level.block_tick}")
                }
            }
        }
    }
}
'''
(p/'src/big_dripleaf_fixture.calx').write_text(source)
PY
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/big_dripleaf_fixture.calx -o fixture >&2
if [[ ${3:-} == --owners ]]; then LC_ALL=C ./fixture | sort; else ./fixture; fi
