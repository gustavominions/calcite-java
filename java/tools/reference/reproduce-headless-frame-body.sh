#!/usr/bin/env bash
# usage: bash reproduce-headless-frame-body.sh <pinned source checkout> <calx executable> [index|painting|painting-index|sections|columns|move]
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2"); mode=${3:-body}
[[ "$mode" == body || "$mode" == index || "$mode" == painting || "$mode" == painting-index || "$mode" == sections || "$mode" == columns || "$mode" == move ]]
(cd "$repo";sha256sum -c --status <<'HASHES'
f35599d7a58e30836e50f324ce17a88f7d25c36b7d0e1efaa911ce556693f321  src/world/hanging.calx
c8fa131fb9706a16ba07f4daa59a598940a16659c60b8d9724f4fa6f64106be2  src/world/body.calx
760288f7043b0f44c521d3cf08c24c45e5c48dae6b01f69a6a5174d1ebbdac16  src/server/network.calx
HASHES
)
work=$(mktemp -d);trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
h="$repo/src/world/hanging.calx"; b="$repo/src/world/body.calx"
{
cat <<'CALX'
module frame_body
// Exactly the fields used by the native empty frame body methods.
pub enum Tag { Int(i32) }
impl Tag {
    fn number_int(self)->i32?{return match self { Tag.Int(n)=>some(n) }}
}
pub struct Body {
    x:f64=0.0
    y:f64=0.0
    z:f64=0.0
    own_box:(f64,f64,f64,f64,f64,f64)?=none
    extras:JavaHashMap<String,Tag>=JavaHashMap<String,Tag>()
    tick_count:i32=0
    removed:bool=false
}
impl Body {
CALX
sed -n '/^    pub fn count_down_unhurt(/,/^    }$/p' "$b"
echo '}'
sed -n '/^pub const CHECK_INTERVAL:/p; /^pub const FRAME:/p; /^pub const GLOW_FRAME:/p; /^pub const PAINTING:/p; /^pub const CUSHION:/p; /^pub const DOWN:/p; /^pub const UP:/p; /^pub const NORTH:/p; /^pub const SOUTH:/p; /^pub const WEST:/p; /^pub const EAST:/p' "$h"
cat <<'CALX'
pub struct Hanging {
    body:Body
    kind:i32
    at:(i32,i32,i32)
    dir:i32
    since_check:i32=0
    size:(i32,i32)=(1,1)
}
impl Hanging {
    // The fixture contains no item and therefore cannot hold any map.
    fn has_map(self)->bool{assert(self.is_frame() or self.kind==PAINTING,"fixture hanging");return false}
CALX
sed -n '/^    pub fn is_frame(/,/^    }$/p; /^    pub fn is_cushion(/,/^    }$/p; /^    pub fn recalculate(/,/^    }$/p; /^    pub fn made_box(/,/^    }$/p; /^    pub fn pop_box(/,/^    }$/p; /^    pub fn support_box(/,/^    }$/p; /^    pub fn tick(/,/^    }$/p; /^    pub fn drop_place(/,/^    }$/p' "$h"
echo '}'
sed -n '/^pub fn step(/,/^}$/p; /^pub fn counter_clockwise(/,/^}$/p' "$h"
if [[ "$mode" == index || "$mode" == painting-index || "$mode" == sections || "$mode" == columns || "$mode" == move ]]; then
    (cd "$repo";sha256sum -c --status <<'INDEX_HASHES'
f0546572c4b93bccad826f07898c7680e622e9239960ef4502eeaabbb695b773  src/world/collision.calx
4dd82f942b64e4b3f8699b4f7b80ab0de3045f9ecd34eeecfe9c71a16df994dd  src/world/entities.calx
INDEX_HASHES
    )
    sed -n '/^pub struct Aabb {/,/^}$/p' "$repo/src/world/collision.calx"
    echo 'impl Aabb {'
    sed -n '/^    pub fn of(x0:/,/^    }$/p; /^    pub fn intersects(self, x0:/,/^    }$/p' "$repo/src/world/collision.calx"
    echo '}'
    if [[ "$mode" == index ]]; then
        cat "$repo/java/tools/reference/headless_frame_index_fixture.calx"
    elif [[ "$mode" == sections ]]; then
        cat "$repo/java/tools/reference/headless_hanging_sections_fixture.calx"
    elif [[ "$mode" == columns ]]; then
        sed '/^pub fn main()/,$d' "$repo/java/tools/reference/headless_hanging_sections_fixture.calx"
        cat "$repo/java/tools/reference/headless_hanging_columns_fixture.calx"
    elif [[ "$mode" == move ]]; then
        sed '/^pub fn main()/,$d' "$repo/java/tools/reference/headless_hanging_sections_fixture.calx"
        cat "$repo/java/tools/reference/headless_hanging_move_fixture.calx"
    else
        cat "$repo/java/tools/reference/headless_painting_index_fixture.calx"
    fi
elif [[ "$mode" == painting ]]; then
    cat "$repo/java/tools/reference/headless_painting_body_fixture.calx"
else
    cat "$repo/java/tools/reference/headless_frame_body_fixture.calx"
fi
}>"$work/src/frame_body.calx"
cd "$work";export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --release src/frame_body.calx -o "$work/frame-body" >/dev/null
"$work/frame-body"
