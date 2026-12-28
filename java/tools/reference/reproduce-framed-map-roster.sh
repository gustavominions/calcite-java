#!/usr/bin/env bash
# usage: bash reproduce-framed-map-roster.sh <pinned source checkout> <calx executable> [multi|dead|initial]
# Compile only the actual native roster/holding/dirtiness methods.
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
maps="$repo/src/world/maps.calx"
printf '%s  %s\n' '90b9d9dbd6a1633e4a9e0931495187acb433e0e9f15bc0a03f33fb54ef6ab0a6' "$maps" | sha256sum -c --status
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
extract(){ sed -n "$1" "$maps"; }
packet=$(python3 - "$repo/src/protocol/ids.calx" <<'PY'
import pathlib,re,sys
for line in pathlib.Path(sys.argv[1]).read_text().splitlines():
    if '"map_item_data"' in line:
        print(re.findall(r'"([^"]+)"',line).index('map_item_data'))
        break
else: raise SystemExit('map packet ID missing')
PY
)
{
cat <<'CALX'
module map_roster
// The fixture only supplies the ordinary id + map_id stack and
// unnamed native player/frame marks. Any named path is a failure.
pub enum Tag { End, Int(i32), Str(String), Compound(JavaHashMap<String,Tag>) }
impl Tag {
    fn number_double(self)->f64? { return match self { _ => panic("named fixture path") } }
}
fn same_name(a:Tag?,b:Tag?)->bool{
    assert(a==none and b==none,"unexpected named decoration")
    return true
}
fn decoration_kind(_e:JavaHashMap<String,Tag>)->i32?{panic("named fixture path")}
CALX
extract '/^pub const PLAYER:/p; /^pub const FRAME:/p; /^pub const PLAYER_OFF_MAP:/p; /^pub const PLAYER_OFF_LIMITS:/p; /^pub fn tracks(/,/^}$/p'
extract '/^pub struct Decoration {/,/^}$/p; /^struct Mark {/,/^}$/p; /^struct Banner {/,/^}$/p; /^struct Frame {/,/^}$/p'
extract '/^pub struct Carrier {/,/^}$/p; /^pub struct Carriers {/,/^}$/p; /^impl Carriers {/,/^}$/p; /^struct Seen {/,/^}$/p; /^impl Carrier {/,/^}$/p'
extract '/^pub struct MapSent {/,/^}$/p; /^pub struct MapPatch {/,/^}$/p; /^struct Holding {/,/^}$/p; /^struct Drawing {/,/^}$/p; /^pub struct MapData {/,/^}$/p'
echo 'impl MapData {'
extract '/^    pub fn fresh(/,/^    }$/p; /^    pub fn tick_carried_by(/,/^    }$/p; /^    fn add_named(/,/^    }$/p; /^    pub fn update_for(/,/^    }$/p; /^    pub fn shown(/,/^    }$/p; /^    fn holding(/,/^    }$/p; /^    fn has_decoration(/,/^    }$/p; /^    fn remove_decoration(/,/^    }$/p; /^    fn add_decoration(/,/^    }$/p; /^    fn put_decoration(/,/^    }$/p; /^    fn rotation(/,/^    }$/p; /^    fn decorations_dirty(/,/^    }$/p'
echo '}'
extract '/^fn blank(/,/^}$/p; /^fn frame_key(/,/^}$/p; /^fn same_decoration(/,/^}$/p; /^fn item_of(/,/^}$/p; /^fn java_cast(/,/^}$/p; /^fn inside_map(/,/^}$/p; /^fn clamp_coordinate(/,/^}$/p'
echo "const MAP_PACKET:i32=$packet"
case "${3:-single}" in
    dead) echo "const DEAD_RECIPIENTS:bool=true";;
    single) echo "const DEAD_RECIPIENTS:bool=false";;
esac
if [[ "${3:-single}" == multi ]]; then
    sed '/^fn initial()/,$d' "$repo/java/tools/reference/stock_framed_map_roster_fixture.calx"
    cat "$repo/java/tools/reference/stock_framed_multi_roster_fixture.calx"
elif [[ "${3:-single}" == initial ]]; then
    sed -e '/^pub fn main()/,$d' -e '/^const COUNT:/d' -e '/^const TURN_COUNT:/d' "$repo/java/tools/reference/stock_framed_map_roster_fixture.calx"
    cat "$repo/java/tools/reference/stock_framed_initial_roster_fixture.calx"
else
    cat "$repo/java/tools/reference/stock_framed_map_roster_fixture.calx"
fi
} > "$work/src/map_roster.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --release src/map_roster.calx -o "$work/map-roster" >/dev/null
"$work/map-roster"
