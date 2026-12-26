#!/usr/bin/env bash
# usage: bash reproduce-team-suggestions.sh <calcite checkout> <calx executable>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
git -C "$repo" archive "$revision" src/java/text.calx | tar -x -C "$work"
extract(){ git -C "$repo" show "$revision:$1" | sed -n "$2"; }
{
cat <<'CALX'
module team_fixture
import java.text.{string_hash}
pub struct Component { marker:String }
pub struct Suggestion {start:usize,end:usize,text:String,tooltip:Component?,number:i32?=none}
pub struct Suggestions {start:usize,end:usize,list:List<Suggestion>}
struct Builder {units:List<char>,start:usize,list:List<Suggestion>}
struct Scoreboard{teams:OpenHashMap<String,i32> = OpenHashMap<String,i32>(16,0.75f32)}
impl Scoreboard{
CALX
extract src/world/scoreboard.calx '/^    pub fn team_names(/,/^    }$/p'
echo '}'
extract src/world/scoreboard.calx '/^pub fn color_name(/,/^}$/p'
extract src/nbt/snbt.calx '/^pub fn units_of(/,/^}$/p; /^pub fn from_units(/,/^}$/p'
extract src/command/dispatcher.calx '/^fn matches_part(/,/^}$/p'
extract src/command/dispatcher.calx '/^pub fn create(/,/^}$/p; /^pub fn merge(/,/^}$/p; /^fn same_suggestion(/,/^}$/p; /^fn as_hash_set(/,/^}$/p; /^fn suggestion_hash(/,/^}$/p; /^fn compare_shown(/,/^}$/p'
echo 'fn tooltip_hash(t:Component?)->i32{if t!=none{panic("unexpected tooltip")};return 0}'
echo 'impl Builder {'
extract src/command/dispatcher.calx '/^    pub fn new(input: String, start: usize)/,/^    }$/p; /^    pub fn remaining(/,/^    }$/p; /^    pub fn suggest(mut self, text: own String, tooltip: own Component?)/,/^    }$/p; /^    pub fn suggest_matching(/,/^    }$/p'
cat <<'CALX'
}
fn emit(prefix:str,typed:str,board:Scoreboard,color:bool){
    let command="{prefix}{typed}"
    let start=units_of(String(prefix)).len()
    var b=Builder.new(command.copy(),start)
    if color{
        var names=List<String>()
        for id in 0..16 {names.push(String(color_name(id)))}
        b.suggest_matching(names)
    }else{b.suggest_matching(board.team_names())}
    var parts:List<Suggestions>=[create(command.copy(),b.list.copy())]
    if color{
        var literal=Builder.new(command.copy(),start)
        if "reset".starts_with(String(typed).to_lower_root()){literal.suggest(String("reset"),none)}
        parts.push(create(command.copy(),literal.list.copy()))
    }
    let reply=merge(command.copy(),parts)
    let found=reply.list.map(|s|s.text.copy()).join("|")
    println("{reply.start}:{reply.end}:{found}")
}
fn stage(board:Scoreboard){
    for (prefix,typed,color) in [
        ("/team list ","",false),("/team list ","red",false),("/team list ","RED",false),
        ("/team remove ","b",false),("/team empty ","blue",false),("/team join ","alpha",false),
        ("/team modify ","team.",false),("/team join ","unknown",false),("/team list ","0",false),
        ("team remove ","BL",false),("/execute as \"あ\" run team modify ","r",false),
        ("/team modify red color ","",true),("/team modify red color ","r",true),
        ("/team modify red color ","red",true),("/team modify red color ","RED",true),
        ("/team modify red color ","dark_",true),("/team modify red color ","reset",true),
        ("/team modify red color ","re",true),("/team modify red color ","RESET",true),
        ("/team modify red color ","x",true)
    ]{emit(prefix,typed,board,color)}
}
pub fn main(){
    var board=Scoreboard{}
    emit("/team list ","",board,false)
    for n in ["red","Red","RED","blue","Blue","dark_blue","dark.red","Alpha","team_alpha","team.alpha",
        "t01","t02","t03","t04","t05","t06","t07","t08","t09","t10"]{board.teams.insert(String(n),1)}
    stage(board)
    _=board.teams.remove("Red")
    board.teams.insert(String("Green"),1)
    stage(board)
    var saved=board.team_names();saved.reverse()
    var reopened=Scoreboard{}
    for n in saved {reopened.teams.insert(n.copy(),1)}
    stage(reopened)
}
CALX
} > "$work/src/team_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/team_fixture.calx -o fixture
./fixture
