#!/usr/bin/env bash
# usage: bash reproduce-headless-filled-frame-drops.sh <pinned source checkout> <calx executable>
set -euo pipefail
repo=$(realpath "$1");compiler=$(realpath "$2")
(cd "$repo";sha256sum -c --status <<'HASHES'
f35599d7a58e30836e50f324ce17a88f7d25c36b7d0e1efaa911ce556693f321  src/world/hanging.calx
c8fa131fb9706a16ba07f4daa59a598940a16659c60b8d9724f4fa6f64106be2  src/world/body.calx
760288f7043b0f44c521d3cf08c24c45e5c48dae6b01f69a6a5174d1ebbdac16  src/server/network.calx
764962aaafc97f25e50b91ebb6b6b36e7a7702243203076d8cd308e91864514b  src/server/counters.calx
41ba8048ed5e006bf81adfb5d9c9333f40feeeffd03c68ac713815f8bfa1cb9e  src/random/legacy.calx
184cf4b55d0f33189beab9a91859e354a649728ca475825ccbf6c8e60c070b03  src/random/source.calx
502ac5286c79f83d4313852d210310aaadff1b1856cc8908c46528800c79e1b3  src/random/xoroshiro.calx
2658f72f7e15ffc13567651ec88877a71f436d7e25d94023b9410a213c2fa004  src/java/text.calx
067156fd4a4445bfa177f701f4c7fc130c58e0693001edd215ce8517f821d4f5  src/world/item_entity.calx
32ea99cb51766ba9a449ec1252c11399d5ff432332fde98849ff11d41028e97a  src/world/uuids.calx
186b06a3e054686b63809be8499a80bbd77b85b6edd71f82ac80f842ad7fb6de  src/world/movement.calx
HASHES
)
work=$(mktemp -d);trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src/{random,java}}
cp "$repo"/src/random/{source,legacy}.calx "$work/src/random/"
cp "$repo/src/java/text.calx" "$work/src/java/"
{
cat <<'CALX'
module frame_drops
import random.legacy.{LegacyRandom}
CALX
sed -n '/^pub const GOLDEN:/p; /^pub struct Seeds {/,/^}$/p; /^impl Seeds {/,/^}$/p' "$repo/src/server/counters.calx"
sed -n '/^pub fn mix_stafford13(/,/^}$/p' "$repo/src/random/xoroshiro.calx"
sed -n '/^pub fn seeded(/,/^}$/p' "$repo/src/world/uuids.calx"
sed -n '/^pub fn insecure_uuid(/,/^}$/p' "$repo/src/world/body.calx"
cat <<'CALX'
pub struct Body {
    id:i32
    uuid:(i64,i64)
    x:f64
    y:f64
    z:f64
    xo:f64
    yo:f64
    zo:f64
    width:f32
    height:f32
    eyes:f32
    gravity:f64
    random:LegacyRandom
    sound_source:i32=0
    below:f32=0.0f32
    who:u8=0
    y_rot:f32=0.0f32
    vx:f64=0.0
    vy:f64=0.0
    vz:f64=0.0
}
impl Body {
CALX
sed -n '/^    pub fn made(id: i32, seed: i64, x: f64, y: f64, z: f64, width: f32/,/^    }$/p' "$repo/src/world/body.calx"
echo '}'
# Only the unused named metadata fields of ordinary nonempty stacks are stubbed.
# The actual private RNG constructor methods are retained.
cat <<'CALX'
pub enum Tag { Item(i32) }
pub struct ItemEntity {
    body:Body
    stack:Tag
    stack_changed:bool
    bob:f32
    named:i32
}
fn floating_data()->i32{return 0}
CALX
sed -n '/^pub const WHO_ITEM:/p' "$repo/src/world/movement.calx"
echo 'impl ItemEntity {'
echo '    fn is_empty(self)->bool{return match self.stack { Tag.Item(n)=>n==0 }}'
sed -n '/^    pub fn new(id: i32, seed: i64, x: f64, y: f64, z: f64, stack: own Tag)/,/^    }$/p; /^    fn made(id: i32, seed: i64, x: f64, y: f64, z: f64, stack: own Tag)/,/^    }$/p' "$repo/src/world/item_entity.calx"
echo '}'
cat "$repo/java/tools/reference/headless_filled_frame_drops_fixture.calx"
}>"$work/src/frame_drops.calx"
cd "$work";export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --release src/frame_drops.calx -o "$work/frame-drops" >/dev/null
"$work/frame-drops"
