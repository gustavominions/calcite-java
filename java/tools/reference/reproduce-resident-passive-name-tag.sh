#!/usr/bin/env bash
# usage: bash reproduce-resident-passive-name-tag.sh <pinned calcite checkout> <calx executable>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
[[ $(git -C "$repo" rev-parse HEAD) == "$revision" ]]
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src,cache,tmp}
for p in "$repo/src/"*; do ln -s "$p" "$work/src/$(basename "$p")"; done
extract(){ git -C "$repo" show "$revision:src/$1.calx" | sed -n "$2"; }
{
cat <<'CALX'
module name_fixture
import registry.codecs.{saved_text}
import nbt.snbt.{parse}
import nbt.tag.{Tag}
const CUSTOM_NAME:i32=2
const INTERACT_SUCCESS:i32=1
struct LivingFacts{}
struct Body{extras:JavaHashMap<String,Tag>=JavaHashMap<String,Tag>()}
enum Value{Name(Tag)}
struct Data{name:Tag}
impl Data{
    fn set(mut self,slot:i32,value:Value){
        if slot!=CUSTOM_NAME{panic("bad slot")}
        match value{Value.Name(t)=>{self.name=t.copy()}}
    }
}
struct Living{body:Body=Body{},data:Data,live:bool}
impl Living{fn alive(self)->bool{return self.live}}
struct Interaction{result:i32,used:bool,consumed_only:bool=false}
struct Mob{living:Living,persistence_required:bool=false}
impl Mob{
    // Actual special branches of johnny_named/bar_named apply to
    // vindicators/withers only, neither is a fixture resident.
    fn johnny_named(self,_lf:LivingFacts,_name:Tag){if not self.living.alive(){panic("dead Johnny")}}
    fn bar_named(self)->bool{return self.persistence_required}
CALX
extract world/mob '/^    pub fn named_by(mut self, lf: LivingFacts, name: Tag)/,/^    }$/p'
cat <<'CALX'
}
fn hex(tag:Tag)->String{
    var bytes=List<u8>()
    match tag.write_any(mut bytes){ok=>{},err(e)=>panic("name NBT {e}")}
    let digits="0123456789abcdef"
    var s=String()
    for b in bytes{
        s.push_str(digits[usize(b/16)..usize(b/16)+1])
        s.push_str(digits[usize(b%16)..usize(b%16)+1])
    }
    return s
}
pub fn main(){
    let cases:List<(str,str)>=[
        ("plain",#""Pip""#),
        ("siblings",#"{text:"Pip",extra:[" Bell"," λ"]}"#),
        ("gold_bold",#"{text:"Daisy",color:"gold",bold:1}"#),
        ("nested",#"{text:"Root",italic:0b,extra:[{text:" branch",color:"aqua",underlined:1b,extra:[" leaf"]},{text:" end",bold:0b}]}"#),
        ("empty_root",#"{text:"",extra:[{text:"Name",color:"blue"},{text:" tag",italic:1b}]}"#),
        ("flags",#"{text:"All",bold:1b,italic:0b,underlined:1b,strikethrough:0b,obfuscated:1b}"#),
        ("unicode",#"{text:"São λ 🐮",color:"light_purple",bold:1b,extra:["終"]}"#),
        ("hex_color",##"{text:"Green",color:"#55FF55",italic:1b}"##),
        ("deep",#"{text:"0",extra:[{text:"1",extra:[{text:"2",color:"yellow",extra:["3"]}]}]}"#),
        ("max_siblings",#"{text:"a",extra:["b","c","d","e","f","g","h","i","j","k","l","m","n","o","p","q"]}"#),
        ("list_name",#"["Hello",{text:" world",color:"red"}]"#),
        ("one_component",#"{text:"Only"}"#)
    ]
    for (id,input) in cases{
        let tag=match parse(String(input)){ok(t)=>t,err(e)=>panic("name fixture {e}")}
        let canonical=saved_text(tag.copy()) ?? panic("no stock component {id}")
        var mob=Mob{living:Living{live:true,data:Data{name:Tag.End}}}
        let used=mob.named_by(LivingFacts{},canonical.copy())
        if used.result!=INTERACT_SUCCESS or not used.used or not used.consumed_only or not mob.persistence_required{panic("name not kept")}
        let saved=mob.living.body.extras[String("CustomName")].copy()
        if saved!=canonical or mob.living.data.name!=canonical{panic("component not copied")}
        var dead=Mob{living:Living{live:false,data:Data{name:Tag.End}}}
        let refused=dead.named_by(LivingFacts{},canonical.copy())
        if refused.used or dead.persistence_required or dead.living.data.name!=Tag.End{panic("named corpse")}
        println("{id}|{hex(tag)}|{hex(saved)}|{hex(mob.living.data.name)}")
    }
}
CALX
} > "$work/src/name_fixture.calx"
python3 - "$repo" <<'PY'
from pathlib import Path
import sys
p=Path(sys.argv[1]);n=(p/'src/server/network.calx').read_text();m=(p/'src/world/mob.calx').read_text()
assert 'tag_name = self.stack_component(s.copy(), String("minecraft:custom_name"))' in n
assert 'if let name = tag_name { mob.named_by(lf, name) }' in n
assert 'if self.species != WITHER_BOSS or self.living.body.bar == none' in m
PY
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/name_fixture.calx -o fixture
./fixture
