#!/usr/bin/env bash
# usage: bash reproduce-stock-saved-vibration.sh <native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
extract(){ git -C "$repo" show "$revision:$1" | sed -n "$2"; }
{
echo 'module vibration_fixture'
extract src/math/mth.calx '/^pub fn floor(/,/^}$/p'
extract src/world/vibrations.calx '/^pub fn builtin_game_event_path_index(/,/^}$/p; /^pub fn builtin_game_event_index(/,/^}$/p; /^pub const EVENT_FREQ_BY_IDX:/,/^]/p; /^pub fn frequency(/,/^}$/p; /^pub fn redstone_strength(/,/^}$/p; /^pub struct Vibration {/,/^}$/p; /^pub struct Selector {/,/^}$/p; /^pub struct Carried {/,/^}$/p'
extract src/world/game_events.calx '/^pub fn received_power(/,/^}$/p'
echo 'impl Selector {'
extract src/world/vibrations.calx '/^    pub fn chosen_by(/,/^    }$/p'
echo '}'
echo 'impl Carried {'
extract src/world/vibrations.calx '/^    pub fn count_down(/,/^    }$/p'
echo '}'
cat <<'CALX'
pub fn main(){
    for id in ["block_activate","block_attach","block_change","block_close","block_deactivate","block_destroy","block_detach","block_open","block_place","bounce","container_close","container_open","drink","eat","elytra_glide","entity_damage","entity_die","entity_dismount","entity_interact","entity_mount","entity_place","entity_action","equip","explode","flap","fluid_pickup","fluid_place","hit_ground","instrument_play","item_interact_finish","item_interact_start","jukebox_play","jukebox_stop_play","lightning_strike","note_block_play","prime_fuse","projectile_land","projectile_shoot","sculk_sensor_tendrils_clicking","shear","shriek","splash","step","swim","teleport","unequip","resonate_1","resonate_2","resonate_3","resonate_4","resonate_5","resonate_6","resonate_7","resonate_8","resonate_9","resonate_10","resonate_11","resonate_12","resonate_13","resonate_14","resonate_15"]{
        let qualified="minecraft:{id}"
        println("F|{id}|{frequency(qualified)}")
    }
    for x in [-30,8]{
        for dx in -8..9{
            for dy in -4..5{
                for dz in [-2,0,2]{
                    let v=Vibration{event:String("minecraft:step"),distance:3.0f32,x:f64(x+dx)+0.125,y:f64(6+dy)+0.75,z:f64(8+dz)+0.875}
                    println("P|{x}|{dx}|{dy}|{dz}|{received_power(v,x,6,8,false)}")
                }
            }
        }
    }
    for x in [-30,8]{
        for dx in -16..17{
            for dy in -4..5{
                for dz in [-2,0,2]{
                    let v=Vibration{event:String("minecraft:step"),distance:3.0f32,x:f64(x+dx)+0.125,y:f64(6+dy)+0.75,z:f64(8+dz)+0.875}
                    println("C|{x}|{dx}|{dy}|{dz}|{received_power(v,x,6,8,true)}")
                }
            }
        }
    }
    for delay in 0..9{
        var carried=Carried{travel:delay}
        carried.count_down()
        println("D|{delay}|{carried.travel}")
    }
    let v=Vibration{event:String("minecraft:step"),distance:2.0f32,x:6.5,y:6.5,z:8.5}
    for tick in [-1i64,0,1,9,9223372036854775806,9223372036854775807]{
        let s=Selector{chosen:some(v.copy()),tick:tick}
        for now in [-1i64,0,1,9,9223372036854775806,9223372036854775807]{
            println("S|{tick}|{now}|{if s.chosen_by(now)!=none{1}else{0}}")
        }
    }
}
CALX
} > "$work/src/vibration_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/vibration_fixture.calx -o fixture
./fixture
