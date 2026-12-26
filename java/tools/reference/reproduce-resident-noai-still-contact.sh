#!/usr/bin/env bash
# usage: bash reproduce-resident-noai-still-contact.sh <calcite checkout> <calx executable> <vanilla server bundle>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2"); bundle=$(realpath "$3")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
[[ $(git -C "$repo" rev-parse HEAD) == "$revision" ]]
python3 - "$repo" "$bundle" <<'PY'
import sys,pathlib,hashlib,zipfile,io,json
repo,bundle=map(pathlib.Path,sys.argv[1:])
assert hashlib.sha1(bundle.read_bytes()).hexdigest()=='20079a472e74225dc17f924ae69eb7710b372f58'
with zipfile.ZipFile(bundle) as outer,zipfile.ZipFile(io.BytesIO(outer.read('META-INF/versions/26.4.1/server-26.4.1.jar'))) as z:
    def tag(name):return json.loads(z.read('data/minecraft/tags/block/'+name+'.json'))['values']
    assert set(tag('climbable'))=={'minecraft:'+x for x in 'ladder vine scaffolding weeping_vines weeping_vines_plant twisting_vines twisting_vines_plant cave_vines cave_vines_plant'.split()}
    assert '#minecraft:climbable' in tag('fall_damage_resetting')
mob=(repo/'src/world/mob.calx').read_text()
inside=(repo/'src/world/inside.calx').read_text()
assert 'let moves = not self.no_ai() and not client_moves(steered) and carries == none and not self.immovable()' in mob
assert 'self.living.body.finish_moves()' in mob and 'if age != 0 and self.living.body.moved_across()' in mob
assert 'Touched.Web => if not self.spider_kind() and self.species != WITHER_BOSS { self.living.web() }' in mob
assert 'self.living.berry_bush()' in mob and 'self.living.body.reset_fall()' in mob
assert 'for z in lz..=hz {\n            for y in ly..=hy {\n                for x in lx..=hx {' in inside
PY
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src,cache,tmp}
for p in "$repo/src/"*; do ln -s "$p" "$work/src/$(basename "$p")"; done
extract(){ git -C "$repo" show "$revision:src/$1.calx" | sed -n "$2"; }
{
cat <<'CALX'
module still_contacts
import world.body.{Body}
CALX
extract world/inside '/^fn center_hits_box(/,/^}$/p'
extract world/inside '/^pub fn box_clip(/,/^}$/p'
extract world/inside '/^fn clip_point(/,/^}$/p'
extract world/inside '/^fn floor(v: f64)/,/^}$/p'
cat <<'CALX'
pub fn main(){
    let widths=[0.9f32,0.9f32,0.9f32,0.9f32,0.4f32,0.6f32,0.6f32]
    let heights=[1.4f32,1.4f32,0.9f32,1.3f32,0.7f32,1.95f32,1.8f32]
    for species in 0..widths.len(){
        for kind in 0..15{
            for geometry in 0..4{
                let x=if geometry==1{7.95}else if geometry==3{8.0-f64(widths[species]/2.0f32)}else{8.5}
                var body=Body.made(1,741i64,x,64.2,8.5,widths[species],heights[species],0.4f32,0.08)
                body.fall=7.5
                body.finish_moves()
                let mv=body.last_moves[0]
                assert(mv.from==mv.to and not body.moved_across(),"stationary/no travel body")
                let target=body.bounding_box().deflate(f64(1.0e-5f32))
                let cy=if geometry==2{65}else{64}
                // Exact native stationary betweenClosed visit from walk(),
                // using the real Body box and center_hits_box. Every
                // carried contact is the stock whole inside cell.
                for z in floor(target.min_z)..=floor(target.max_z){
                    for y in floor(target.min_y)..=floor(target.max_y){
                        for x0 in floor(target.min_x)..=floor(target.max_x){
                            if x0!=8 or y!=cy or z!=8{continue}
                            if kind>=1 and kind<=9 and center_hits_box(f64(x0),f64(y),f64(z),f64(x0)+1.0,f64(y)+1.0,f64(z)+1.0,mv.from,mv.to){
                                body.reset_fall()
                            } else if kind==10 {
                                body.web()
                            } else if kind>=11 {
                                body.make_stuck(f64(0.8f32),0.75,f64(0.8f32))
                                if kind>11 and body.moved_across(){panic("unexpected berry damage")}
                            }
                        }
                    }
                }
                body.accumulate_fall(0.0)
                let (sx,sy,sz)=body.stuck
                println("{species}|{kind}|{geometry}|{body.fall.to_bits()}|{sx.to_bits()}|{sy.to_bits()}|{sz.to_bits()}")
            }
        }
    }
}
CALX
} > "$work/src/still_contacts.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/still_contacts.calx -o fixture
./fixture
