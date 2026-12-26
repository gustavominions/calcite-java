#!/usr/bin/env bash
# usage: bash reproduce-kept-armor-stand-ids.sh <calcite checkout> <calx executable>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src/world}
git -C "$repo" archive "$revision" src/random src/hash/md5.calx src/java/text.calx src/resources/identifier.calx src/server/counters.calx | tar -x -C "$work"
extract(){ git -C "$repo" show "$revision:$1" | sed -n "$2"; }
{
echo 'module world.uuids'
echo 'import random.xoroshiro.{mix_stafford13}'
extract src/world/uuids.calx '/^pub fn seeded(/,/^}$/p'
} > "$work/src/world/uuids.calx"
{
cat <<'CALX'
module kept_fixture
import random.legacy.{LegacyRandom}
import resources.identifier.{Identifier}
import server.counters.{IdBlock,Seeds}
enum Tag { Str(String), Compound(JavaHashMap<String,Tag>), List(List<Tag>), Int(i32) }
enum ReadEntity { Kept(Tag) }
enum Difficulty { Easy }
struct Settings { difficulty:Difficulty }
struct World { settings:Settings }
struct Server { ids:IdBlock, world:World }
fn made_on_named(base:Difficulty,_name:String)->bool {
    return base==Difficulty.Easy
}
fn known_names()->List<String> {
    return match 7usize {
CALX
extract src/registry/builtin.calx '/^        7 => /p'
cat <<'CALX'
        _ => [],
    }
}
impl Server {
    fn entity_type_known(self,name:String)->bool {
        if let ok(parsed)=Identifier.parse(name) {
            if self.world.settings.difficulty==Difficulty.Easy and parsed.namespace=="minecraft" {
                return known_names().contains(parsed.path)
            }
        }
        return false
    }
    fn custom_type(self,_name:String)->i32? {
        if self.world.settings.difficulty==Difficulty.Easy {return none}
        panic("fixture")
    }
    fn take_entity_id(mut self)->i32 {return self.ids.take()}
CALX
extract src/server/network.calx '/^    fn kept_ids(/,/^    }$/p; /^    fn skip_entity_ids(/,/^    }$/p; /^    fn read_kept(/,/^    }$/p'
cat <<'CALX'
    fn kept(mut self,input:JavaHashMap<String,Tag>){
        // EntityRoot.split, entity_read's normalized ID and entity_placed's kept branch.
        var bare=input.copy()
        let Tag.Str(raw)=bare["id"].copy() else panic("id")
        let ok(name)=Identifier.parse(raw) else panic("identifier")
        let riders=if bare.contains("Passengers") {
            if let Tag.List(r)=bare.remove("Passengers") {r}else{[]}
        }else{[]}
        var normalized=bare.copy()
        normalized.insert(String("id"),Tag.Str(name.to_string()))
        let ReadEntity.Kept(_)=self.read_kept(normalized)
        var taken=0
        if self.kept_ids(bare)>0 {
            for r in riders {
                if let Tag.Compound(m)=r {taken+=self.kept_ids(m)}
            }
        }
        self.skip_entity_ids(taken)
    }
}
fn row(name:str,riders:List<Tag>)->JavaHashMap<String,Tag>{
    var m=JavaHashMap<String,Tag>()
    m.insert(String("id"),Tag.Str(String(name)))
    if not riders.is_empty(){m.insert(String("Passengers"),Tag.List(riders.copy()))}
    return m
}
fn node(name:str,riders:List<Tag>)->Tag{return Tag.Compound(row(name,riders))}
fn roots()->List<JavaHashMap<String,Tag>> {
    return [
        row("minecraft:armor_stand",[
            node("minecraft:ender_dragon",[node("minecraft:cow",[])]),
            node("mod:unknown",[node("minecraft:pig",[])]),
            node("minecraft:player",[node("minecraft:cow",[])]),
            node("minecraft:armor_stand",[node("minecraft:pig",[])])
        ]),
        row(":armor_stand",[
            node("armor_stand",[]),node("ender_dragon",[]),
            node("player",[node("minecraft:chicken",[])]),
            node("minecraft:Bad",[]),Tag.Compound(JavaHashMap<String,Tag>()),
            node("minecraft:player",[])
        ])
    ]
}
pub fn main(){
    for mode in 0..3 {
        var s=Server{ids:IdBlock.alone(0),world:World{settings:Settings{difficulty:Difficulty.Easy}}}
        var seeds=Seeds{base:if mode==0 {some(123456i64)}else{none},next:if mode==2 {0i64}else{345678i64}}
        for cycle in 0..2 {
            var i=0
            for root in roots(){
                s.kept(root)
                let id=s.take_entity_id()
                var r=LegacyRandom.new(seeds.take(id,1511u64))
                _=r.next_long();_=r.next_long();_=r.next_float();_=r.next_float()
                println("{mode}:{cycle}:{i}:{id}:{r.raw_seed()}:{seeds.next}")
                i+=1
            }
        }
        let terminal=s.take_entity_id()
        println("{mode}:terminal:{terminal}:{seeds.next}")
    }
}
CALX
} > "$work/src/kept_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/kept_fixture.calx -o fixture
./fixture
