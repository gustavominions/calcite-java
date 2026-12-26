#!/usr/bin/env bash
# usage: bash reproduce-resident-climb-exit.sh <pinned calcite checkout> <calx executable> <vanilla server bundle>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2"); bundle=$(realpath "$3")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
[[ $(git -C "$repo" rev-parse HEAD) == "$revision" ]]
python3 - "$repo" "$bundle" <<'PY'
import sys,pathlib,hashlib,io,zipfile,json
repo,bundle=map(pathlib.Path,sys.argv[1:])
assert hashlib.sha1(bundle.read_bytes()).hexdigest()=='20079a472e74225dc17f924ae69eb7710b372f58'
with zipfile.ZipFile(bundle) as outer, zipfile.ZipFile(io.BytesIO(outer.read('META-INF/versions/26.4.1/server-26.4.1.jar'))) as z:
    assert set(json.loads(z.read('data/minecraft/tags/block/climbable.json'))['values'])=={'minecraft:'+s for s in 'ladder vine scaffolding weeping_vines weeping_vines_plant twisting_vines twisting_vines_plant cave_vines cave_vines_plant'.split()}
living=(repo/'src/world/living.calx').read_text()
assert 'self.climb_clamp(lf, f, blocks)\n        let wanted = (self.body.vx, self.body.vy, self.body.vz)' in living
assert 'if not (self.move_dist > self.next_step) or f.is_air(standing)' in living
assert 'if (self.body.horizontal_collision or self.jumping) and (self.on_climbable' in living
PY
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src,cache,tmp}
for p in "$repo/src/"*; do ln -s "$p" "$work/src/$(basename "$p")"; done
extract(){ git -C "$repo" show "$revision:src/$1.calx" | sed -n "$2"; }
{
cat <<'CALX'
module climb_exit_fixture
import world.body.{Body}
CALX
extract world/living '/^fn clamp(v: f64, lo: f64, hi: f64)/,/^}$/p'
extract world/living '/^pub fn modified_friction(friction: f32, modifier: f32)/,/^}$/p'
cat <<'CALX'
fn travel(body:mut Body,climb:bool){
    // Native Living.ai_start_as exact zero-input snap.
CALX
extract world/living '/^    pub fn ai_start_as(mut self, immobile: bool, can_simulate: bool)/,/^    }$/p' | sed -n '/^        if self.body.vx.abs() < 0.003 {$/,/^        self.xxa =/p' | sed '$d' | sed 's/self.body/body/g'
cat <<'CALX'
    // Native move_relative adds positive zero on all axes.
    body.vx=body.vx+0.0
    body.vy=body.vy+0.0
    body.vz=body.vz+0.0
    if climb{
        // Exact native climb_clamp after a true stock onClimbable,
        // excluding shift, contextual trapdoor and custom movement.
CALX
extract world/living '/^    fn climb_clamp<B/,/^    }$/p' | sed -n '/^        self.body.reset_fall()$/,/^        let (bx, by, bz)/p' | sed '$d' | sed 's/self.body/body/g'
cat <<'CALX'
    }
    let (vx,vy,vz)=(body.vx,body.vy,body.vz)
    let (mx,my,mz)=body.unstuck_move(vx,vy,vz)
    let old_y=body.y
    // Physical geometry fixture certifies unblocked full three-axis
    // move into air, no support/horizontal collision and speed factor1.
    body.x=body.x+mx
    body.y=body.y+my
    body.z=body.z+mz
    // Exact default air factors from travel_in_air; no levitation,
    // no wall climb/jump, no ground friction, ordinary living drag.
    let grav=body.effective_gravity()
    body.vx=body.vx*f64(modified_friction(0.91f32,1.0f32))
    body.vy=(body.vy-grav)*f64(modified_friction(0.98f32,1.0f32))
    body.vz=body.vz*f64(modified_friction(0.91f32,1.0f32))
    let actual_dy=body.y-old_y
    body.accumulate_fall(actual_dy)
}
pub fn main(){
    let widths=[0.9f32,0.9f32,0.9f32,0.9f32]
    let heights=[1.4f32,1.4f32,0.9f32,1.3f32]
    let cases:List<(f64,f64,f64,f64,f64,f64)>=[
        (8.5,64.05,8.5,0.0029,-0.6,-0.0029),
        (8.95,64.25,8.5,0.8,-0.003,0.25),
        (8.05,64.25,8.95,-0.9,-0.6,0.8),
        (8.5,64.9,8.5,0.4,0.25,-0.4),
        (8.5,64.125,8.125,0.0,-0.15,0.0)]
    for species in 0..widths.len(){
        for i in 0..cases.len(){
            let (x,y,z,vx,vy,vz)=cases[i]
            for grav in 0..2{
                var body=Body.made(1,741i64,x,y,z,widths[species],heights[species],0.4f32,0.08)
                body.vx=vx
                body.vy=vy
                body.vz=vz
                body.fall=7.5
                body.no_gravity=grav==1
                for tick in 1..=2{
                    travel(mut body,tick==1)
                    println("{species}|{i}|{grav}|{tick}|{body.x.to_bits()}|{body.y.to_bits()}|{body.z.to_bits()}|{body.vx.to_bits()}|{body.vy.to_bits()}|{body.vz.to_bits()}|{body.fall.to_bits()}")
                }
            }
        }
    }
}
CALX
} > "$work/src/climb_exit_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/climb_exit_fixture.calx -o fixture
./fixture
