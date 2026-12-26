#!/usr/bin/env bash
# usage: bash reproduce-score-holder-suggestions.sh <calcite checkout> <calx executable>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
git -C "$repo" archive "$revision" src/java/text.calx | tar -x -C "$work"
extract(){ git -C "$repo" show "$revision:$1" | sed -n "$2"; }
{
cat <<'CALX'
module holder_fixture
import java.text.{string_hash}
pub struct Component {marker:String}
pub struct Suggestion {start:usize,end:usize,text:String,tooltip:Component?,number:i32?=none}
pub struct Suggestions {start:usize,end:usize,list:List<Suggestion>}
struct Builder {units:List<char>,start:usize,list:List<Suggestion>}
struct Objective {name:String,criteria:String}
struct Score {locked:bool, marker:String}
struct Scoreboard {
    objectives:OpenHashMap<String,Objective> = OpenHashMap<String,Objective>(16,0.5f32)
    scores:OpenHashMap<String,OpenHashMap<String,Score>> = OpenHashMap<String,OpenHashMap<String,Score>>(16,0.5f32)
}
impl Scoreboard{
CALX
extract src/world/scoreboard.calx '/^    pub fn all_objectives(/,/^    }$/p; /^    pub fn score(/,/^    }$/p; /^    pub fn holders(/,/^    }$/p'
echo '}'
extract src/nbt/snbt.calx '/^pub fn units_of(/,/^}$/p; /^pub fn from_units(/,/^}$/p'
extract src/command/dispatcher.calx '/^fn matches_part(/,/^}$/p'
extract src/command/dispatcher.calx '/^pub fn create(/,/^}$/p; /^pub fn merge(/,/^}$/p; /^fn same_suggestion(/,/^}$/p; /^fn as_hash_set(/,/^}$/p; /^fn suggestion_hash(/,/^}$/p; /^fn compare_shown(/,/^}$/p'
echo 'fn tooltip_hash(t:Component?)->i32{if t!=none{panic("unexpected tooltip")};return 0}'
echo 'impl Builder {'
extract src/command/dispatcher.calx '/^    pub fn new(input: String, start: usize)/,/^    }$/p; /^    pub fn remaining(/,/^    }$/p; /^    pub fn suggest(mut self, text: own String, tooltip: own Component?)/,/^    }$/p; /^    pub fn suggest_matching(/,/^    }$/p'
cat <<'CALX'
}
fn players()->List<String>{return [String("Alice"),String("Bob"),String("Blue_Fox")]}
fn resolved(board:Scoreboard,token:str)->List<String>{
    // Scope corresponding to holders_of: fixture's exact player-source
    // self/all, named holders and tracked wildcard. No UUID/random/entities.
    if token=="*"{return board.holders()}
    if token=="@s"{return [String("Alice")]}
    if token=="@a"{return players()}
    let raw=String(token)
    if not raw.starts_with("#"){
        for name in players(){
            if raw.to_lower_root()==name.to_lower_root(){return [name.copy()]}
        }
    }
    return [raw]
}
fn enable_names(board:Scoreboard,token:str)->List<String>{
    let names=resolved(board,token)
    var out=List<String>()
    // Native custom_suggestions scoreboard players enable targets objective.
    for o in board.all_objectives(){
        if o.criteria!="trigger"{continue}
        for n in names{
            let open=match board.score(n.copy(),o.name.copy()){
                some(s)=>s.locked,
                none=>true,
            }
            if open{out.push(o.name.copy());break}
        }
    }
    return out
}
fn emit(stage:i32,prefix:String,typed:str,names:List<String>){
    let command="{prefix}{typed}"
    let start=units_of(prefix.copy()).len()
    var b=Builder.new(command.copy(),start)
    // suggest_entities Hint.Name uses the known players, with no tooltips.
    // enable's custom trigger branch uses this same matching provider.
    b.suggest_matching(names)
    let found=merge(command.copy(),[create(command.copy(),b.list.copy())])
    println("{stage}\t{command}\t{found.start}\t{found.end-found.start}\t{found.list.map(|s|s.text.copy()).join("|")}")
}
fn show(stage:i32,board:Scoreboard){
    for (prefix,typed) in [
        ("/scoreboard players list ","Al"),("/scoreboard players set ","BO"),
        ("/scoreboard players get ","fox"),("/scoreboard players add ","Blue_"),
        ("/scoreboard players remove ","Alice"),("/scoreboard players reset ","ALICE"),
        ("/scoreboard players enable ","B"),("/scoreboard players display name ","b"),
        ("/scoreboard players display numberformat ","Fox"),("/scoreboard players operation ","Blue"),
        ("/scoreboard players operation Alice open += ","Al"),
        ("/execute as \"あ\" run scoreboard players set ","a"),("scoreboard players set ","Offline")
    ]{emit(stage,String(prefix),typed,players())}
    for (holder,typed) in [
        ("Alice",""),("ALICE",""),("bob",""),("Blue_Fox",""),
        ("#npc",""),("Offline",""),("*",""),("@a",""),("@s",""),
        ("Alice","OP"),("Bob","shared"),("Alice","all"),("Alice","not"),
        ("#NPC",""),("*","locked")
    ]{
        let prefix="/scoreboard players enable {holder} "
        emit(stage,prefix,typed,enable_names(board,holder))
    }
}
fn goal(board:mut Scoreboard,name:str,criterion:str){
    board.objectives.insert(String(name),Objective{name:String(name),criteria:String(criterion)})
}
fn score(board:mut Scoreboard,holder:str,objective:str,locked:bool){
    let key=String(holder)
    if not board.scores.contains(key){
        board.scores.insert(key.copy(),OpenHashMap<String,Score>(16,0.5f32))
    }
    var held=board.scores[key].copy()
    held.insert(String(objective),Score{locked:locked,marker:String()})
    board.scores.insert(key,held)
}
pub fn main(){
    var board=Scoreboard{}
    show(0,board)
    for n in ["Open","open_red","Locked","Shared","AllOpen","Trigger","trigger","dark_blue"]{goal(mut board,n,"trigger")}
    goal(mut board,"dummy","dummy")
    score(mut board,"Alice","Open",false);score(mut board,"Alice","Locked",true);score(mut board,"Alice","Shared",false)
    score(mut board,"Bob","Open",true);score(mut board,"Bob","Locked",false);score(mut board,"Bob","Shared",false)
    score(mut board,"#npc","Open",false);score(mut board,"#npc","Locked",true)
    for holder in ["Alice","Bob","#npc"]{score(mut board,holder,"AllOpen",false)}
    show(1,board)
    score(mut board,"Alice","Locked",false)
    score(mut board,"Blue_Fox","Open",false)
    show(2,board)
}
CALX
} > "$work/src/holder_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/holder_fixture.calx -o fixture >&2
./fixture
