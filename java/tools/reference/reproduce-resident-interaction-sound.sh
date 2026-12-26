#!/usr/bin/env bash
# usage: bash reproduce-resident-interaction-sound.sh <pinned calcite checkout> <calx executable>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src,cache,tmp}
extract(){ git -C "$repo" show "$revision:src/$1.calx" | sed -n "$2"; }
{
cat <<'CALX'
module interaction_sound_fixture
CALX
extract random/xoroshiro '/^pub fn mix_stafford13(/,/^}$/p'
extract server/level '/^pub struct LevelSound {$/,/^}$/p'
cat <<'CALX'
enum Heard {Sound(LevelSound)}
struct Level {sound_seeds:i64=0,events:List<Heard>=List<Heard>()}
impl Level{
CALX
extract server/level '/^    pub fn play_sound_from_source(mut self,/,/^    }$/p'
extract server/level '/^    pub fn play_from_entity(mut self,/,/^    }$/p'
extract server/level '/^    pub fn play_sound_except(mut self,/,/^    }$/p'
cat <<'CALX'
    fn report(mut self,dim:i32,i:i32,key:String){
        let Heard.Sound(sound)=self.events.pop() ?? panic("missing sound")
        println("{dim}|{i}|{key}|{sound.sound}|{sound.source}|{sound.entity}|{sound.except}|{sound.x.to_bits()}|{sound.y.to_bits()}|{sound.z.to_bits()}|{sound.volume.to_bits()}|{sound.pitch.to_bits()}|{sound.seed}")
    }
}
pub fn main(){
    for dim in 0..2{
        var level=Level{}
        for i in 1..=16{
            level.play_sound_from_source(String("block.stone.place"),4.5,64.5,4.5,4,1.0f32,1.0f32)
            level.report(dim,i,String("marker"))
            level.play_from_entity(String("item.dye.use"),1,5.25,64.0,5.75,7,1.0f32,1.0f32,91)
            level.report(dim,i,String("dye"))
            if i==1 or i==8 or i==16{
                let px=if dim==0{1.21}else{2.19}
                level.play_sound_except(String("entity.cow.milk"),px,64.125,8.62,7,1.0f32,1.0f32,91)
                level.report(dim,i,String("milk"))
            }
            if i==1 or i==9{
                let sound=if i==1{"item.golden_dandelion.use"}else{"item.golden_dandelion.unuse"}
                level.play_sound_from_source(String(sound),8.5,64.5,9.5,7,1.0f32,1.0f32)
                level.report(dim,i,String("age"))
            }
        }
    }
}
CALX
} > "$work/src/interaction_sound_fixture.calx"
python3 - "$repo" <<'PY'
from pathlib import Path
import sys
p=Path(sys.argv[1]);n=(p/'src/server/network.calx').read_text();m=(p/'src/world/mob.calx').read_text()
assert 'let dye_except = if mob.species == CAT { -1 } else { con.player.entity_id }' in n
assert 'play_from_entity(String("item.dye.use"), mob.living.body.id, mob.living.body.x, mob.living.body.y, mob.living.body.z, PLAYERS, 1.0f32, 1.0f32, dye_except)' in n
assert 'play_sound_except(s, con.player.x, con.player.y, con.player.z, PLAYERS, 1.0f32, 1.0f32, con.player.entity_id)' in n
assert 'player_sound: some(String("entity.cow.milk"))' in m
assert 'sound: String(if locked { "item.golden_dandelion.use" } else { "item.golden_dandelion.unuse" })' in m
assert 'self.levels[d].play_sound_from_source(s.sound.copy(), s.x, s.y, s.z, s.source, s.volume, s.pitch)' in n
PY
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/interaction_sound_fixture.calx -o fixture
./fixture
