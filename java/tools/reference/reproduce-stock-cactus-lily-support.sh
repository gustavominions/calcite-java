#!/usr/bin/env bash
# usage: bash reproduce-stock-cactus-lily-support.sh <native checkout> <compiler> <server bundle> [--tags]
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
survive=re.search(r'^    if kind == SURVIVE_VEGETATION \{.*?\n    \}',s,re.M|re.S).group()
cactus=re.search(r'^    if kind == PLACE_ON_CACTUS_FLOWER \{.*?\n    \}',s,re.M|re.S).group()
lily=re.search(r'^    if kind == PLACE_ON_LILY_PAD \{.*?\n    \}',s,re.M|re.S).group()
shape=re.search(r'^    if kind == SHAPE_SURVIVE_OR_AIR \{.*?\n    \}',sh,re.M|re.S).group()
with zipfile.ZipFile(sys.argv[2]) as outer:
    v=[n for n in outer.namelist() if n.startswith('META-INF/versions/') and n.endswith('.jar')][0]
    with zipfile.ZipFile(io.BytesIO(outer.read(v))) as jar:
        rows=[]
        for group,kind,name in [('cactus','block','support_override_cactus_flower'),('lily','block','supports_lily_pad'),('lily','fluid','supports_lily_pad')]:
            vals=json.loads(jar.read('data/minecraft/tags/'+kind+'/'+name+'.json'))['values']
            for v in vals:
                assert isinstance(v,str) and v.startswith('minecraft:')
                rows.append(group+'|'+kind+'|'+v)
        (p/'tags.tsv').write_text('\n'.join(sorted(rows))+'\n')
source='''module cactus_lily_support_fixture
const UP:i32=1
const CENTER:i32=1
const SURVIVE_VEGETATION:i32=1
const PLACE_ON_CACTUS_FLOWER:i32=1
const PLACE_ON_LILY_PAD:i32=2
const SHAPE_SURVIVE_OR_AIR:i32=1
pub struct Ids{air_state:u32=0u32}
pub struct Facts{ids:Ids=Ids{},cactus:u32=1u32,ice:u32=5u32,water:u32=8u32}
impl Facts{
    pub fn in_support_override_cactus_flower(self,state:u32)->bool{return state==self.cactus or state==self.cactus+1u32}
    pub fn in_supports_lily_pad(self,state:u32)->bool{return state>=self.ice and state<=self.ice+2u32}
    pub fn fluid(self,state:u32)->i32{
        if (state>=self.water and state<=self.water+2u32) or state==22u32{return 1}
        return if state==11u32{2}else{0}
    }
    pub fn fluid_supports_lily_pad(self,state:u32)->bool{return self.fluid(state)==1}
}
pub struct Env{facts:Facts=Facts{}}
pub struct Level{below:u32=0u32,plant:u32=0u32}
impl Level{
    pub fn state(self,_f:Facts,_x:i32,y:i32,_z:i32)->u32 ! String{
        if y==-1{return self.below}
        if y==0{return self.plant}
        panic("placement must read the plant's own cell")
    }
}
fn sturdy_face(_f:Facts,_r:Level,state:u32,_x:i32,_y:i32,_z:i32,face:i32,support:i32)->bool{
    if face!=UP or support!=CENTER{panic("unexpected support face")}
    return state==3u32 or (state>=5u32 and state<=7u32) or state==12u32
}
fn may_place_on(e:Env,r:Level,state:u32,x:i32,y:i32,z:i32)->bool ! String{
    let Env{facts:f,..}=e
    let below=try r.state(f,x,y,z)
    let kind=if state==20u32{PLACE_ON_CACTUS_FLOWER}else{PLACE_ON_LILY_PAD}
'''+cactus+'\n'+lily+'''
    return false
}
fn can_survive(e:Env,r:Level,state:u32,x:i32,y:i32,z:i32)->bool ! String{
    let kind=SURVIVE_VEGETATION
'''+survive+'''
    return false
}
fn shape_as(e:Env,r:Level,state:u32,x:i32,y:i32,z:i32)->u32 ! String{
    let Env{facts:f,..}=e
    let kind=SHAPE_SURVIVE_OR_AIR
'''+shape+'''
    return state
}
pub fn main() ! String{
    let e=Env{}
    // Supports: 0 air, 1 cactus, 2 farmland, 3 center-only fence,
    // 4 collision-only leaves, 5 ice, 6 brittle ice, 7 frosted ice,
    // 8 water, 9 flowing water, 10 waterlogged, 11 lava, 12 stone, 13 dry trapdoor.
    // Plant 20 cactus flower, 21 canonical lily, 22 mock wet lily to exercise own-cell fluid condition.
    for state in 20u32..23u32{
        for below in 0u32..14u32{
            let level=Level{below:below,plant:state}
            let result=try shape_as(e,level,state,0,0,0)
            println("{state}|{below}|{result}")
        }
    }
}
'''
(p/'src/cactus_lily_support_fixture.calx').write_text(source)
PY
cd "$work"
if [[ ${4:-} == --tags ]]; then cat tags.tsv; exit 0; fi
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/cactus_lily_support_fixture.calx -o fixture >&2
./fixture
