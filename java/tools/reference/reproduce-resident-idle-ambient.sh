#!/usr/bin/env bash
# usage: bash reproduce-resident-idle-ambient.sh <calcite checkout> <calx executable>
set -euo pipefail
source_repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
git -C "$source_repo" archive "$revision" src/random/{legacy,source}.calx src/java/text.calx | tar -x -C "$work"
extract(){ git -C "$source_repo" show "$revision:src/$1.calx" | sed -n "$2"; }
{
cat <<'CALX'
module ambient_fixture
import random.legacy.{LegacyRandom}
const HAPPY_GHAST:i32 = 100
const ZOMBIE_VILLAGER:i32 = 101
const BAT:i32 = 102
const MANNEQUIN:i32 = 103
struct Body { random:LegacyRandom, x:f64=8.5,y:f64=64.0,z:f64=8.5,sound_source:i32,passengers:List<i32>=List<i32>() }
struct EntitySound { sound:String,x:f64,y:f64,z:f64,volume:f32,pitch:f32,source:i32 }
struct Living { body:Body,quiet:bool }
impl Living {
    fn alive(self)->bool{return self.body.x==8.5}
    fn silent(self)->bool{return self.quiet}
CALX
extract world/living '/^    pub fn play(self, sounds: mut List<EntitySound>/,/^    }$/p'
echo '}'
cat <<'CALX'
struct Mob { species:i32,living:Living,ambient_sound_time:i32=0,ambient_interval:i32,sound_volume:f32,ambient:String }
impl Mob {
    fn baby(self)->bool{return self.species<0}
    fn play_ambient_in(mut self,blocks:i32,sounds:mut List<EntitySound>){
        if blocks!=0 { panic("unexpected level") }
        // All fixture species select their static adult sound set.
        let held=some(self.ambient.copy())
        let loud=false
CALX
extract world/mob '/^        if let sound = held {$/,/^        }$/p' | head -7
echo '    }'
extract world/mob '/^    fn ambient_wait(self)/,/^    }$/p'
extract world/mob '/^    pub fn voice_pitch(mut self)/,/^    }$/p'
cat <<'CALX'
    fn ambient_tick(mut self,sounds:mut List<EntitySound>){
        let blocks=0
CALX
extract world/mob '/^    fn base_tick_end<C/,/^    }$/p' | sed -n '/^        if self.living.alive() and self.species != MANNEQUIN {$/,/^        }$/p'
cat <<'CALX'
    }
}
CALX
extract world/body '/^pub fn insecure_uuid(/,/^}$/p'
extract random/xoroshiro '/^pub fn mix_stafford13(/,/^}$/p'
cat <<'CALX'
pub fn main(){
    let names=["cow","cow_moody","pig","pig_big","pig_mini","chicken","chicken_picky","cow","sheep","zombie","blaze","blaze"]
    for i in 0..names.len() {
        let base=i64.wrap(i)*198719i64+38801i64
        var r=LegacyRandom.new(mix_stafford13(base^1i64))
        _=insecure_uuid(mut r)
        _=r.next_float() // LivingEntity constructor head turn
        if i==5 or i==6 { _=r.next_int_below(6000) }
        let hostile=i>=9
        let volume=if i==0 or i==1 or i==7 {0.4f32} else {1.0f32}
        var mob=Mob {species:i32.wrap(i),living:Living {body:Body {random:r,sound_source:if hostile {5} else {6}},quiet:i==11},
            ambient_interval:if hostile {80} else {120},sound_volume:volume,ambient:"entity.{names[i]}.ambient"}
        var seeds=0i64
        for tick in 1..=400 {
            var sounds=List<EntitySound>()
            mob.ambient_tick(mut sounds)
            if sounds.is_empty() {
                println("{i}:{tick}:{mob.living.body.random.raw_seed()}:-")
            } else {
                let s=sounds.pop()!
                seeds += -7046029254386353131
                let seed=mix_stafford13(seeds)
                println("{i}:{tick}:{mob.living.body.random.raw_seed()}:{s.sound}:{s.source}:{s.volume.to_bits()}:{s.pitch.to_bits()}:{seed}")
            }
        }
    }
}
CALX
} > "$work/src/ambient_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/ambient_fixture.calx -o fixture
./fixture
