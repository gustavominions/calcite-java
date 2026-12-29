#!/usr/bin/env bash
# usage: bash reproduce-stock-generation-farm-retries.sh <native checkout> <calx compiler> [light|surface]
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src/random,src/java,src/hash,cache,tmp}
for path in random/source random/legacy random/worldgen random/xoroshiro java/text hash/md5; do
    git -C "$repo" show "$revision:src/$path.calx" > "$work/src/$path.calx"
done
git -C "$repo" show "$revision:src/world/natural.calx" > "$work/natural.calx"
git -C "$repo" show "$revision:src/world/mob.calx" > "$work/mob.calx"
git -C "$repo" show "$revision:src/world/collision.calx" > "$work/collision.calx"
python3 - "$work" "${3:-retries}" "$repo" <<'PY'
import sys,re,subprocess
from pathlib import Path
p=Path(sys.argv[1]);s=(p/'natural.calx').read_text();m=(p/'mob.calx').read_text()
start=s.index('pub fn spawn_for_generation<')
start=s.index('    while r.next_float() < chance {',start)
end=s.index('    return none\n}',start)
loop=s[start:end]
def replace(old,new):
 global loop
 assert old in loop,old
 loop=loop.replace(old,new,1)
# Preserve native selection, attempt, continue, success and wandering loops.
# Only the real level/constructor callbacks are replaced by exact facts of the
# four controlled stock fixtures (glass support, stone tag, uphill obstacle,
# transparent short grass). All cases select sheep from pinned plains weights.
replace('data = some(s.copy())','data = some(s)')
replace('let count = try spawner.count.sample(mut r)','assert(spawner.type_id == 0)\n        let count = 4')
replace('var group: SpawnGroup? = none','var group = 0')
replace('let t = n.types[usize.wrap(spawner.type_id)]','let t = Sheep{}')
replace('let y = top_non_colliding(n, level, t, x, z, ceiling, place.min_y)','let y = 64')
replace('if t.flags & SUMMON != 0 and position_ok(n, place, level, spawner.type_id, x, y, z) {',
        'if not (mode == 0 and x == xo+11 and z == zo+13) {')
replace('if not n.collisions.no_collision_without_fluids(n.facts, level, b, n.liquid) {',
        'if mode==2 and b.min_x < f64(xo+12) and b.max_x > f64(xo+11) and b.min_z < f64(zo+5) and b.max_z > f64(zo+4) and b.min_y<65.0 and b.max_y>64.0 {')
replace('if not try spawn_rules(n, mobs, place, mut level, spawner.type_id, bx, y, bz, mut region) {',
        'if mode==1 and bx==xo+12 and bz==zo+4 {')
a=loop.index('                    var mob = maker.make(')
b=loop.index('                        success = true',a)
b=loop.index('\n                    }',b)+len('\n                    }')
loop=loop[:a]+'''                    let turn=r.next_float()*360.0f32
                    let color=sheep_color(0,mut region)
                    let baby=group>0 and region.next_float()<=0.05f32
                    let follow=region.triangle(0.0,0.11485000000000001)
                    let left=region.next_float()<0.05f32
                    println("{mode}|{seed}|{fx.to_bits()},{fz.to_bits()},{turn.to_bits()},{color},{baby},{follow.to_bits()},{left}")
                    group+=1
                    success=true'''+loop[b:]
helper=lambda name,src: re.search(r'^fn '+name+r'\b.*?\n\}',src,re.M|re.S).group()
source='''module stock_generation_farm_retries_fixture
import random.legacy.{LegacyRandom}
import random.source.{RandomSource}
import random.worldgen.{WorldgenRandom}
import random.xoroshiro.{XoroshiroRandom}
pub struct Sheep{half_width:f32=0.45f32,height:f32=1.3f32}
pub struct Spawner{weight:i32,type_id:i32}
pub struct Aabb{min_x:f64,min_y:f64,min_z:f64,max_x:f64,max_y:f64,max_z:f64}
'''+helper('clamp',s)+'\n'+helper('sheep_color',m)+'''
fn fixture(mode:i32,seed:i64,chunk_x:i32,chunk_z:i32){
    let xo=chunk_x*16
    let zo=chunk_z*16
    let chance=0.1f32
    let list=[Spawner{weight:12,type_id:0},Spawner{weight:10,type_id:1},Spawner{weight:10,type_id:2},Spawner{weight:8,type_id:3},Spawner{weight:5,type_id:4},Spawner{weight:1,type_id:5}]
    var total=0
    for spawner in list{total+=spawner.weight}
    var r=WorldgenRandom.new(LegacyRandom.new(0))
    _=r.set_decoration_seed(seed,xo,zo)
    var initial=XoroshiroRandom.new(seed)
    let positional=initial.fork_positional()
    var named=positional.from_hash_of(String("minecraft:worldgen_region_random"))
    let factory=named.fork_positional()
    var region=factory.at(xo,0,zo)
'''+loop+'''
}
pub fn main(){
    fixture(0,5,2,15)
    fixture(1,12,2,2)
    fixture(2,12,2,2)
    fixture(3,12,2,2)
}
'''
if sys.argv[2]=='light':
    # Reuse the pinned, unmodified choice/wander/success loop. Feed the
    # native raw_brightness_gt the actual sky/block values of the Java
    # roof/point-lamp witnesses (independently checked at every ground cell).
    raw=helper('raw_brightness_gt',s).replace('<L: SpawnLevel>(level: L,','(level: Field,')
    field='''pub struct Field { mode:i32 }
impl Field {
    fn light(self, sky:bool, x:i32, y:i32, z:i32) -> i32 {
        assert(y==64)
        if sky { return if self.mode==4 {9} else if self.mode==5 {8} else {5} }
        if self.mode==6 {return 8}
        if self.mode==7 {return 9}
        if self.mode==8 {return (9-(x-46).abs()-(z-33).abs()).max(0)}
        return 0
    }
}
'''
    source=source.replace('fn fixture(',field+raw+'\nfn fixture(')
    source=source.replace('if mode==1 and bx==xo+12 and bz==zo+4 {',
                          'if not raw_brightness_gt(Field{mode:mode},bx,y,bz,0,8) {')
    source=source[:source.index('pub fn main(){')]+'''pub fn main(){
        for mode in 4..9 {fixture(mode,12,2,2)}
    }
'''
elif sys.argv[2]=='surface':
    entity_facts=subprocess.check_output(["git","-C",sys.argv[3],"show", "0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0:src/world/entity_facts.calx"],text=True)
    facts=re.search(r'^pub fn state_path_facts\(\).*?\n\}',entity_facts,re.M|re.S).group()
    top=helper('top_non_colliding',s).replace('<L: SpawnLevel>(n: Natural, level: L, t: TypeFacts,','(n: Field, level: Field, t: Sheep,')
    # Use the native adjustment itself, changing only the field reader's
    # interface. The native land flag table is compiled as-is.
    top=top.replace('n.facts.is_air(', 'level.is_air(').replace('n.paths.pathfindable(', 'n.pathfindable(')
    source=source.replace('height:f32=1.3f32}', 'height:f32=1.3f32,heightmap:i32=0,placement:i32?=some(1)}')
    field='''const COMPUTATION_LAND:u32=0
const NO_RESTRICTIONS:i32=0
const ON_GROUND:i32=1
pub struct Field { mode:i32, paths:List<u32> }
impl Field {
    fn surface(self, heightmap:i32, x:i32, z:i32) -> i32 {
        _=heightmap
        let state=self.spawn_state(x,64,z)
        return if state==89u32 or state==105u32 or state==17621u32 {65} else {64}
    }
    fn is_air(self,state:u32)->bool{_ = self.mode;return state==0u32}
    fn pathfindable(self,state:u32,kind:u32)->bool{
        return ((self.paths[usize(state)]>>(kind*2u32))&3u32)==1u32
    }
    fn spawn_state(self,x:i32,y:i32,z:i32)->u32{
        if y<63 {return 1u32}
        if y==63 {return 9u32}
        if y!=64 {return 0u32}
        if self.mode==11 {return 8589u32}
        if self.mode==12 and x==44 and z==36 {return 8590u32}
        if self.mode==14 and x==47 and z==33 {return 89u32}
        if x!=43 or z!=253 {return 0u32}
        if self.mode==9 {return 89u32}
        if self.mode==10 {return 105u32}
        if self.mode==13 {return 17621u32}
        return 0u32
    }
    fn position(self,x:i32,y:i32,z:i32)->bool{
        let support=self.spawn_state(x,y-1,z)
        let feet=self.spawn_state(x,y,z)
        return support==9u32 and (feet==0u32 or feet==8589u32 or feet==8590u32)
    }
}
'''
    source=source.replace('fn fixture(',facts+'\n'+field+top+'\nfn fixture(')
    source=source.replace('let y = 64','let field=Field{mode:mode,paths:state_path_facts()}\n                let y=top_non_colliding(field,field,t,x,z,false,-64)')
    source=source.replace('if not (mode == 0 and x == xo+11 and z == zo+13) {','if field.position(x,y,z) {')
    # The ordinary snow layer 2 is the static 1/8-high spawn collision
    # box. The native join predicate (not a full-cell substitute) is used.
    collision=open(p/'collision.calx').read()
    source=source.replace('fn fixture(',helper('overlap_by',collision)+'\nfn fixture(')
    source=source.replace('if mode==2 and b.min_x < f64(xo+12) and b.max_x > f64(xo+11) and b.min_z < f64(zo+5) and b.max_z > f64(zo+4) and b.min_y<65.0 and b.max_y>64.0 {',
                          'if mode==12 and overlap_by(b.min_x,b.max_x,44.0,45.0) and overlap_by(b.min_y,b.max_y,64.0,64.125) and overlap_by(b.min_z,b.max_z,36.0,37.0) {')
    source=source.replace('if mode==1 and bx==xo+12 and bz==zo+4 {','if field.spawn_state(bx,y-1,bz)!=9u32 {')
    source=source[:source.index('pub fn main(){')]+'''pub fn main(){
        for mode in 9..15 {
            if mode==9 or mode==10 or mode==13 {fixture(mode,5,2,15)}
            else {fixture(mode,12,2,2)}
        }
    }
'''
elif sys.argv[2]!='retries':
    raise ValueError('unknown stock farm fixture')
(p/'src/stock_generation_farm_retries_fixture.calx').write_text(source)
PY
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build src/stock_generation_farm_retries_fixture.calx -o fixture >&2
./fixture
