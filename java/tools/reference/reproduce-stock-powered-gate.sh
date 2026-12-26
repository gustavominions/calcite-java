#!/usr/bin/env bash
# usage: bash reproduce-stock-powered-gate.sh <native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
extract(){ git -C "$repo" show "$revision:$1" | sed -n "$2"; }
{
echo 'module gate_vibration_fixture'
extract src/world/vibrations.calx '/^pub const LISTENER_SENSOR:/p; /^pub const LISTENER_CALIBRATED:/p; /^pub fn listener_radius_of(/,/^}$/p; /^pub fn builtin_game_event_path_index(/,/^}$/p; /^pub fn builtin_game_event_index(/,/^}$/p; /^pub const EVENT_FREQ_BY_IDX:/,/^]/p; /^pub const EVENT_RADIUS_BY_IDX:/,/^]/p; /^pub fn frequency(/,/^}$/p; /^pub fn notification_radius(/,/^}$/p; /^pub struct Vibration {/,/^}$/p; /^pub struct Selector {/,/^}$/p'
echo 'impl Selector {'
extract src/world/vibrations.calx '/^    pub fn try_add(/,/^    }$/p'
echo '}'
cat <<'CALX'
pub fn main(){
    for path in ["block_open","block_close"]{
        let key="minecraft:{path}"
        println("R|{path}|{frequency(key.copy())}|{notification_radius(key)}|{listener_radius_of(LISTENER_SENSOR)}")
    }
    let distances=[1.0f32,2.0f32,2.25f32,4.0f32,8.0f32]
    for old_tick in [-1i64,0,8]{
        for now in [0i64,1,8]{
            for old_key in ["minecraft:block_open","minecraft:block_close"]{
                for new_key in ["minecraft:block_open","minecraft:block_close"]{
                    let old_freq=frequency(String(old_key))
                    let new_freq=frequency(String(new_key))
                    for a in 0usize..distances.len(){
                        for b in 0usize..distances.len(){
                            var s=Selector{chosen:some(Vibration{event:String(old_key),distance:distances[a],x:0.5,y:0.5,z:0.5}),tick:old_tick}
                            let v=Vibration{event:String(new_key),distance:distances[b],x:1.5,y:0.5,z:0.5}
                            let chosen=s.try_add(v,now)
                            println("T|{old_tick}|{now}|{old_freq}|{new_freq}|{a}|{b}|{if chosen{1}else{0}}")
                        }
                    }
                }
            }
        }
    }
}
CALX
} > "$work/src/gate_vibration_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/gate_vibration_fixture.calx -o fixture
./fixture
