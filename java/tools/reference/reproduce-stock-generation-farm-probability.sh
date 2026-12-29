#!/usr/bin/env bash
# usage: bash reproduce-stock-generation-farm-probability.sh <native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src/random,src/java,src/hash,cache,tmp}
for path in random/source random/legacy random/worldgen random/xoroshiro java/text hash/md5; do
    git -C "$repo" show "$revision:src/$path.calx" > "$work/src/$path.calx"
done
git -C "$repo" show "$revision:src/world/natural.calx" > "$work/natural.calx"
python3 - "$work" <<'PY_NATIVE'
import sys,re
from pathlib import Path
p=Path(sys.argv[1]);s=(p/'natural.calx').read_text()
start=s.index('pub fn spawn_for_generation<')
start=s.index('    while r.next_float() < chance {',start)
end=s.index('    return none\n}',start)
loop=s[start:end]
def replace(old,new):
 global loop
 assert old in loop,old
 loop=loop.replace(old,new,1)
# The exact native float comparison/pack/attempt/wander control loop.
# The fixtures use open, dry full grass geometry, the pinned biome
# weights/counts and their scalar probability values. Only supported
# cow/pig/chicken finalizers are executed by the scalar geometry adapter.
replace('data = some(s.copy())','data = some(s)')
replace('let count = try spawner.count.sample(mut r)','''if spawner.type_id >= 4 {
            println("{mode}|unknown|{spawner.type_id}")
            return
        }
        let count=4''')
replace('var group: SpawnGroup? = none','var group = 0')
replace('let t = n.types[usize.wrap(spawner.type_id)]','let t = if spawner.type_id==2 { Farm{half_width:0.2f32,height:0.7f32} } else if spawner.type_id==1 { Farm{half_width:0.45f32,height:0.9f32} } else { Farm{half_width:0.45f32,height:1.4f32} }')
replace('let y = top_non_colliding(n, level, t, x, z, ceiling, place.min_y)','let y=64')
replace('if t.flags & SUMMON != 0 and position_ok(n, place, level, spawner.type_id, x, y, z) {','if y==64 {')
replace('if not n.collisions.no_collision_without_fluids(n.facts, level, b, n.liquid) {','if b.min_y<64.0 {')
replace('if not try spawn_rules(n, mobs, place, mut level, spawner.type_id, bx, y, bz, mut region) {','if bx<xo or bx>=xo+16 or bz<zo or bz>=zo+16 {')
a=loop.index('                    var mob = maker.make(')
b=loop.index('                        success = true',a)
b=loop.index('\n                    }',b)+len('\n                    }')
# Scoped exact source draw sequence from Mob.finalize_spawn (species
# branch, ageable group, finalize_mob): one variant choice, 2/3 sounds.
# The received priority list is one verified warm/temperate choice.
loop=loop[:a]+"""                    let turn=r.next_float()*360.0f32
                    assert(spawner.type_id>0)
                    let _variant=region.next_int_below(1)
                    let variant=if warm { 2 } else { 1 }
                    let sound=region.next_int_below(if spawner.type_id==1 { 3 } else { 2 })
                    let baby=group>0 and region.next_float()<=0.05f32
                    let follow=region.triangle(0.0,0.11485000000000001)
                    let left=region.next_float()<0.05f32
                    println("{mode}|{spawner.type_id}|{fx.to_bits()},{fz.to_bits()},{turn.to_bits()},{variant},{sound},{baby},{follow.to_bits()},{left}")
                    group+=1
                    success=true"""+loop[b:]
clamp=re.search(r'^fn clamp\b.*?\n\}',s,re.M|re.S).group()
source="""module stock_generation_farm_probability_fixture
import random.legacy.{LegacyRandom}
import random.worldgen.{WorldgenRandom}
import random.xoroshiro.{XoroshiroRandom}
pub struct Farm{half_width:f32,height:f32}
pub struct Spawner{weight:i32,type_id:i32}
pub struct Aabb{min_x:f64,min_y:f64,min_z:f64,max_x:f64,max_y:f64,max_z:f64}
"""+clamp+"""
fn fixture(mode:i32,seed:i64,biome:i32,warm:bool){
    let xo=48
    let zo=-32
    let chance=if biome<=1 { 0.03f32 } else if biome==2 { 0.04f32 } else { 0.07f32 }
    var list=List<Spawner>()
    if biome<=2 {
        list.push(Spawner{weight:12,type_id:0})
        list.push(Spawner{weight:10,type_id:1})
        list.push(Spawner{weight:10,type_id:2})
        list.push(Spawner{weight:8,type_id:3})
        list.push(Spawner{weight:6,type_id:4})
        if biome==2 { list.push(Spawner{weight:2,type_id:5}) }
    } else {
        list.push(Spawner{weight:10,type_id:6})
        list.push(Spawner{weight:1,type_id:7})
    }
    var total=0
    for spawner in list{total+=spawner.weight}
    var probe=WorldgenRandom.new(LegacyRandom.new(0))
    _=probe.set_decoration_seed(seed,xo,zo)
    println("{mode}|chance|{chance.to_bits()},{probe.next_float().to_bits()}")
    var r=WorldgenRandom.new(LegacyRandom.new(0))
    _=r.set_decoration_seed(seed,xo,zo)
    var initial=XoroshiroRandom.new(seed)
    let positional=initial.fork_positional()
    var named=positional.from_hash_of(String("minecraft:worldgen_region_random"))
    let factory=named.fork_positional()
    var region=factory.at(xo,0,zo)
"""+loop+"""
}
pub fn main(){
    fixture(0,20,0,true)
    fixture(1,20,1,true)
    fixture(2,81,2,true)
    fixture(3,153,3,false)
    fixture(4,153,4,false)
    fixture(5,17,0,true)
    fixture(6,80,1,true)
    fixture(7,152,2,true)
    fixture(8,152,2,false)
    fixture(9,519,0,true)
    fixture(10,2,4,false)
    fixture(11,318,2,true)
    fixture(12,336,2,true)
}
"""
(p/'src/stock_generation_farm_probability_fixture.calx').write_text(source)
PY_NATIVE
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build src/stock_generation_farm_probability_fixture.calx -o fixture >&2
./fixture
