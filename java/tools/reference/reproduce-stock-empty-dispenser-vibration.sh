#!/usr/bin/env bash
# usage: bash reproduce-stock-empty-dispenser-vibration.sh <native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
extract(){ git -C "$repo" show "$revision:$1" | sed -n "$2"; }
{
echo 'module empty_dispenser_fixture'
extract src/world/vibrations.calx '/^pub const LISTENER_SENSOR:/p; /^pub const LISTENER_CALIBRATED:/p; /^pub fn listener_radius_of(/,/^}$/p; /^pub fn builtin_game_event_path_index(/,/^}$/p; /^pub fn builtin_game_event_index(/,/^}$/p; /^pub const EVENT_FREQ_BY_IDX:/,/^]/p; /^pub const EVENT_RADIUS_BY_IDX:/,/^]/p; /^pub fn frequency(/,/^}$/p; /^pub fn notification_radius(/,/^}$/p'
extract src/world/dispenser.calx '/^.*const DISPENSER_FAIL:/p'
cat <<'CALX'
pub struct Facts{}
pub struct EventSource{}
pub struct Stack{count:i32=0,label:String=String()}
pub struct Level{trace:List<String>=List<String>()}
impl Level{
    pub fn next_int_below(mut self,_n:i32)->i32{self.trace.push(String("unexpected_draw"));panic("empty selection must not draw")}
    pub fn level_event(mut self,id:i32,x:i32,y:i32,z:i32,data:i32){
        if x!=4 or y!=6 or z!=4 or id!=1001 or data!=0{panic("native actual failure")};self.trace.push("event:{id}:{data}")
    }
}
fn items_at(_level:Level,_x:i32,_y:i32,_z:i32,n:i32)->List<Stack>{
    if n!=9{panic("native slot count")};var result=List<Stack>();for i in 0..n{if i>=0{result.push(Stack{})}};return result
}
fn count_of(stack:Stack)->i32{return stack.count}
fn post(_f:Facts,l:mut Level,key:String,x:f64,y:f64,z:f64,_src:EventSource,state:u32?) ! String{
    if key!="minecraft:block_activate" or x!=4.5 or y!=6.5 or z!=4.5 or (state??0u32)==0u32{panic("native source context")}
    let freq=frequency(key.copy());let radius=notification_radius(key);let listener=listener_radius_of(LISTENER_SENSOR)
    l.trace.push("post:{freq}:{radius}:{listener}")
}
fn dispense_empty(f:Facts,level:mut Level,state:u32,x:i32,y:i32,z:i32) ! String {
CALX
# Exact source slice after native matching container/tag and loot unpack, through empty result.
extract src/world/dispenser.calx '/^pub fn dispense_from</,/^}$/p' | awk '/^    var slots = items_at/{p=1} /^    let stack = level.adventure_marked/{exit} p' | sed 's/var slots/let slots/; s/let at = slot/let _at = slot/'
cat <<'CALX'
    panic("not an empty slot result")
}
pub fn main() ! String{
    for name in ["dispenser","dropper"]{for triggered in 0..2{
        var level=Level{};try dispense_empty(Facts{},mut level,u32.wrap(triggered+1),4,6,4)
        let trace=level.trace.join(",");println("{name}|{triggered}|{trace}")
    }}
}
CALX
} > "$work/src/empty_dispenser_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/empty_dispenser_fixture.calx -o fixture >&2
./fixture
