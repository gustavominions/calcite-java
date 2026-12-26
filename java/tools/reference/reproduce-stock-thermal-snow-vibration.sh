#!/usr/bin/env bash
# usage: bash reproduce-stock-thermal-snow-vibration.sh <native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
extract(){ git -C "$repo" show "$revision:$1" | sed -n "$2"; }
{
echo 'module thermal_snow_fixture'
extract src/world/vibrations.calx '/^pub const LISTENER_SENSOR:/p; /^pub const LISTENER_CALIBRATED:/p; /^pub fn listener_radius_of(/,/^}$/p; /^pub fn builtin_game_event_path_index(/,/^}$/p; /^pub fn builtin_game_event_index(/,/^}$/p; /^pub const EVENT_FREQ_BY_IDX:/,/^]/p; /^pub const EVENT_RADIUS_BY_IDX:/,/^]/p; /^pub fn frequency(/,/^}$/p; /^pub fn notification_radius(/,/^}$/p'
cat <<'CALX'
pub struct Facts{one:u32=1u32}
pub struct Level{brightness:i32,layers:u32,now:u32,trace:List<String>=List<String>()}
impl Level{
    pub fn light(self,sky:bool,_x:i32,_y:i32,_z:i32)->i32{if sky{panic("native block light only")}
        return self.brightness
    }
    pub fn drop_resources(mut self,_f:Facts,state:u32,_x:i32,_y:i32,_z:i32,entity:i32?,tool:i32?,explosion:i32?){
        if entity!=none or tool!=none or explosion!=none or state!=self.layers or self.now!=state{panic("native natural loot context")}
        self.trace.push(String("loot"))
    }
}
fn remove_block(_f:Facts,l:mut Level,_x:i32,_y:i32,_z:i32)->bool ! String{
    l.now=0u32;l.trace.push(String("remove"));return true
}
fn post_at_block(_f:Facts,l:mut Level,event:String,_x:i32,_y:i32,_z:i32,state:u32?) ! String{
    if l.now!=0u32 or event!="block_destroy" or state!=some(l.layers){panic("wrong post-removal old-state snow event")}
    l.trace.push(String("post"))
}
fn snow_tick(f:Facts,level:mut Level,state:u32,x:i32,y:i32,z:i32) ! String{
CALX
# Extract the exact selected native snow-layer branch body, not other probes.
git -C "$repo" show "$revision:src/world/random_ticks.calx" | python -c 'import sys;s=sys.stdin.read();print(s.split("        } else if kind == SNOW_LAYER {\n",1)[1].split("        } else if kind == MUSHROOM {",1)[0])'
echo '}'
cat <<'CALX'
pub fn main() ! String{
    for layers in 1..9u32{for light in 0..16{
        var l=Level{brightness:light,layers:layers,now:layers}
        try snow_tick(Facts{},mut l,layers,0,0,0)
        let trace=l.trace.join(",")
        let melted=l.now==0u32
        if melted and trace!="loot,remove,post"{panic("wrong native melt order")}
        if not melted and trace!=""{panic("unexpected cold melt")}
        println("{layers}|{light}|{if melted{1}else{0}}")
    }}
    let key=String("minecraft:block_destroy");println("R|{frequency(key.copy())}|{notification_radius(key)}|{listener_radius_of(LISTENER_SENSOR)}")
}
CALX
} > "$work/src/thermal_snow_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/thermal_snow_fixture.calx -o fixture
./fixture
