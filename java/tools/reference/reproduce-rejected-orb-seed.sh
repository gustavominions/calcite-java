#!/usr/bin/env bash
# usage: bash reproduce-rejected-orb-seed.sh <calcite checkout> <calx executable>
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
module orb_fixture
import random.legacy.{LegacyRandom}
import server.counters.{IdBlock,Seeds}
enum Tag { Byte(i8), Short(i16), Int(i32), Long(i64), Float(f32), Double(f64), List(List<Tag>), ByteArray(List<i8>), IntArray(List<i32>), LongArray(List<i64>) }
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
struct Body {id:i32,uuid:(i64,i64),x:f64,y:f64,z:f64,xo:f64,yo:f64,zo:f64,width:f32,height:f32,eyes:f32,gravity:f64,random:LegacyRandom,sound_source:i32=0,below:f32=0.0f32}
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
struct ExperienceOrb {body:Body,value:i32,value_changed:bool,named:Named}
impl ExperienceOrb {
CALX
extract src/world/experience_orb.calx '/^    fn made(id: i32, seed: i64,/ , /^    }$/p; /^    pub fn loaded(id: i32, seed: i64,/ , /^    }$/p'
cat <<'CALX'
    fn load_onto(mut self,tag:JavaHashMap<String,Tag>,lines:mut List<Entry>)->bool {
        return self.body.load_from(tag,mut lines)
    }
}
enum ReadEntity { Orb(ExperienceOrb) }
struct Server {ids:IdBlock,seeds:Seeds}
impl Server {
    fn take_entity_id(mut self)->i32{return self.ids.take()}
    fn entity_seed(mut self,id:i32)->i64{return self.seeds.take(id,1511u64)}
    fn entity_read(mut self,type_id:String,tag:JavaHashMap<String,Tag>,lines:mut List<Entry>)->ReadEntity? {
CALX
extract src/server/network.calx '92523,92530p'
cat <<'CALX'
        return none
    }
}
fn fixture_pos(i:i32,valid:bool)->JavaHashMap<String,Tag>{
    let nan=f64.from_bits(0x7ff8000000000000u64)
    let coords:List<Tag>=if valid { [Tag.Double(4.5),Tag.Double(64.0),Tag.Double(7.5)] } else if i==0 { [Tag.Double(nan),Tag.Double(64.0),Tag.Double(7.5)] } else if i==1 { [Tag.Float(4.5f32),Tag.Float(f32.nearest(nan)),Tag.Float(7.5f32)] } else { [Tag.Double(4.5),Tag.Double(64.0),Tag.Double(nan),Tag.Double(9.0)] }
    var tag=JavaHashMap<String,Tag>();tag.insert(String("Pos"),Tag.List(coords));return tag
}
pub fn main(){
    for mode in 0..3 {
        var s=Server{ids:IdBlock.alone(0),seeds:Seeds{base:if mode==0{some(123456i64)}else{none},next:if mode==2{0i64}else{345678i64}}}
        for cycle in 0..2 {
            for i in 0..3 {
                var lines=List<Entry>()
                if s.entity_read(String("minecraft:experience_orb"),fixture_pos(i,false),mut lines)!=none {panic("malformed orb admitted")}
                if lines.len()!=1 {panic("missing native rejection")}
                let ReadEntity.Orb(o)=s.entity_read(String("minecraft:experience_orb"),fixture_pos(i,true),mut lines) else panic("valid orb rejected")
                println("{mode}:{cycle}:{i}:{o.body.id}:{o.body.random.raw_seed()}:{s.seeds.next}")
            }
        }
        let terminal=s.take_entity_id();println("{mode}:terminal:{terminal}:{s.seeds.next}")
    }
}
CALX
} > "$work/src/orb_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/orb_fixture.calx -o fixture
./fixture
