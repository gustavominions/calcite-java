#!/usr/bin/env bash
# usage: bash reproduce-stock-small-dripleaf.sh <native checkout> <compiler> <server bundle> [--tags]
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
def helper(name,txt):return re.search(r'^(?:pub )?fn '+name+r'\b.*?\n\}',txt,re.M|re.S).group().replace('<R: BlockAccess + RandomSource>','').replace('<R: BlockAccess>','').replace('r: R','r: Level').replace('r: mut R','r: mut Level').replace('! Thrown','! String')
with zipfile.ZipFile(sys.argv[2]) as outer:
    v=[n for n in outer.namelist() if n.startswith('META-INF/versions/') and n.endswith('.jar')][0]
    with zipfile.ZipFile(io.BytesIO(outer.read(v))) as jar:
        def tag(t):
            vals=json.loads(jar.read('data/minecraft/tags/block/'+t+'.json'))['values']
            out=set()
            for v in vals:
                assert isinstance(v,str) and v.split(':')[0] in ('minecraft','#minecraft')
                if v.startswith('#'):out.update(tag(v.split(':')[-1]))
                else:out.add(v)
            return out
        rows=sorted(['dry|'+n for n in tag('supports_small_dripleaf')]+['wet|'+n for n in tag('supports_vegetation')])
        (p/'tags.tsv').write_text('\n'.join(rows)+'\n')
source='''module small_dripleaf_fixture
const UP:i32=1
const DOWN:i32=0
const WATER_FLUID:i32=1
const SURVIVE_SMALL_DRIPLEAF:i32=1
const PLACE_ON_SMALL_DRIPLEAF:i32=1
const SHAPE_SMALL_DRIPLEAF:i32=1
const SHAPE_DOUBLE_PLANT:i32=2
pub struct Ids{air_state:u32=0u32}
pub struct Facts{ids:Ids=Ids{},max_plant:u32=4u32}
impl Facts{
    pub fn block(self,state:u32)->u32{return if state>0u32 and state<=self.max_plant{1u32}else{state}}
    pub fn is(self,state:u32,block:u32)->bool{return self.block(state)==block}
    pub fn get_name(self,state:u32,key:str)->String?{
        if key!="half"{panic("unexpected property")}
        if state==0u32 or state>self.max_plant{return none}
        return some(if (state&1u32)==1u32{String("lower")}else{String("upper")})
    }
    pub fn in_supports_small_dripleaf(self,state:u32)->bool{return state==self.max_plant+1u32 or state==self.max_plant+2u32}
    pub fn in_supports_vegetation(self,state:u32)->bool{return state==self.max_plant+2u32 or state==self.max_plant+3u32}
    pub fn is_source_of(self,state:u32,fluid:i32)->bool{
        if fluid!=WATER_FLUID{panic("unexpected fluid")}
        return state==self.max_plant or state==self.max_plant-1u32
    }
    pub fn state_waterlogged(self,state:u32)->bool{return self.is_source_of(state,WATER_FLUID)}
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
fn may_place_on(e:Env,r:Level,_state:u32,x:i32,y:i32,z:i32)->bool ! String{
    let Env{facts:f,..}=e
    let below=try r.state(f,x,y,z)
    let kind=PLACE_ON_SMALL_DRIPLEAF
'''+branch('PLACE_ON_SMALL_DRIPLEAF',s)+'''
    return false
}
'''+helper('double_plant',s)+'\n'+helper('tick_water',sh)+'''
fn can_survive(e:Env,r:Level,state:u32,x:i32,y:i32,z:i32)->bool ! String{
    let Env{facts:f,..}=e
    let kind=SURVIVE_SMALL_DRIPLEAF
'''+branch('SURVIVE_SMALL_DRIPLEAF',s)+'''
    return false
}
fn shape_as(e:Env,r:mut Level,kind:i32,state:u32,x:i32,y:i32,z:i32,d:i32,neighbour:u32)->u32 ! String{
    let Env{facts:f,..}=e
    let block=f.block(state)
'''+branch('SHAPE_SMALL_DRIPLEAF',sh)+'\n'+branch('SHAPE_DOUBLE_PLANT',sh)+'''
    return state
}
pub fn main() ! String{
    let e=Env{}
    // Plants: dry lower/upper, wet lower/upper. Supports: clay, moss,
    // vegetation soil, other solid, another plant. 0 = air.
    for state in 1u32..5u32{
        for d in 0..6{
            for neighbour in 0u32..10u32{
                for below in 0u32..10u32{
                    var level=Level{below:below,plant:state}
                    let result=try shape_as(e,mut level,SHAPE_SMALL_DRIPLEAF,state,0,0,0,d,neighbour)
                    println("{state}|{d}|{neighbour}|{below}|{result}|{level.water}")
                }
            }
        }
    }
}
'''
(p/'src/small_dripleaf_fixture.calx').write_text(source)
PY
cd "$work"
if [[ ${4:-} == --tags ]]; then cat tags.tsv; exit 0; fi
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/small_dripleaf_fixture.calx -o fixture >&2
./fixture
