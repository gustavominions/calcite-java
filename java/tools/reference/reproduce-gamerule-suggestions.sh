#!/usr/bin/env bash
# usage: bash reproduce-gamerule-suggestions.sh <calcite checkout> <calx executable>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp}
extract(){ git -C "$repo" show "$revision:$1" | sed -n "$2"; }
# Exact stock literal names from the generated pinned command tree.
git -C "$repo" show "$revision:src/command/tree.calx" | python3 -c '
import re,sys
s=sys.stdin.read()
g=s.split("\"gamerule\", \"keep_inventory\"",1)[1].split("\"give\", \"targets\"",1)[0]
names=["keep_inventory"]+[n for n in re.findall(r"\"([^\"]+)\"",g) if n!="value"]
assert len(names)==118 and len(set(names))==118
print("fn rule_literals()->List<String>{return ["+",".join("\""+n+"\"" for n in names)+"]}")
' > "$work/literals"
{
cat <<'CALX'
module gamerule_fixture
pub struct Component {marker:String}
pub struct Suggestion {start:usize,end:usize,text:String,tooltip:Component?}
pub struct Builder {units:List<char>,start:usize,list:List<Suggestion>}
pub struct Tree {rules:List<String>}
impl Tree{
    fn literal_under(self,root:usize,name:str)->usize?{
        if root==0 and name=="gamerule" and not self.rules.is_empty(){return some(1usize)}
        return none
    }
    fn unlink(mut self,parent:usize,name:str){
        if parent!=1 {panic("wrong parent")}
        self.rules.retain(|r|r!=name)
    }
}
fn full_tree()->Tree{return Tree{rules:rule_literals()}}
CALX
cat "$work/literals"
extract src/storage/level.calx '/^pub const MINECART_IMPROVEMENTS:/p'
extract src/server/commands.calx '/^pub fn full_tree_for(/,/^}$/p'
extract src/world/game_rule_map.calx '/^pub const RULES:/,/^]/p'
extract src/nbt/snbt.calx '/^pub fn units_of(/,/^}$/p; /^pub fn from_units(/,/^}$/p'
echo 'impl Builder {'
extract src/command/dispatcher.calx '/^    pub fn new(input: String, start: usize)/,/^    }$/p; /^    pub fn remaining(/,/^    }$/p; /^    pub fn suggest(mut self, text: own String, tooltip: own Component?)/,/^    }$/p'
cat <<'CALX'
}
fn emit(prefix:str,typed:str,t:Tree,boolean:bool){
    let command="{prefix}{typed}"
    let start=units_of(String(prefix)).len()
    var b=Builder.new(command.copy(),start)
    let lower=b.remaining().to_lower_root()
    if boolean {
        let words=String(prefix).trim().split(" ")
        let name=words[words.len()-1].copy()
        let plain=name.trim_prefix("minecraft:")
        if not t.rules.contains(name.copy()) or not RULES.any(|r| r.0==plain and not r.1) {panic("invalid Boolean fixture")}
        for word in ["true","false"] {
            if String(word).starts_with(lower){b.suggest(String(word),none)}
        }
    }else{
        for name in t.rules {
            if name.to_lower_root().starts_with(lower){b.suggest(name.copy(),none)}
        }
    }
    var names=b.list.map(|s|s.text.copy());names.sort()
    if names.is_empty(){println("0:0:")}else{println("{start}:{units_of(command).len()}:{names.join("|")}")}
}
pub fn main(){
    for flags in [0u32,MINECART_IMPROVEMENTS]{
        let tree=full_tree_for(flags)
        for (prefix,typed,boolean) in [
            ("/gamerule ","",false),("/gamerule ","minecraft:",false),("/gamerule ","spawn",false),
            ("/gamerule ","MINECRAFT:SPAWN",false),("/gamerule ","max_",false),("/gamerule ","max_minecart",false),
            ("/gamerule ","minecraft:max_minecart",false),("/gamerule ","max_minecart_speed",false),
            ("/gamerule ","inventory",false),("/gamerule ","keep_",false),("/gamerule ","KEEP_INVENTORY",false),
            ("/gamerule ","keep_inventory",false),("/gamerule ","minecraft:keep_inventory",false),
            ("/gamerule ","mine",false),("/gamerule ","not_a_rule",false),
            ("/execute run gamerule ","max_",false),("/execute as \"あ\" run gamerule ","spawn",false),
            ("gamerule ","pvp",false),("/gamerule pvp ","",true),("/gamerule minecraft:pvp ","",true),
            ("/gamerule pvp ","f",true),("/gamerule minecraft:pvp ","F",true),("/gamerule pvp ","true",true),
            ("/gamerule keep_inventory ","TRUE",true),("/gamerule minecraft:advance_time ","x",true),
            ("/execute run gamerule advance_time ","tr",true)
        ]{emit(prefix,typed,tree,boolean)}
    }
}
CALX
} > "$work/gamerule_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 gamerule_fixture.calx -o fixture
./fixture
