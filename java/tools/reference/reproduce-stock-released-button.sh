#!/usr/bin/env bash
# usage: bash reproduce-stock-released-button.sh <native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
extract(){ git -C "$repo" show "$revision:$1" | sed -n "$2"; }
{
echo 'module button_vibration_fixture'
extract src/world/vibrations.calx '/^pub const LISTENER_SENSOR:/p; /^pub const LISTENER_CALIBRATED:/p; /^pub fn listener_radius_of(/,/^}$/p; /^pub fn builtin_game_event_path_index(/,/^}$/p; /^pub fn builtin_game_event_index(/,/^}$/p; /^pub const EVENT_FREQ_BY_IDX:/,/^]/p; /^pub const EVENT_RADIUS_BY_IDX:/,/^]/p; /^pub fn frequency(/,/^}$/p; /^pub fn notification_radius(/,/^}$/p'
cat <<'CALX'
pub struct BlockNames{names:List<String>}
impl BlockNames{
    pub fn name(self,block:u32)->String{return self.names[usize(block)].copy()}
}
pub struct Codec{blocks:BlockNames}
pub struct Facts{codec:Codec}
CALX
# Exact predicate, supplied with every pinned stock button name and no broader facts owner.
extract src/world/sources.calx '/^pub fn arrows_press(/,/^}$/p'
cat <<'CALX'
pub fn main(){
    let key=String("minecraft:block_deactivate")
    println("R|block_deactivate|{frequency(key.copy())}|{notification_radius(key)}|{listener_radius_of(LISTENER_SENSOR)}")
CALX
git -C "$repo" show "$revision:src/registry/builtin.calx" | python -c 'import sys,re; source=next(line for line in sys.stdin.read().splitlines() if line.lstrip().startswith("5 => [")); names=[s for s in re.findall(r"\x22([^\x22]+)\x22",source) if s.endswith("_button")]; assert len(names)==15; print("    let names:List<String>=["+",".join("String(\"minecraft:"+s+"\")" for s in names)+"]")'
cat <<'CALX'
    let f=Facts{codec:Codec{blocks:BlockNames{names:names.copy()}}}
    for i in 0usize..names.len(){
        let name=names[i].copy()
        println("B|{name}|{if arrows_press(f,u32.wrap(i)){0}else{1}}")
    }
}
CALX
} > "$work/src/button_vibration_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/button_vibration_fixture.calx -o fixture
./fixture
