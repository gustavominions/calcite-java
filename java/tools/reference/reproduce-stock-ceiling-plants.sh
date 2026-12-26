#!/usr/bin/env bash
# usage: bash reproduce-stock-ceiling-plants.sh <native checkout> <compiler> <server bundle> [--tags]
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
        (p/'tags.tsv').write_text('\n'.join(sorted(tag('unstable_bottom_center')))+'\n')
source='''module ceiling_plants_fixture
const UP:i32=1
const DOWN:i32=0
const FULL:i32=0
const CENTER:i32=1
const WATER_FLUID:i32=1
const SURVIVE_SPORE_BLOSSOM:i32=1
const SURVIVE_HANGING_ROOTS:i32=2
const SHAPE_SPORE_BLOSSOM:i32=1
const SHAPE_HANGING_ROOTS:i32=2
pub struct Ids{air_state:u32=0u32}
pub struct Facts{ids:Ids=Ids{},unstable:u32=4u32,wet:u32=23u32}
impl Facts{
    pub fn in_unstable_bottom_center(self,state:u32)->bool{return state==self.unstable or state==7u32}
    pub fn fluid_in(self,state:u32,fluid:str)->bool{
        if fluid!="minecraft:water"{panic("unexpected fluid")}
        return state==21u32 or state==self.wet
    }
    pub fn state_waterlogged(self,state:u32)->bool{return state==self.wet}
}
pub struct Env{facts:Facts=Facts{}}
pub struct Level{above:u32=0u32,plant:u32=0u32,water:i32=0}
impl Level{
    pub fn state(self,_f:Facts,_x:i32,y:i32,_z:i32)->u32 ! String{
        if y==1{return self.above}
        if y==0{return self.plant}
        panic("unexpected ceiling read")
    }
    pub fn schedule_fluid(mut self,fluid:i32,_x:i32,_y:i32,_z:i32){
        if fluid!=WATER_FLUID{panic("unexpected scheduled fluid")}
        self.water+=1
    }
}
fn sturdy_face(_f:Facts,_r:Level,state:u32,_x:i32,_y:i32,_z:i32,face:i32,support:i32)->bool{
    if face!=DOWN{panic("unexpected ceiling face")}
    return if support==FULL {state==1u32 or state==5u32}
        else {state==1u32 or state==2u32 or state==5u32 or state==7u32}
}
'''+helper('sturdy_at',s)+'\n'+helper('sturdy_there',s)+'\n'+helper('supports_center',s)+'\n'+helper('tick_water',sh)+'''
fn can_survive(e:Env,r:Level,state:u32,x:i32,y:i32,z:i32)->bool ! String{
    let Env{facts:f,..}=e
    let kind=if state<22u32{SURVIVE_SPORE_BLOSSOM}else{SURVIVE_HANGING_ROOTS}
'''+branch('SURVIVE_SPORE_BLOSSOM',s)+'\n'+branch('SURVIVE_HANGING_ROOTS',s)+'''
    return false
}
fn shape_as(e:Env,r:mut Level,state:u32,x:i32,y:i32,z:i32,d:i32)->u32 ! String{
    let Env{facts:f,..}=e
    let kind=if state<22u32{SHAPE_SPORE_BLOSSOM}else{SHAPE_HANGING_ROOTS}
'''+branch('SHAPE_SPORE_BLOSSOM',sh)+'\n'+branch('SHAPE_HANGING_ROOTS',sh)+'''
    return state
}
pub fn main() ! String{
    let e=Env{}
    // Mock plants 20 ordinary blossom, 21 hypothetical wet blossom,
    // 22 dry hanging roots, 23 wet hanging roots; support states include a
    // hypothetical unstable gate with a positive center to test exclusion.
    for state in 20u32..24u32{
        for d in 0..6{
            for above in 0u32..8u32{
                var level=Level{above:above,plant:state}
                let result=try shape_as(e,mut level,state,0,0,0,d)
                println("{state}|{d}|{above}|{result}|{level.water}")
            }
        }
    }
}
'''
(p/'src/ceiling_plants_fixture.calx').write_text(source)
PY
cd "$work"
if [[ ${4:-} == --tags ]]; then cat tags.tsv; exit 0; fi
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/ceiling_plants_fixture.calx -o fixture >&2
./fixture
