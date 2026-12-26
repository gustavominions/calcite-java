#!/usr/bin/env bash
# usage: bash reproduce-rescue-restart-refusal.sh <native checkout> <calx compiler>
# Exact source guard only; no live restart, server build, or provider simulation.
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp}
{
cat <<'CALX'
module refusal
struct Link{
    record:bool
    replay:bool
}
impl Link{
    fn recording(self)->bool{return self.record}
    fn replaying(self)->bool{return self.replay}
}
struct Network{
    link:Link
    deferred_worlds:List<usize>
    save_lost:bool
}
impl Network{
CALX
git -C "$repo" show "$revision:src/server/network.calx" | sed -n '/^    pub fn hot_restart_refused(/,/^    }$/p; /^    pub fn restart_refused(/,/^    }$/p'
cat <<'CALX'
}
pub fn main(){
    for lost in [false,true]{
        for transfer in [false,true]{
            let n=Network {link:Link{record:false,replay:false},deferred_worlds:[],save_lost:lost}
            println("{lost}:{transfer}:{n.restart_refused(transfer) ?? String("-")}")
        }
    }
}
CALX
} > "$work/refusal.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 refusal.calx -o fixture
./fixture
