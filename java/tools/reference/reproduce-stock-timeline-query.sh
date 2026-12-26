#!/usr/bin/env bash
# usage: bash reproduce-stock-timeline-query.sh <native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
git -C "$repo" archive "$revision" src/java/text.calx | tar -x -C "$work"
extract(){ git -C "$repo" show "$revision:$1" | sed -n "$2"; }
{
cat <<'CALX'
module timeline_fixture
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
extract src/world/clocks.calx '/^pub struct ClockTimeline {/,/^}$/p; /^impl ClockTimeline {/,/^}$/p'
extract src/nbt/snbt.calx '/^pub fn units_of(/,/^}$/p; /^pub fn from_units(/,/^}$/p'
extract src/command/dispatcher.calx '/^fn matches_part(/,/^}$/p; /^fn resource_fits(/,/^}$/p; /^pub fn create(/,/^}$/p; /^fn same_suggestion(/,/^}$/p; /^fn as_hash_set(/,/^}$/p; /^fn suggestion_hash(/,/^}$/p; /^fn compare_shown(/,/^}$/p'
echo 'fn tooltip_hash(t:Component?)->i32{if t!=none{panic("unexpected tooltip")};return 0}'
echo 'impl Builder {'
extract src/command/dispatcher.calx '/^    pub fn new(input: String, start: usize)/,/^    }$/p; /^    pub fn remaining(/,/^    }$/p; /^    pub fn suggest(mut self, text: own String, tooltip: own Component?)/,/^    }$/p; /^    pub fn suggest_resources(/,/^    }$/p; /^    pub fn suggest_resources_ending(/,/^    }$/p'
cat <<'CALX'
}
fn emit(prefix:str,typed:str,kind:i32){
    let command="{prefix}{typed}"
    let start=units_of(String(prefix)).len()
    var b=Builder.new(command.copy(),start)
    if kind==2{
        if "repetition".starts_with(String(typed).to_lower_root()){b.suggest(String("repetition"),none)}
    }else{
        var ids=List<Identifier>()
        for path in ["day","early_game","moon","villager_schedule"]{ids.push(Identifier{namespace:"minecraft",path:String(path)})}
        b.suggest_resources(ids)
        let lower=String(typed).to_lower_root()
        if "time".starts_with(lower){b.suggest(String("time"),none)}
        if kind==0 and "gametime".starts_with(lower){b.suggest(String("gametime"),none)}
    }
    let reply=create(command,b.list.copy())
    println("S|{reply.start}|{reply.end}|{reply.list.map(|r|r.text.copy()).join(",")}")
}
pub fn main(){
    for (name,period) in [("day",24000),("early_game",0),("moon",192000),("villager_schedule",24000)]{
        let t=ClockTimeline{name:Identifier{namespace:"minecraft",path:String(name)},clock:0,period:if period==0{none}else{some(period)}}
        for total in [-9876543210987i64,-192001,-192000,-191999,-48001,-48000,-24001,-24000,-23999,-1,0,1,23999,24000,24001,191999,192000,192001,2147483647,2147483648,51539607552000,51539607551999,9876543210987,9223372036854775807]{
            println("{name}|{total}|{t.current_ticks(total)}|{t.period_count(total)}")
        }
    }
    for (prefix,typed,kind) in [
        ("/time query ","",0),("/time query ","M",0),("/time query ","game",0),
        ("/time query ","minecraft:day",0),("/time query ","day",0),("/time query ","not_a_timeline",0),
        ("/time of overworld query ","",1),("/time of the_end query ","mi",1),
        ("/time of :overworld query ","EAR",1),("/execute run time query ","mo",0),
        ("/time query minecraft:day ","",2),("/time query minecraft:moon ","r",2),
        ("/time of overworld query early_game ","REP",2),("/time query day ","repetition",2)
    ]{emit(prefix,typed,kind)}
}
CALX
} > "$work/src/timeline_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/timeline_fixture.calx -o fixture
./fixture
