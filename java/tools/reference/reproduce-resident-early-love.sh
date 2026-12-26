#!/usr/bin/env bash
# usage: bash reproduce-resident-early-love.sh <pinned calcite checkout> <calx executable>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
git -C "$repo" archive "$revision" src/random/{legacy,source}.calx src/java/text.calx | tar -x -C "$work"
extract(){ git -C "$repo" show "$revision:src/$1.calx" | sed -n "$2"; }
{
cat <<'CALX'
module love_fixture
import random.legacy.{LegacyRandom}
struct Body {random:LegacyRandom}
struct Living {body:Body}
struct Mob {animal:bool=true,age:i32,in_love:i32,locked:bool,living:Living}
impl Mob {
CALX
extract world/mob '/^    fn animal_step(mut self)/,/^    }$/p'
cat <<'CALX'
    fn can_age_up(self)->bool{return self.age<0 and not self.locked}
    fn set_age(mut self,a:i32){self.age=a}
    fn after(mut self,no_ai:bool){
        // Actual pre-travel Animal step from think_after. Our stock
        // animals are alive, uncontrolled and use ordinary goals.
        if not no_ai {self.animal_step()}
        // Native late ageable progression, without unrelated species
        // hooks (size/sounds are outside this age+love projection).
CALX
extract world/mob '/^            if self.ageable and self.living.alive() {$/,/^            }$/p' | sed -n '/^                if self.can_age_up() {$/,/^                } else if self.age > 0 {$/p' | sed '/^                    if self.age == -1 {$/,/^                    }$/d; /self.turtle_grown(sounds.len())/d'
cat <<'CALX'
                    let younger=self.age-1
                    self.set_age(younger)
                }
CALX
# Exact native late Animal.aiStep reset and RNG heart consumption.
extract world/mob '/^            let horse = self.equine()$/,/^            if self.species == BEE {$/p' | sed -n '/^            self.animal_step()$/,/^            if self.species == BEE {$/p' | sed '$d'
cat <<'CALX'
    }
}
pub fn main() {
    let cases:List<(i32,i32,bool)>=[(-1,51,false),(1,51,false),(-2,21,false),(2,21,false),(0,11,false),(0,-5,false),(-1,51,true),(1,1,false),(0,0,false)]
    for n in 0..2 {
        for i in 0..cases.len() {
            let (age,love,locked)=cases[i]
            var mob=Mob {age:age,in_love:love,locked:locked,living:Living {body:Body{random:LegacyRandom.new(117i64)}}}
            for t in 1..=3 {
                mob.after(n==1)
                println("{n}|{i}|{t}|{mob.age}|{mob.in_love}")
            }
            // Native ordinary accepted food branch on a grown body:
            // age==0 and in_love<=0 starts 600 ticks. No baby feeding in
            // this decision projection.
            let feeding=if mob.age==0 {if mob.in_love<=0 {1} else {0}} else {-1}
            println("{n}|{i}|feed|{mob.age}|{feeding}")
        }
    }
}
CALX
} > "$work/src/love_fixture.calx"
# Verify the early call is from the actual thought phase, not the late phase.
git -C "$repo" show "$revision:src/world/mob.calx" | python3 -c 'import sys;s=sys.stdin.read();a=s.index("fn think_after<");b=s.index("self.animal_step()",a);assert b>a;assert "let thinks = self.living.ai_start_as(immobile, not client_moves(controller)) and not self.no_ai()" in s;assert "if self.age == 0 and self.in_love <= 0 and not (hoglin" in s'
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/love_fixture.calx -o fixture
./fixture
