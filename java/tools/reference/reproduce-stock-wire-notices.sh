#!/usr/bin/env bash
# usage: bash reproduce-stock-wire-notices.sh <native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
{
echo 'module stock_wire_notices_fixture'
# Native BlockPos.pack; no substitute identity for non-center notices.
git -C "$repo" show "$revision:src/world/pos.calx" | sed -n '/^pub struct BlockPos {$/,/^}$/p; /^impl BlockPos {$/,/^    }$/p'
echo '}'
cat <<'CALX'
pub struct Ids{redstone_wire:u32=17u32}
pub struct Facts{ids:Ids=Ids{}}
pub struct Level{at:BlockPos, notices:List<String>=List<String>()}
impl Level{
    pub fn update_neighbours_with_notice(mut self,x:i32,y:i32,z:i32,source:u32,origin:i64?){
        assert(source==17u32)
        let center=(x,y,z)==(self.at.x,self.at.y,self.at.z)
        assert(origin==if center{none}else{some(self.at.pack())})
        let flag=if center{0}else{1}
        self.notices.push("{x-self.at.x},{y-self.at.y},{z-self.at.z},{flag}")
    }
}
CALX
git -C "$repo" show "$revision:src/world/block_updates.calx" | sed -n '/^fn bucket_of(/,/^}$/p'
echo 'fn native_order(f:Facts,level:mut Level,x:i32,y:i32,z:i32){'
# Extract the real notification loop from DefaultRedstoneWireEvaluator.
git -C "$repo" show "$revision:src/world/block_updates.calx" | awk '
  /^fn wire_power_with_notice</{fn=1}
  fn && /^    let wire = f.ids.redstone_wire$/{emit=1}
  emit{print}
  emit && /^}$/{done=1;emit=0;fn=0}
  END{if(!done)exit 1}
' | sed 's/, notify,/,/g'
cat <<'CALX'
pub fn main(){
    let f=Facts{}
    for x in -17..18 {
        for y in [-64,8,319] {
            for z in [-29999983,-33,0,33,29999983] {
                var l=Level{at:BlockPos{x:x,y:y,z:z}}
                native_order(f,mut l,x,y,z)
                assert(l.notices.len()==7)
                println("{x},{y},{z}|{l.notices.join(";")}")
            }
        }
    }
}
CALX
} > "$work/src/stock_wire_notices_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build src/stock_wire_notices_fixture.calx -o fixture >&2
./fixture
