#!/usr/bin/env bash
# usage: bash reproduce-resident-corpse-growth.sh <pinned calcite checkout> <calx executable>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
git -C "$repo" archive "$revision" src/random/{legacy,source}.calx src/java/text.calx | tar -x -C "$work"
extract(){ git -C "$repo" show "$revision:src/$1.calx" | sed -n "$2"; }
{
cat <<'CALX'
module corpse_growth_fixture
import random.legacy.{LegacyRandom}
const AGE_LOCKED:i32=1
struct Body {random:LegacyRandom,x:f64=8.5,y:f64=75.0,z:f64=8.5,width:f32,height:f32}
struct Data {locked:bool}
impl Data {
    fn flag(self,id:i32)->bool{if id!=AGE_LOCKED{panic("bad flag")};return self.locked}
}
struct Sent {particle:String,x:f64,y:f64,z:f64}
enum Shown {Particle(Sent)}
struct Living {body:Body,data:Data,shown:List<Sent>=List<Sent>()}
impl Living {
    fn show(mut self,e:Shown,_heard:usize){match e {Shown.Particle(p)=>{self.shown.push(p.copy())}}}
}
struct Mob {ageable:bool=true,animal:bool=true,age:i32,in_love:i32,living:Living,forced_age_timer:i32,age_lock_particles:i32}
impl Mob {
CALX
extract world/mob '/^    fn animal_step(mut self)/,/^    }$/p'
cat <<'CALX'
    fn after(mut self){
        let sounds=List<i32>()
        // Actual retained corpse has entered=true, alive=false.
CALX
extract world/mob '/^            if self.ageable and self.forced_age_timer > 0 {$/,/^            }$/p'
# Only the ageable branch, no tadpole.
extract world/mob '/^            if (self.ageable or self.species == TADPOLE) and self.age_lock_particles > 0 {$/,/^            }$/p' | sed 's/(self.ageable or self.species == TADPOLE)/self.ageable/'
extract world/mob '/^            let horse = self.equine()$/,/^            if self.species == BEE {$/p' | sed -n '/^            self.animal_step()$/,/^            if self.species == BEE {$/p' | sed '$d'
cat <<'CALX'
    }
}
CALX
extract world/body '/^pub fn insecure_uuid(/,/^}$/p'
extract random/xoroshiro '/^pub fn mix_stafford13(/,/^}$/p'
cat <<'CALX'
pub fn main(){
    let w=[0.45f32,0.45f32,0.45f32,0.45f32,0.3f32]
    let h=[0.7f32,0.7f32,0.45f32,0.65f32,0.4f32]
    for species in 0..5{
        for mode in 0..4{
            // Before this late phase the actual Java owner has the
            // seeded body RNG below, and the observed feed/lock/death
            // phase has set clocks as native age_up_forced / age_lock.
            let base=i64(species*4+mode)*198719i64+38801i64
            var r=LegacyRandom.new(mix_stafford13(base^1i64))
            _=insecure_uuid(mut r)
            _=r.next_float()
            if species==4{_=r.next_int_below(6000)}
            let age=if mode==0{-1800}else{-24000}
            var mob=Mob{age:age,in_love:0,forced_age_timer:if mode==0 or mode==2{40}else{0},age_lock_particles:if mode!=0{40}else{0},
                living:Living{body:Body{random:r,width:w[usize.wrap(species)],height:h[usize.wrap(species)]},data:Data{locked:mode==1 or mode==2}}}
            println("{species}|{mode}|0|{mob.age}|{mob.living.body.random.raw_seed()}|none")
            for t in 1..=20{
                if t==20{
                    println("{species}|{mode}|{t}|removed")
                    continue
                }
                mob.living.shown.clear()
                mob.after()
                var particles=String("none")
                for p in mob.living.shown{
                    let one="{p.particle},{p.x.to_bits()},{p.y.to_bits()},{p.z.to_bits()}"
                    particles=if particles=="none"{one}else{"{particles};{one}"}
                }
                println("{species}|{mode}|{t}|{mob.age}|{mob.living.body.random.raw_seed()}|{particles}")
            }
        }
    }
}
CALX
} > "$work/src/corpse_growth_fixture.calx"
python3 - "$repo" <<'PY'
from pathlib import Path
import sys
p=Path(sys.argv[1]); mob=(p/'src/world/mob.calx').read_text(); living=(p/'src/world/living.calx').read_text()
assert 'if self.living.body.removed {\n            return false' in mob
assert 'let thinks = self.living.ai_start_as(immobile, not client_moves(controller)) and not self.no_ai()' in mob
assert 'if self.ageable and self.living.alive() {' in mob
assert 'if self.dead_or_dying() and not self.own_death {\n            self.death_time += 1\n            if self.death_time >= 20 and not self.body.removed {' in living
assert 'if self.forced_age_timer == 0 {\n            self.forced_age_timer = 40' in mob
assert 'self.age_lock_particles = 40' in mob
PY
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/corpse_growth_fixture.calx -o fixture
./fixture
