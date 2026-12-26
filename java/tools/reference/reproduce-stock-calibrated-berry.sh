#!/usr/bin/env bash
# usage: bash reproduce-stock-calibrated-berry.sh <native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
extract(){ git -C "$repo" show "$revision:$1" | sed -n "$2"; }
{
echo 'module calibrated_berry_fixture'
extract src/world/vibrations.calx '/^pub const LISTENER_SENSOR:/p; /^pub const LISTENER_CALIBRATED:/p; /^pub fn listener_radius_of(/,/^}$/p; /^pub fn builtin_game_event_path_index(/,/^}$/p; /^pub fn builtin_game_event_index(/,/^}$/p; /^pub const EVENT_FREQ_BY_IDX:/,/^]/p; /^pub const EVENT_RADIUS_BY_IDX:/,/^]/p; /^pub fn frequency(/,/^}$/p; /^pub fn notification_radius(/,/^}$/p'
cat <<'CALX'
pub struct Facts{face:i32}
pub struct BlockPos{x:i32,y:i32,z:i32}
pub struct Level{face:i32,input:i32}
fn facing_of(f:Facts,_state:u32)->i32 ! String{return f.face}
fn opposite(d:i32)->i32{return d^1}
fn step_x(d:i32)->i32{return if d==4{-1}else if d==5{1}else{0}}
fn step_y(d:i32)->i32{return if d==0{-1}else if d==1{1}else{0}}
fn step_z(d:i32)->i32{return if d==2{-1}else if d==3{1}else{0}}
fn signal(f:Facts,l:Level,x:i32,y:i32,z:i32,dir:i32,wires:bool)->i32 ! String{
    let back=opposite(l.face)
    if not wires or f.face!=l.face or dir!=back or x!=14+step_x(back) or y!=6+step_y(back) or z!=8+step_z(back){panic("native calibrated rear signal geometry")}
    return l.input
}
CALX
# Exact native calibration predicate with concrete trace signal seam.
extract src/world/game_events.calx '/^fn calibrated_refuses</,/^}$/p' | sed '1s/^fn calibrated_refuses.*{/fn calibrated_refuses(f:Facts,level:Level,p:BlockPos,state:u32,freq:i32)->bool ! String{/'
cat <<'CALX'
pub fn main() ! String{
    for face in 2..6{for input in 0..16{for freq in 1..16{
        let refused=try calibrated_refuses(Facts{face:face},Level{face:face,input:input},BlockPos{x:14,y:6,z:8},0u32,freq)
        println("{face}|{input}|{freq}|{if refused{0}else{1}}")
    }}}
    let key=String("minecraft:block_change");println("R|{frequency(key.copy())}|{notification_radius(key)}|{listener_radius_of(LISTENER_SENSOR)}|{listener_radius_of(LISTENER_CALIBRATED)}")
}
CALX
} > "$work/src/calibrated_berry_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/calibrated_berry_fixture.calx -o fixture
./fixture
