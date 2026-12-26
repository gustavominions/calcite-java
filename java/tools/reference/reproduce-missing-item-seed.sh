#!/usr/bin/env bash
# usage: bash reproduce-missing-item-seed.sh <calcite checkout> <calx executable>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src/world}
git -C "$repo" archive "$revision" src/random src/hash/md5.calx src/java/text.calx src/server/counters.calx | tar -x -C "$work"
extract(){ git -C "$repo" show "$revision:$1" | sed -n "$2"; }
{
echo 'module world.uuids'
echo 'import random.xoroshiro.{mix_stafford13}'
extract src/world/uuids.calx '/^pub fn seeded(/,/^}$/p'
} > "$work/src/world/uuids.calx"
{
cat <<'CALX'
module item_fixture
import random.legacy.{LegacyRandom}
import server.counters.{IdBlock,Seeds}
enum Tag { Str(String), Compound(JavaHashMap<String,Tag>), Byte(i8), Short(i16), Int(i32), Long(i64), Float(f32), Double(f64), List(List<Tag>), ByteArray(List<i8>), IntArray(List<i32>), LongArray(List<i64>) }
fn unsigned_zero(v:f64)->f64{return if v==0.0 {0.0}else{v}}
fn unsigned_zero32(v:f32)->f32{return if v==0.0f32 {0.0f32}else{v}}
impl Tag {
CALX
extract src/nbt/tag.calx '/^    pub fn number_double(/,/^    }$/p; /^    pub fn doubles(/,/^    }$/p'
echo '}'
extract src/world/body.calx '/^fn doubles(/,/^}$/p; /^fn finite(/,/^}$/p; /^fn clamp(v:/,/^}$/p; /^pub fn insecure_uuid(/,/^}$/p'
cat <<'CALX'
enum Entry { Warn(String) }
impl Entry {fn warn(s:String)->Entry{return Entry.Warn(s.copy())}}
struct Body {id:i32,uuid:(i64,i64),x:f64,y:f64,z:f64,xo:f64,yo:f64,zo:f64,width:f32,height:f32,eyes:f32,gravity:f64,random:LegacyRandom,y_rot:f32=0.0f32,who:i32=0,sound_source:i32=0,below:f32=0.0f32}
impl Body {
CALX
extract src/world/body.calx '/^    pub fn made(id: i32, seed: i64, x: f64, y: f64, z: f64, width:/,/^    }$/p'
cat <<'CALX'
    fn load_from(mut self,tag:JavaHashMap<String,Tag>,lines:mut List<Entry>)->bool{
        // Actual load_before_rotation coordinate decode, clamp and rejection.
CALX
extract src/world/body.calx '2305,2306p;2319,2321p;2343,2346p'
cat <<'CALX'
        return true
    }
}
struct Named {}
fn floating_data()->Named{return Named{}}
const WHO_ITEM:i32=1
struct ItemEntity {body:Body,stack:Tag,stack_changed:bool,bob:f32,named:Named}
impl ItemEntity {
CALX
extract src/world/item_entity.calx '/^    fn made(id: i32, seed: i64,/ , /^    }$/p; /^    pub fn read(id: i32, seed: i64,/ , /^    }$/p; /^    pub fn is_empty(/,/^    }$/p'
cat <<'CALX'
    fn load_onto(mut self,tag:JavaHashMap<String,Tag>,stack:own Tag?,lines:mut List<Entry>)->bool {
        if not self.body.load_from(tag,mut lines){return false}
CALX
extract src/world/item_entity.calx '/^        self.stack = stack ?? Tag.Compound(JavaHashMap<String, Tag>())$/p'
cat <<'CALX'
        return true
    }
}
enum ReadEntity { Item(ItemEntity) }
struct ItemCodecs { ready:bool }
impl ItemCodecs {
    // The only present stack in the harness is a known ordinary apple; nothing else
    // is decoded here. The absent-field route never calls this sink.
    fn stack(self,t:Tag,partial:bool)->Tag?{
        if not self.ready or not partial {panic("unexpected item decoding")}
        return some(t.copy())
    }
}
struct AdventureKept { marker:i32=0 }
impl AdventureKept {
    fn marked(self,stack:own Tag?)->Tag? {
        if self.marker!=0 {panic("unexpected markings")}
        return stack
    }
}
struct Server {ids:IdBlock,seeds:Seeds,items:ItemCodecs?,adventure_kept:AdventureKept,discarded_item:ItemEntity?=none}
impl Server {
    fn take_entity_id(mut self)->i32{return self.ids.take()}
    fn entity_seed(mut self,id:i32)->i64{return self.seeds.take(id,1511u64)}
    fn entity_read(mut self,tag:JavaHashMap<String,Tag>,lines:mut List<Entry>)->ReadEntity? {
CALX
extract src/server/network.calx '92956,92974p'
cat <<'CALX'
    }
}
fn fixture_item(valid:bool)->JavaHashMap<String,Tag>{
    var tag=JavaHashMap<String,Tag>()
    tag.insert(String("Pos"),Tag.List([Tag.Double(4.5),Tag.Double(64.0),Tag.Double(7.5)]))
    if valid {
        var stack=JavaHashMap<String,Tag>()
        stack.insert(String("id"),Tag.Str(String("minecraft:apple")))
        stack.insert(String("count"),Tag.Int(1))
        tag.insert(String("Item"),Tag.Compound(stack))
    }
    return tag
}
pub fn main(){
    for mode in 0..3 {
        var s=Server{ids:IdBlock.alone(0),seeds:Seeds{base:if mode==0{some(123456i64)}else{none},next:if mode==2{0i64}else{345678i64}},items:some(ItemCodecs{ready:true}),adventure_kept:AdventureKept{}}
        for cycle in 0..2 {
            for i in 0..3 {
                var lines=List<Entry>()
                if s.entity_read(fixture_item(false),mut lines)!=none {panic("missing item admitted")}
                let discarded=s.discarded_item.take() else panic("missing discarded item")
                if not discarded.is_empty() or not lines.is_empty(){panic("unexpected discard")}
                let ReadEntity.Item(o)=s.entity_read(fixture_item(true),mut lines) else panic("valid item rejected")
                println("{mode}:{cycle}:{i}:{o.body.id}:{o.body.random.raw_seed()}:{s.seeds.next}")
            }
        }
        let terminal=s.take_entity_id();println("{mode}:terminal:{terminal}:{s.seeds.next}")
    }
}
CALX
} > "$work/src/item_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/item_fixture.calx -o fixture
./fixture
