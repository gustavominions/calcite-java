#!/usr/bin/env bash
# usage: bash reproduce-scoreboard-suggestions.sh <calcite checkout> <calx executable>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
git -C "$repo" archive "$revision" src/java/text.calx | tar -x -C "$work"
extract(){ git -C "$repo" show "$revision:$1" | sed -n "$2"; }
{
cat <<'CALX'
module scoreboard_fixture
import java.text.{string_hash}
pub struct Component { marker:String }
pub struct Suggestion {start:usize,end:usize,text:String,tooltip:Component?,number:i32?=none}
pub struct Suggestions {start:usize,end:usize,list:List<Suggestion>}
struct Builder {units:List<char>,start:usize,list:List<Suggestion>}
struct Scoreboard {objectives:OpenHashMap<String,i32> = OpenHashMap<String,i32>(16,0.5f32)}
impl Scoreboard{
CALX
extract src/world/scoreboard.calx '/^    pub fn objective_names(/,/^    }$/p'
echo '}'
extract src/world/scoreboard.calx '/^pub fn color_name(/,/^}$/p; /^pub fn custom_criteria(/,/^}$/p'
extract src/world/stats.calx '/^pub fn stat_types(/,/^}$/p; /^pub fn stat_name(/,/^}$/p; /^fn dotted(/,/^}$/p'
echo 'fn stock_entries(registry:String)->List<String>{return match registry{'
for pair in 5:block 7:entity_type 8:item 12:custom_stat; do
    n=${pair%:*}; key=${pair#*:}
    git -C "$repo" show "$revision:src/registry/builtin.calx" | sed -n "s/^        $n => /        \"$key\" => /p"
done
echo '_=>[]}}'
extract src/nbt/snbt.calx '/^pub fn units_of(/,/^}$/p; /^pub fn from_units(/,/^}$/p'
extract src/command/dispatcher.calx '/^fn matches_part(/,/^}$/p; /^pub fn operations(/,/^}$/p'
extract src/command/dispatcher.calx '/^pub fn create(/,/^}$/p; /^pub fn merge(/,/^}$/p; /^fn same_suggestion(/,/^}$/p; /^fn as_hash_set(/,/^}$/p; /^fn suggestion_hash(/,/^}$/p; /^fn compare_shown(/,/^}$/p'
echo 'fn tooltip_hash(t:Component?)->i32{if t!=none{panic("unexpected tooltip")};return 0}'
echo 'impl Builder {'
extract src/command/dispatcher.calx '/^    pub fn new(input: String, start: usize)/,/^    }$/p; /^    pub fn remaining(/,/^    }$/p; /^    pub fn suggest(mut self, text: own String, tooltip: own Component?)/,/^    }$/p; /^    pub fn suggest_matching(/,/^    }$/p'
cat <<'CALX'
}
fn criteria_names()->List<String>{
    var names=custom_criteria()
    for (kind,registry) in stat_types(){
        for value in stock_entries(registry.copy()){
            let whole=if value.contains(":"){value.copy()}else{"minecraft:{value}"}
            names.push(stat_name(kind.copy(),whole))
        }
    }
    assert(names.len()==10188,"stock registry criterion count")
    return names
}
fn emit(stage:i32,prefix:str,typed:str,names:List<String>){
    let command="{prefix}{typed}"
    let start=units_of(String(prefix)).len()
    var b=Builder.new(command.copy(),start)
    b.suggest_matching(names)
    let found=merge(command.copy(),[create(command.copy(),b.list.copy())])
    var capped=List<String>()
    for s in found.list{
        if capped.len()>=1000{break}
        capped.push(s.text.copy())
    }
    println("{stage}\t{command}\t{found.start}\t{found.end-found.start}\t{capped.join("|")}")
}
fn show_stage(stage:i32,board:Scoreboard){
    let names=board.objective_names()
    for (prefix,typed) in [
        ("/scoreboard objectives modify ",""),
        ("/scoreboard objectives remove ","foo"),
        ("/scoreboard objectives remove ","FOO"),
        ("/scoreboard objectives setdisplay sidebar ","dark"),
        ("/scoreboard players set peer1 ",""),
        ("/scoreboard players get peer1 ","b"),
        ("/scoreboard players add @s ","K"),
        ("/scoreboard players remove @s ","unknown"),
        ("/scoreboard players reset @s ","team"),
        ("/scoreboard players display name peer1 ","RED"),
        ("/scoreboard players display numberformat peer1 ","Kills"),
        ("/scoreboard players operation peer1 ","bar"),
        ("/scoreboard players operation peer1 foo += peer2 ",""),
        ("scoreboard objectives remove ","r"),
        ("/execute as \"あ😀\" run scoreboard objectives modify ","F")
    ]{emit(stage,prefix,typed,names)}
}
pub fn main(){
    var board=Scoreboard{}
    emit(0,"/scoreboard objectives remove ","",board.objective_names())
    let initial=["Foo","foo","FOO","fOo","Bar","bar","BAR","Kills","kills","KILLS","Deaths","deaths","dark_blue","team_red","Red","red","RED","dummy","trigger","score"]
    for n in initial{board.objectives.insert(String(n),1)}
    show_stage(1,board)
    _=board.objectives.remove("Bar")
    board.objectives.insert(String("Green"),1)
    show_stage(2,board)
    // Reopen from the physical saved fixture's existing insertion order,
    // not a claim that Java and native pack() have the same list ordering.
    var reopened=Scoreboard{}
    for n in initial{if n!="Bar"{reopened.objectives.insert(String(n),1)}}
    reopened.objectives.insert(String("Green"),1)
    show_stage(3,reopened)
    for typed in ["","=","+","-","<",">","><","%","*","/","x"]{
        emit(3,"/scoreboard players operation peer1 foo ",typed,operations())
    }
    let criteria=criteria_names()
    for typed in ["","dummy","TRIGGER","teamkill.","killedbyteam.","death","minecraft.mined:","minecraft.custom:","minecraft.used:minecraft.diamond","minecraft.killed:minecraft.zom","minecraft.crafted:minecraft.oak_","unknown","HEALTH"]{
        emit(3,"/scoreboard objectives add target ",typed,criteria)
    }
}
CALX
} > "$work/src/scoreboard_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/scoreboard_fixture.calx -o fixture >&2
./fixture
