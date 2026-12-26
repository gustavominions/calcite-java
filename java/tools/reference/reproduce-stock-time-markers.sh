#!/usr/bin/env bash
# usage: bash reproduce-stock-time-markers.sh <native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
git -C "$repo" archive "$revision" src/java/text.calx | tar -x -C "$work"
extract(){ git -C "$repo" show "$revision:$1" | sed -n "$2"; }
{
cat <<'CALX'
module marker_fixture
import java.text.{string_hash}
pub struct Component {marker:String}
pub struct Suggestion {start:usize,end:usize,text:String,tooltip:Component?,number:i32?=none}
pub struct Suggestions {start:usize,end:usize,list:List<Suggestion>}
pub struct Builder {units:List<char>,start:usize,list:List<Suggestion>}
pub struct Identifier {namespace:String,path:String}
impl Identifier{
    pub fn to_string(self)->String{return "{self.namespace}:{self.path}"}
}
CALX
extract src/world/clocks.calx '/^pub struct TimeMarker {/,/^}$/p; /^impl TimeMarker {/,/^}$/p'
extract src/nbt/snbt.calx '/^pub fn units_of(/,/^}$/p; /^pub fn from_units(/,/^}$/p'
extract src/command/dispatcher.calx '/^fn matches_part(/,/^}$/p; /^fn resource_fits(/,/^}$/p; /^pub fn create(/,/^}$/p; /^fn same_suggestion(/,/^}$/p; /^fn as_hash_set(/,/^}$/p; /^fn suggestion_hash(/,/^}$/p; /^fn compare_shown(/,/^}$/p'
echo 'fn tooltip_hash(t:Component?)->i32{if t!=none{panic("unexpected tooltip")};return 0}'
echo 'impl Builder {'
extract src/command/dispatcher.calx '/^    pub fn new(input: String, start: usize)/,/^    }$/p; /^    pub fn remaining(/,/^    }$/p; /^    pub fn suggest(mut self, text: own String, tooltip: own Component?)/,/^    }$/p; /^    pub fn suggest_resources(/,/^    }$/p; /^    pub fn suggest_resources_ending(/,/^    }$/p'
cat <<'CALX'
}
fn emit(prefix:str,typed:str,has:bool){
    let command="{prefix}{typed}"
    let start=units_of(String(prefix)).len()
    var b=Builder.new(command.copy(),start)
    var ids=List<Identifier>()
    if has{for path in ["day","midnight","night","noon"]{ids.push(Identifier{namespace:"minecraft",path:String(path)})}}
    b.suggest_resources(ids)
    let reply=create(command,b.list.copy())
    println("S|{reply.start}|{reply.end}|{reply.list.map(|r|r.text.copy()).join(",")}")
}
pub fn main(){
    // Pinned official day timeline: both visible and integer shorthand hidden rows.
    for (name,tick,shown) in [("day",1000,true),("midnight",18000,true),("night",13000,true),("noon",6000,true),("roll_village_siege",18000,false),("wake_up_from_sleep",0,false)] {
        let marker=TimeMarker{name:Identifier{namespace:"minecraft",path:String(name)},clock:0,ticks:tick,period:some(24000),show_in_commands:shown}
        for total in [-48001i64,-48000,-24001,-24000,-23999,-18000,-1001,-1000,-1,0,1,999,1000,1001,5999,6000,6001,12999,13000,17999,18000,23999,24000,24001,36000,48000,2147483647,2147483648,9876543210987]{
            println("{name}|{total}|{marker.occurs_at(total)}|{marker.resolve_to(total)}")
        }
    }
    for (prefix,typed,has) in [
        ("/time set ","",true),("/time set ","MI",true),("/time set ","minecraft:midnight",true),
        ("/time set ","DAY",true),("/time set ","wake",true),("/time set ","no",true),("/time set ","night",true),
        ("/time of overworld set ","",true),("/time of minecraft:overworld set ","ni",true),
        ("/time of :overworld set ","mi",true),("/time of the_end set ","",false),
        ("/execute run time set ","mi",true),("/time set ","2",true),("/time set ","not_a_marker",true)
    ]{emit(prefix,typed,has)}
}
CALX
} > "$work/src/marker_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/marker_fixture.calx -o fixture
./fixture
