#!/usr/bin/env bash
# usage: bash reproduce-easy-zombie-body.sh <calcite checkout> <calx executable>
set -euo pipefail
source_repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
git -C "$source_repo" archive "$revision" src/random/{legacy,source}.calx src/java/text.calx | tar -x -C "$work"
extract(){ git -C "$source_repo" show "$revision:src/world/$1.calx" | sed -n "$2"; }
{
cat <<'CALX'
module body_fixture
import random.legacy.{LegacyRandom}
const ZOMBIFIED_PIGLIN:i32 = 1
const HEALTH:i32 = 1
const ADD_VALUE:i32 = 0
const ADD_MULTIPLIED_TOTAL:i32 = 2
struct Identifier { namespace:String,path:String }
struct Modifier { id:Identifier, amount:f64, operation:i32 }
struct Attributes { reinf:f64 = -1.0, resistance:f64 = -1.0 }
fn attribute(name:str)->u32 {
    if name=="spawn_reinforcements" {return 1u32}
    if name=="knockback_resistance" {return 2u32}
    panic("unexpected zero-special attribute")
}
impl Attributes {
    fn set_base(mut self,a:u32,base:f64){if a!=1u32 {panic("unexpected base")}; self.reinf=base}
    fn value(self,a:u32)->f64 {panic("unexpected leader {a} {self.reinf}")}
}
struct Body { random:LegacyRandom }
enum Value { Float(f32) }
struct Data { value:i32 = 0 }
impl Data { fn set(mut self,i:i32,_v:Value){self.value=i;panic("unexpected health write")} }
struct Living { body:Body,attributes:Attributes,data:Data }
struct Mob { species:i32,living:Living }
impl Mob {
    fn add_or_replace(mut self,a:u32,m:Modifier){
        if a!=2u32 or m.id.namespace!="minecraft" or m.id.path!="random_spawn_bonus" or m.operation!=ADD_VALUE {panic("unexpected modifier")}
        self.living.attributes.resistance=m.amount
    }
    fn set_can_break_doors(mut self,on:bool){self.species=0;panic("unexpected leader {on}")}
CALX
extract mob '/^    pub fn zombie_attributes(/,/^    }$/p'
echo '}'
extract body '/^pub fn insecure_uuid(/,/^}$/p'
cat <<'CALX'
pub fn main(){
    for i in 0..512 {
        let seed=(i64(i)-256)*938119i64+1295i64
        var r=LegacyRandom.new(seed)
        let (hi,lo)=insecure_uuid(mut r)
        let turn=r.next_float()*360.0f32
        let constructor=r.raw_seed()
        var m=Mob {species:0,living:Living {body:Body {random:r},attributes:Attributes {},data:Data {}}}
        m.zombie_attributes(0.0f32,true)
        println("{i}:{hi}:{lo}:{turn.to_bits()}:{constructor}:{m.living.attributes.reinf.to_bits()}:{m.living.attributes.resistance.to_bits()}:{m.living.body.random.raw_seed()}")
    }
}
CALX
} > "$work/src/body_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/body_fixture.calx -o fixture
./fixture
