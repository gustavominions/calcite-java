#!/usr/bin/env bash
# usage: bash reproduce-resident-sheep-shearing.sh <pinned calcite checkout> <calx executable> <vanilla server bundle>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2"); bundle=$(realpath "$3")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
[[ $(git -C "$repo" rev-parse HEAD) == "$revision" ]]
# Authenticate and prove the complete stock root and nested table shapes.
python3 - "$bundle" "$repo" <<'PY'
import sys, hashlib, zipfile, io, json, pathlib
p, repo = map(pathlib.Path, sys.argv[1:])
assert hashlib.sha1(p.read_bytes()).hexdigest() == '20079a472e74225dc17f924ae69eb7710b372f58'
with zipfile.ZipFile(p) as outer, zipfile.ZipFile(io.BytesIO(outer.read('META-INF/versions/26.4.1/server-26.4.1.jar'))) as z:
    def table(path):
        return json.loads(z.read('data/minecraft/loot_table/'+path+'.json'))
    children=[]
    for color in 'white orange magenta light_blue yellow lime pink gray light_gray cyan purple blue brown green red black'.split():
        path='shearing/sheep/'+color
        children.append({'type':'minecraft:loot_table','value':'minecraft:'+path,'condition':{'type':'minecraft:entity_properties','entity':'this','predicate':{'minecraft:components':{'minecraft:sheep/color':color},'minecraft:type_specific/sheep':{'sheared':False}}}})
        assert table(path)=={'type':'minecraft:shearing','random_sequence':'minecraft:'+path,'pools':[{'rolls':{'type':'minecraft:uniform','min':1,'max':3},'entries':[{'type':'minecraft:item','name':'minecraft:'+color+'_wool'}]}]},color
    assert table('shearing/sheep')=={'type':'minecraft:shearing','random_sequence':'minecraft:shearing/sheep','pools':[{'rolls':1,'entries':[{'type':'minecraft:alternatives','children':children}]}]}
loot=(repo/'src/world/loot.calx').read_text()
network=(repo/'src/server/network.calx').read_text()
assert 'if kept.len() == 1 {\n            create(loot, f, level, mut random, params, mut roll, kept[0], wrapped, mut out)\n            continue\n' in loot
assert 'table_items(loot, f, level, mut random, params, mut roll, read, some(id.copy()), through, mut out)' in loot
assert 'return some(random.next_int_below(high - low + 1) + low)' in loot
assert 'var random = self.levels[d].lend_sequence(name.copy())' in network
assert 'let (px, py, pz) = mob.wool_push()' in network
assert 'ItemEntity.new(made, seed, mx, my + 1.0, mz, one.copy())' in network
PY
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src,cache,tmp}
for p in "$repo/src/"*; do ln -s "$p" "$work/src/$(basename "$p")"; done
extract(){ git -C "$repo" show "$revision:src/$1.calx" | sed -n "$2"; }
{
cat <<'CALX'
module sheep_fixture
import world.random_sequences.{RandomSequences}
import random.legacy.{LegacyRandom}
import random.xoroshiro.{mix_stafford13}
struct Body { random:LegacyRandom }
struct Living { body:Body }
struct Mob { living:Living }
impl Mob {
CALX
extract world/mob '/^    pub fn wool_push(mut self)/,/^    }$/p'
echo '}'
extract world/body '/^pub fn insecure_uuid(/,/^}$/p'
cat <<'CALX'
pub fn main(){
    var seq=RandomSequences.fresh()
    var sound_seeds=0i64
    let name=String("minecraft:shearing/sheep")
    for i in 0..32 {
        // Exactly one native uniform draw: authenticated tables have one
        // eligible root alternative and one positive child item per roll.
        var random=seq.lend(name.copy(),42i64,none)
        let count=random.next_int_below(3)+1
        let (lo,hi)=random.random.seeds()
        seq.give_back(name.copy(),random)
        let base=i64(i)*198719i64+38801i64
        var sheep_rng=LegacyRandom.new(mix_stafford13(base^1i64))
        _=insecure_uuid(mut sheep_rng)
        _=sheep_rng.next_float()
        var mob=Mob {living:Living {body:Body {random:sheep_rng}}}
        // ServerLevel.play_from_entity: separate level sound stream.
        sound_seeds += -7046029254386353131
        let sound=mix_stafford13(sound_seeds)
        var pushes=List<(f64,f64,f64)>()
        for _ in 0..count {pushes.push(mob.wool_push())}
        println("shear|{i}|{i%16}|{count}|{lo}|{hi}|{mob.living.body.random.raw_seed()}|{sound}")
        for j in 0..count {
            let made=j+2
            var r=LegacyRandom.new(mix_stafford13(base^i64(made)))
            let (most,least)=insecure_uuid(mut r)
            _=r.next_float()*3.1415927f32*2.0f32
            let yaw=r.next_float()*360.0f32
            let dx=r.next_double()*0.2-0.1
            let dz=r.next_double()*0.2-0.1
            let (px,py,pz)=pushes[usize.wrap(j)]
            let vx=dx+px
            let vy=0.2+py
            let vz=dz+pz
            println("drop|{i}|{made}|{most}|{least}|{yaw.to_bits()}|{vx.to_bits()}|{vy.to_bits()}|{vz.to_bits()}|{r.raw_seed()}")
        }
    }
}
CALX
} > "$work/src/sheep_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/sheep_fixture.calx -o fixture
./fixture
