#!/usr/bin/env bash
# usage: bash reproduce-stock-mangrove-support.sh <native checkout> <compiler> <server bundle> [--tags]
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
p=Path(sys.argv[1]); s=(p/'survive.calx').read_text(); sh=(p/'shapes.calx').read_text()
survive=re.search(r'^    if kind == SURVIVE_MANGROVE_PROPAGULE \{.*?\n    \}',s,re.M|re.S).group()
place=re.search(r'^    if kind == PLACE_ON_MANGROVE_PROPAGULE \{.*?\n    \}',s,re.M|re.S).group()
shape=re.search(r'^    if kind == SHAPE_MANGROVE_PROPAGULE \{.*?\n    \}',sh,re.M|re.S).group()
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
        rows=sorted(['0|'+n for n in tag('supports_mangrove_propagule')]+['1|'+n for n in tag('supports_hanging_mangrove_propagule')])
        (p/'tags.tsv').write_text('\n'.join(rows)+'\n')
source='''module mangrove_support_fixture
const WATER_FLUID:i32=1
const SURVIVE_MANGROVE_PROPAGULE:i32=1
const PLACE_ON_MANGROVE_PROPAGULE:i32=1
const SHAPE_MANGROVE_PROPAGULE:i32=1
pub struct Ids{air_state:u32=0u32}
pub struct Facts{ids:Ids=Ids{},hung:u32=1u32,wet:u32=2u32}
impl Facts{
    pub fn get_bool(self,state:u32,key:str)->bool{
        if key!="hanging"{panic("unexpected property")}
        return (state&self.hung)!=0u32
    }
    pub fn state_waterlogged(self,state:u32)->bool{return (state&self.wet)!=0u32}
    pub fn in_supports_hanging_mangrove_propagule(self,state:u32)->bool{return state==self.hung}
    pub fn in_supports_mangrove_propagule(self,state:u32)->bool{return state==self.wet or state==3u32}
}
pub struct Env{facts:Facts=Facts{}}
pub struct Level{above:u32=0u32,below:u32=0u32,scheduled:i32=0}
impl Level{
    pub fn state(self,_f:Facts,_x:i32,y:i32,_z:i32)->u32 ! String{
        return if y>0{self.above}else{self.below}
    }
    pub fn schedule_fluid(mut self,fluid:i32,_x:i32,_y:i32,_z:i32){
        if fluid!=WATER_FLUID{panic("unexpected fluid")}
        self.scheduled+=1
    }
}
fn may_place_on(e:Env,r:Level,_state:u32,x:i32,y:i32,z:i32)->bool ! String{
    let Env{facts:f,..}=e
    let below=try r.state(f,x,y,z)
    let kind=PLACE_ON_MANGROVE_PROPAGULE
'''+place+'''
    return false
}
fn can_survive(e:Env,r:Level,state:u32,x:i32,y:i32,z:i32)->bool ! String{
    let Env{facts:f,..}=e
    let kind=SURVIVE_MANGROVE_PROPAGULE
'''+survive+'''
    return false
}
fn shape_as(e:Env,r:mut Level,state:u32,x:i32,y:i32,z:i32)->u32 ! String{
    let Env{facts:f,..}=e
    let kind=SHAPE_MANGROVE_PROPAGULE
'''+shape+'''
    return state
}
pub fn main() ! String{
    let e=Env{}
    // state encoding: high bit is a propagule, low bits hanging and wet.
    // Support fixture codes: 0 air, 1 leaves, 2 clay, 3 vegetation, 4 other.
    for state in 4u32..8u32{
        for above in 0u32..5u32{
            for below in 0u32..5u32{
                var level=Level{above:above,below:below}
                let support=try can_survive(e,level,state,0,0,0)
                let result=try shape_as(e,mut level,state,0,0,0)
                println("{state}|{above}|{below}|{result}|{level.scheduled}|{if support{1}else{0}}")
            }
        }
    }
}
'''
(p/'src/mangrove_support_fixture.calx').write_text(source)
PY
cd "$work"
if [[ ${4:-} == --tags ]]; then cat tags.tsv; exit 0; fi
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/mangrove_support_fixture.calx -o fixture >&2
./fixture
