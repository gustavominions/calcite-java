#!/usr/bin/env bash
# usage: bash reproduce-gone-rocket-source.sh <calcite checkout> <calx executable>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
git -C "$repo" archive "$revision" src/world/event_source.calx | tar -x -C "$work"
extract(){ git -C "$repo" show "$revision:$1" | sed -n "$2"; }
{
cat <<'CALX'
module source_fixture
import world.event_source.{EventSource}
CALX
extract src/world/entities.calx '/^const GONE_SOURCE_TICKS:/p'
cat <<'CALX'
struct Entities {game_time:i64,gone_sources:List<(EventSource,(i64,i64),i64)> = []}
impl Entities {
CALX
extract src/world/entities.calx '/^    pub fn remember_gone_source(/,/^    }$/p; /^    pub fn remembers_gone(/,/^    }$/p'
cat <<'CALX'
    fn responsible(self,online:List<(i64,i64)>)->List<EventSource>{
        var out=List<EventSource>()
CALX
extract src/world/entities.calx '6150,6157p'
cat <<'CALX'
    }
}
fn report(owner:mut Entities,at:i64,which:i32,online:List<(i64,i64)>){
    owner.game_time=at
    let rows=owner.responsible(online)
    if owner.remembers_gone()!=(at<200){panic("expiry")}
    print("{at}:{which}:{rows.len()}")
    for r in rows {
        let (hi,lo)=r.uuid else panic("uuid")
        let (a,b)=r.owner else panic("owner")
        let (c,d)=r.responsible else panic("responsible")
        print(":{r.id}/{hi}/{lo}/{a}/{b}/{c}/{d}")
    }
    println("")
}
pub fn main(){
    var e=Entities{game_time:100}
    for i in [1,2,3] {
        let p=if i==2 {(1i64,3i64)}else{(1i64,2i64)}
        e.remember_gone_source(EventSource{id:i,uuid:some((7i64,i64(i))),owner:some(p)},p)
    }
    for t in [100i64,199i64,200i64] {
        report(mut e,t,0,[(1i64,2i64)])
        report(mut e,t,1,[(1i64,3i64)])
        report(mut e,t,2,[(1i64,2i64),(1i64,3i64)])
        report(mut e,t,3,[])
    }
}
CALX
} > "$work/src/source_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/source_fixture.calx -o fixture
./fixture
