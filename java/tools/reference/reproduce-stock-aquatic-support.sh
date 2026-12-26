#!/usr/bin/env bash
# usage: bash reproduce-stock-aquatic-support.sh <native checkout> <compiler> <server bundle> [--tags]
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2"); bundle=$(realpath "$3")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src,cache,tmp}
git -C "$repo" show "$revision:src/worldgen/survive.calx" > "$work/survive.calx"
git -C "$repo" show "$revision:src/worldgen/shapes.calx" > "$work/shapes.calx"
python3 - "$work" "$bundle" <<'PY'
import io,json,re,sys,zipfile
from pathlib import Path
p=Path(sys.argv[1]);s=(p/'survive.calx').read_text();sh=(p/'shapes.calx').read_text()
def branch(name,txt):return re.search(r'^    if kind == '+name+r' \{.*?\n    \}',txt,re.M|re.S).group()
def helper(name,txt):return re.search(r'^(?:pub )?fn '+name+r'\b.*?\n\}',txt,re.M|re.S).group().replace('<R: BlockAccess + RandomSource>','').replace('r: mut R','r: mut Level')
with zipfile.ZipFile(sys.argv[2]) as outer:
    v=[n for n in outer.namelist() if n.startswith('META-INF/versions/') and n.endswith('.jar')][0]
    with zipfile.ZipFile(io.BytesIO(outer.read(v))) as jar:
        vals=json.loads(jar.read('data/minecraft/tags/block/cannot_support_seagrass.json'))['values']
        assert all(isinstance(v,str) and v.startswith('minecraft:') for v in vals)
        (p/'tags.tsv').write_text('\n'.join(sorted(vals))+'\n')
source='''module aquatic_support_fixture
const UP:i32=1
const DOWN:i32=0
const FULL:i32=0
const WATER_FLUID:i32=1
const SURVIVE_VEGETATION:i32=1
const SURVIVE_TALL_SEAGRASS:i32=2
const SURVIVE_SEA_PICKLE:i32=3
const PLACE_ON_SEAGRASS:i32=1
const SHAPE_SEAGRASS:i32=1
const SHAPE_DOUBLE_PLANT:i32=2
const SHAPE_SEA_PICKLE:i32=3
pub struct Ids{air_state:u32=0u32}
pub struct Facts{ids:Ids=Ids{},tall:u32=2u32,magma:u32=8u32}
impl Facts{
    pub fn block(self,state:u32)->u32{return if state==self.tall or state==3u32 or state==6u32{self.tall}else{state}}
    pub fn is(self,state:u32,block:u32)->bool{return self.block(state)==block}
    pub fn get_name(self,state:u32,key:str)->String?{
        if key!="half"{panic("unexpected property")}
        if self.block(state)!=self.tall{return none}
        return some(if state==3u32{String("upper")}else{String("lower")})
    }
    pub fn in_cannot_support_seagrass(self,state:u32)->bool{return state==self.magma}
    pub fn fluid_in(self,state:u32,fluid:str)->bool{
        if fluid!="minecraft:water"{panic("unexpected fluid")}
        return state==1u32 or self.block(state)==self.tall or state==5u32
    }
    pub fn fluid_amount(self,state:u32)->i32{
        return if state==6u32{7}else{if self.fluid_in(state,"minecraft:water"){8}else{0}}
    }
    pub fn state_waterlogged(self,state:u32)->bool{return state==5u32 and self.fluid_in(state,"minecraft:water")}
}
pub struct Env{facts:Facts=Facts{}}
pub struct Level{below:u32=0u32,plant:u32=0u32,water:i32=0}
impl Level{
    pub fn state(self,_f:Facts,_x:i32,y:i32,_z:i32)->u32 ! String{
        if y==-1{return self.below}
        if y==0{return self.plant}
        panic("unexpected support read")
    }
    pub fn schedule_fluid(mut self,fluid:i32,_x:i32,_y:i32,_z:i32){
        if fluid!=WATER_FLUID{panic("unexpected schedule")}
        self.water+=1
    }
}
fn sturdy_face(_f:Facts,_r:Level,state:u32,_x:i32,_y:i32,_z:i32,face:i32,support:i32)->bool{
    if face!=UP or support!=FULL{panic("unexpected support query")}
    return state==7u32 or state==8u32 or state==12u32
}
fn collision_top_any_at(_f:Facts,_r:Level,state:u32,_x:i32,_y:i32,_z:i32)->bool{
    return state>=7u32 and state<=10u32
}
fn may_place_on(e:Env,r:Level,_state:u32,x:i32,y:i32,z:i32)->bool ! String{
    let Env{facts:f,..}=e
    let below=try r.state(f,x,y,z)
    let kind=PLACE_ON_SEAGRASS
'''+branch('PLACE_ON_SEAGRASS',s)+'''
    return false
}
'''+helper('tick_water',sh)+'''
fn can_survive(e:Env,r:Level,state:u32,x:i32,y:i32,z:i32)->bool ! String{
    let Env{facts:f,..}=e
    let block=f.block(state)
    let kind=if state==1u32{SURVIVE_VEGETATION}else{if block==2u32{SURVIVE_TALL_SEAGRASS}else{SURVIVE_SEA_PICKLE}}
'''+branch('SURVIVE_VEGETATION',s)+'\n'+branch('SURVIVE_TALL_SEAGRASS',s)+'\n'+branch('SURVIVE_SEA_PICKLE',s)+'''
    return false
}
fn shape_as(e:Env,r:mut Level,state:u32,x:i32,y:i32,z:i32,d:i32,neighbour:u32)->u32 ! String{
    let Env{facts:f,..}=e
    let block=f.block(state)
    let kind=if state==1u32{SHAPE_SEAGRASS}else{if block==2u32{SHAPE_DOUBLE_PLANT}else{SHAPE_SEA_PICKLE}}
'''+branch('SHAPE_SEAGRASS',sh)+'\n'+branch('SHAPE_DOUBLE_PLANT',sh)+'\n'+branch('SHAPE_SEA_PICKLE',sh)+'''
    return state
}
pub fn main() ! String{
    let e=Env{}
    // Plants: seagrass, tall lower/upper, dry/wet pickle, hypothetical
    // amount-seven lower. Support: stone/magma/leaves/fence/slab/honey/other.
    for state in 1u32..7u32{
        for d in 0..6{
            for neighbour in 0u32..14u32{
                for below in 0u32..14u32{
                    var level=Level{below:below,plant:state}
                    let result=try shape_as(e,mut level,state,0,0,0,d,neighbour)
                    println("{state}|{d}|{neighbour}|{below}|{result}|{level.water}")
                }
            }
        }
    }
}
'''
(p/'src/aquatic_support_fixture.calx').write_text(source)
PY
cd "$work"
if [[ ${4:-} == --tags ]]; then cat tags.tsv; exit 0; fi
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/aquatic_support_fixture.calx -o fixture >&2
./fixture
