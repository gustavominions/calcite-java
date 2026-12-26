#!/usr/bin/env bash
# usage: bash reproduce-stock-thermal-ice-vibration.sh <native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
extract(){ git -C "$repo" show "$revision:$1" | sed -n "$2"; }
{
echo 'module thermal_ice_fixture'
extract src/world/vibrations.calx '/^pub const LISTENER_SENSOR:/p; /^pub const LISTENER_CALIBRATED:/p; /^pub fn listener_radius_of(/,/^}$/p; /^pub fn builtin_game_event_path_index(/,/^}$/p; /^pub fn builtin_game_event_index(/,/^}$/p; /^pub const EVENT_FREQ_BY_IDX:/,/^]/p; /^pub const EVENT_RADIUS_BY_IDX:/,/^]/p; /^pub fn frequency(/,/^}$/p; /^pub fn notification_radius(/,/^}$/p'
cat <<'CALX'
const UPDATE_ALL:i32=3
pub struct Ids{water_state:u32=2u32,water:u32=2u32}
pub struct Facts{ids:Ids=Ids{}}
pub struct Light{value:i32}
impl Light{pub fn dampening(self,_state:u32)->i32{return self.value}}
pub struct Melt{light:Light}
pub struct BlockPos{x:i32,y:i32,z:i32}
pub struct Level{brightness:i32,evaporates:bool,now:u32=1u32,trace:List<String>=List<String>()}
impl Level{
    pub fn light(self,sky:bool,_x:i32,_y:i32,_z:i32)->i32{if sky{panic("native block light only")}
        return self.brightness
    }
    pub fn water_evaporates(self,_x:i32,_y:i32,_z:i32)->bool{return self.evaporates}
    pub fn set_block(mut self,_x:i32,_y:i32,_z:i32,state:u32,flags:i32)->bool{
        if state!=2u32 or flags!=3{panic("unexpected water set")}
        self.now=state;self.trace.push(String("water:3"));return true
    }
    pub fn neighbour_changed(mut self,_x:i32,_y:i32,_z:i32,source:u32,at:BlockPos){
        if self.now!=2u32 or source!=2u32 or at.x!=0 or at.y!=0 or at.z!=0{panic("wrong water notice")}
        self.trace.push(String("notice"))
    }
}
fn post_at_block(_f:Facts,l:mut Level,event:String,_x:i32,_y:i32,_z:i32,state:u32?) ! String{
    if l.now!=1u32 or event!="block_destroy" or state!=some(1u32){panic("wrong pre-melt event")}
    l.trace.push(String("post:block_destroy"))
}
fn remove_block(_f:Facts,l:mut Level,_x:i32,_y:i32,_z:i32)->bool ! String{
    l.now=0u32;l.trace.push(String("air:3"));return true
}
CALX
# Exact native `melt_ice` body; only concrete fixture signature.
echo 'impl Melt{'; extract src/world/random_ticks.calx '/^    fn melt_ice</,/^    }$/p' | sed '1s/^    fn melt_ice.*{/    pub fn melt_ice(self,f:Facts,level:mut Level,state:u32,x:i32,y:i32,z:i32) ! String{/' ; echo '}'
cat <<'CALX'
pub fn main() ! String{
    for evaporates in [false,true]{for dampening in [0,1,3]{for light in 0..16{
        var l=Level{brightness:light,evaporates:evaporates}
        let melt=Melt{light:Light{value:dampening}}
        try melt.melt_ice(Facts{},mut l,1u32,0,0,0)
        let trace=l.trace.join(",")
        let melted=l.now!=1u32
        if melted and evaporates and (trace!="post:block_destroy,air:3" or l.now!=0u32){panic("wrong evaporated order")}
        if melted and not evaporates and (trace!="post:block_destroy,water:3,notice" or l.now!=2u32){panic("wrong water order")}
        if not melted and trace!=""{panic("unexpected low-light post")}
        println("{if evaporates{1}else{0}}|{dampening}|{light}|{if melted{1}else{0}}")
    }}}
    let key=String("minecraft:block_destroy");println("R|{frequency(key.copy())}|{notification_radius(key)}|{listener_radius_of(LISTENER_SENSOR)}")
}
CALX
} > "$work/src/thermal_ice_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/thermal_ice_fixture.calx -o fixture
./fixture
