#!/usr/bin/env bash
# usage: bash reproduce-managed-dimension-seed-spill.sh <native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src/random,src/java}
for path in random/source random/legacy java/text; do
    git -C "$repo" show "$revision:src/$path.calx" > "$work/src/$path.calx"
done
{
cat <<'CALX'
module managed_dimension_spill_fixture
import random.legacy.{LegacyRandom}
import java.text.{string_hash}
CALX
git -C "$repo" show "$revision:src/random/xoroshiro.calx" | sed -n '/^pub fn mix_stafford13(/,/^}$/p'
git -C "$repo" show "$revision:src/server/play.calx" | sed -n '/^pub fn level_random_seed(/,/^}$/p' |
    sed 's/id: Identifier/name: String/;s/id.to_string()/name/'
cat <<'CALX'
pub struct Level{
    random:LegacyRandom,
    rows:List<String>=List<String>()
}
impl Level{
    pub fn next_double(mut self)->f64{return self.random.next_double()}
    pub fn next_int_below(mut self,bound:i32)->i32{return self.random.next_int_below(bound)}
    pub fn triangle(mut self,mean:f64,spread:f64)->f64{return self.random.triangle(mean,spread)}
    pub fn add_spilled(mut self,x:f64,y:f64,z:f64,part:i32,vx:f64,vy:f64,vz:f64){
        assert(part==1)
        self.rows.push("{x.to_bits()},{y.to_bits()},{z.to_bits()},{vx.to_bits()},{vy.to_bits()},{vz.to_bits()}")
    }
}
fn count_of(stack:i32?)->i32{return stack??0}
fn with_count(_stack:i32,n:i32)->i32?{return some(n)}
CALX
git -C "$repo" show "$revision:src/world/drops.calx" | sed -n '/^pub fn spill_stack</,/^}$/p' |
    sed '1s/pub fn spill_stack<L: DropLevel + RandomSource>(level: mut L, x: i32, y: i32, z: i32, stack: Tag?)/pub fn spill_stack(level: mut Level,x:i32,y:i32,z:i32,stack:i32?)/'
cat <<'CALX'
pub fn main(){
    for base in [5i64,12i64,77i64]{
        let seed=level_random_seed(base,String("local:adopted"))
        var level=Level{random:LegacyRandom.new(seed)}
        spill_stack(mut level,35,100,40,some(1))
        spill_stack(mut level,40,100,40,some(1))
        assert(level.rows.len()==2)
        for i in 0..level.rows.len(){println("{base}|{seed}|{i}|{level.rows[i]}")}
    }
}
CALX
} > "$work/src/managed_dimension_spill_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build src/managed_dimension_spill_fixture.calx -o fixture >&2
./fixture
