#!/usr/bin/env bash
# usage: bash reproduce-resident-noai-corpse-wings.sh <pinned calcite checkout> <calx executable>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src,cache,tmp}
extract(){ git -C "$repo" show "$revision:src/$1.calx" | sed -n "$2"; }
{
cat <<'CALX'
module noai_corpse_wings
const BLAZE:i32=0
const CHICKEN:i32=1
struct Body {vx:f64,vy:f64,vz:f64,on_ground:bool,still:bool=false,alive:bool=false}
struct Living {body:Body,step_heard:usize=0,no_jump_delay:i32=0,xxa:f32=0.0f32,zza:f32=0.0f32,jumping:bool=false,flap_speed:f32=0.0f32}
impl Living{
CALX
extract world/living '/^    pub fn ai_start_as(mut self, immobile: bool, can_simulate: bool)/,/^    }$/p'
cat <<'CALX'
    fn alive(self)->bool{return self.body.alive}
}
struct Mob {species:i32,living:Living,jockey:bool=false,baby_flag:bool=false}
impl Mob{
    fn before(mut self){
CALX
extract world/mob '/^        if self.species == BLAZE and not self.living.body.on_ground and self.living.body.vy < 0.0 {$/,/^        }$/p'
cat <<'CALX'
    }
    fn baby(self)->bool{return self.baby_flag}
CALX
# Native chicken_step exact prefix, returning here on every admitted dead turn.
extract world/mob '/^    fn chicken_step(mut self, heard: usize)/,/^        self.egg_time -= 1$/p' | sed '$d' | sed 's/ heard: usize/ _heard: usize/'
echo '    }'
cat <<'CALX'
}
pub fn main(){
    let cases:List<(f64,f64,f64,bool)>=[
        (0.0029,-0.0049,-0.003,false),(0.003,-0.003,0.00299,false),(-0.003,-0.00299,0.125,false),
        (0.4,-0.125,-0.25,false),(0.003,0.003,-0.003,false),(-0.0,-0.005,0.0,false),
        (-0.003,-0.125,0.0029,true),(0.0029,0.00299,-0.00299,true),(0.2,0.0,-0.2,false)]
    for species in 0..2{
        for i in 0..cases.len(){
            let (vx,vy,vz,ground)=cases[i]
            var mob=Mob{species:species,living:Living{body:Body{vx:vx,vy:vy,vz:vz,on_ground:ground}}}
            for t in 1..=8{
                // Retained corpse: aiStep entered, immobile ordinary body;
                // NoAI means no travel, and no player controls it.
                mob.before()
                if mob.living.ai_start_as(true,true){panic("corpse thinks")}
                if species==CHICKEN{mob.chicken_step(0)}
                println("{species}|{i}|{t}|{mob.living.body.vx.to_bits()}|{mob.living.body.vy.to_bits()}|{mob.living.body.vz.to_bits()}")
            }
        }
    }
}
CALX
} > "$work/src/noai_corpse_wings.calx"
python3 - "$repo" <<'PY'
from pathlib import Path
import sys
s=(Path(sys.argv[1])/'src/world/mob.calx').read_text()
assert 'let moves = not self.no_ai() and not client_moves(steered) and carries == none and not self.immovable()' in s
assert 'self.living.ai_rest(lf, f, m, t, blocks, fast_lava, moves, mut sounds)' in s
assert 'if self.species == CHICKEN {\n                self.chicken_step(sounds.len())' in s
assert 'let thinks = self.living.ai_start_as(immobile, not client_moves(controller)) and not self.no_ai()' in s
PY
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/noai_corpse_wings.calx -o fixture
./fixture
