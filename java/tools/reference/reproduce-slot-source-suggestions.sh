#!/usr/bin/env bash
# usage: bash reproduce-slot-source-suggestions.sh <calcite checkout> <calx executable>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp}
extract(){ git -C "$repo" show "$revision:$1" | sed -n "$2"; }
{
cat <<'CALX'
module slot_fixture
struct Component { marker:i32=0 }
struct Suggestion {start:usize,end:usize,text:String,tooltip:Component?}
struct Builder {units:List<char>,start:usize,list:List<Suggestion>}
CALX
extract src/nbt/snbt.calx '/^pub fn units_of(/,/^}$/p; /^pub fn from_units(/,/^}$/p'
extract src/command/dispatcher.calx '/^fn matches_part(/,/^}$/p'
extract src/world/slots.calx '/^pub fn slot_range_names(/,/^}$/p'
echo 'impl Builder {'
extract src/command/dispatcher.calx '/^    pub fn new(input: String, start: usize)/,/^    }$/p; /^    pub fn remaining(/,/^    }$/p; /^    pub fn suggest(mut self, text: own String, tooltip: own Component?)/,/^    }$/p; /^    pub fn suggest_matching(/,/^    }$/p'
cat <<'CALX'
}
fn emit(prefix:str,typed:str){
    let command="{prefix}{typed}"
    let start=units_of(String(prefix)).len()
    var b=Builder.new(command.copy(),start)
    b.suggest_matching(slot_range_names())
    let end=units_of(command).len()
    var found=b.list.map(|s| s.text.copy())
    found.sort()
    if found.is_empty(){println("0:0:")}else{println("{start}:{end}:{found.join("|")}")}
}
pub fn main(){
    for (prefix,typed) in [
        ("/item replace entity @s ",""),
        ("/item replace entity @s ","container."),
        ("/item replace entity @s ","container.1"),
        ("/item replace entity @s ","HOTBAR."),
        ("/item replace entity @s ","hotbar.0"),
        ("/item replace entity @s ","main"),
        ("/item replace entity @s ","*"),
        ("/item replace entity @s ","0"),
        ("/item replace entity @s ","PLAYER."),
        ("/item replace entity @s ","horse."),
        ("/item replace entity @s ","unknown"),
        ("/item replace entity @s ","minecraft:"),
        ("/item replace entity @s hotbar.0 from entity @s ","inventory."),
        ("/item replace entity @s hotbar.0 from block 1 2 3 ","contents"),
        ("/item replace block 1 2 3 ","container."),
        ("/item replace block 1 2 3 container.0 from entity @s ","weapon."),
        ("/item replace block 1 2 3 container.0 from block 1 2 3 ","container.5"),
        ("/item fill entity @s ","armor."),
        ("/item fill entity @s hotbar.* from entity @s ","hotbar."),
        ("/item fill entity @s hotbar.* from block 1 2 3 ","4"),
        ("/item fill block 1 2 3 ","container."),
        ("/item fill block 1 2 3 container.* from entity @s ","player."),
        ("/item fill block 1 2 3 container.* from block 1 2 3 ","27"),
        ("/item override entity @s ","weapon."),
        ("/item override entity @s hotbar.0 from entity @s ","inventory."),
        ("/item override entity @s hotbar.0 from block 1 2 3 ","container.4"),
        ("/item override block 1 2 3 ","container."),
        ("/item override block 1 2 3 container.0 from entity @s ","head"),
        ("/item override block 1 2 3 container.0 from block 1 2 3 ","container."),
        ("/item modify entity @s ","inventory."),
        ("/item modify block 1 2 3 ","container."),
        ("/execute if items entity @s ","weapon."),
        ("/execute unless items entity @s ","armor."),
        ("/execute anchored feet run item replace entity @s ","hotbar."),
        ("/item replace entity \"あ\" ","weapon."),
        ("item replace entity @s ","armor.")
    ] {emit(prefix,typed)}
}
CALX
} > "$work/slot_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 slot_fixture.calx -o fixture
./fixture
