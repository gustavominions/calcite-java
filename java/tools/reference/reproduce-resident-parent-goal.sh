#!/usr/bin/env bash
# usage: bash reproduce-resident-parent-goal.sh <calcite checkout> <calx executable>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src,cache,tmp}
extract(){ git -C "$repo" show "$revision:src/$1.calx" | sed -n "$2"; }
{
cat <<'CALX'
module parent_fixture
const GOAL_CAN_USE:i32=0
const GOAL_CONTINUE:i32=1
const GOAL_START:i32=2
const GOAL_STOP:i32=3
const GOAL_TICK:i32=4
const KIN_PARENT:u32=1u32
const COW:i32=1
const LLAMA:i32=2
fn llama_kind(s:i32)->bool{return s==LLAMA}
struct Aabb {min_x:f64,min_y:f64,min_z:f64,max_x:f64,max_y:f64,max_z:f64}
impl Aabb {
CALX
extract world/collision '/^    pub fn intersects(self, x0: f64,/,/^    }$/p'
cat <<'CALX'
}
struct Body {id:i32,x:f64,y:f64,z:f64}
impl Body {
    fn bounding_box(self)->Aabb{return Aabb{min_x:self.x-0.225,min_y:self.y,min_z:self.z-0.225,max_x:self.x+0.225,max_y:self.y+0.7,max_z:self.z+0.225}}
}
struct Living {body:Body}
struct Kin {id:i32,species:i32,age:i32,alive:bool,x:f64,y:f64,z:f64,bounds:Aabb}
impl Kin {
CALX
extract world/goals '/^    pub fn found_in(self, b: Aabb,/,/^    }$/p'
cat <<'CALX'
}
CALX
extract world/goals '/^fn section_at(v: f64)/,/^}$/p'
extract world/goals '/^pub struct FollowParent {$/,/^}$/p'
extract world/goals '/^pub fn reduced_tick_delay(ticks:/,/^}$/p'
cat <<'CALX'
struct Wrapped {flags:u32}
struct GoalSelector {entries:List<Wrapped>}
impl GoalSelector {
    fn replaceable(self,i:usize)->bool{
CALX
# Exact zero-flags early return, even when a competing MOVE/LOOK goal runs.
extract world/goals '/^    pub fn replaceable(self, i: usize)/,/^        }$/p' | tail -4
cat <<'CALX'
        return false
    }
}
struct Mob {living:Living,age:i32,species:i32,kin:List<Kin>,requests:i32=0}
impl Mob {
    fn look_for_kin(self,asked:u32){
        if asked!=KIN_PARENT or self.kin.is_empty(){panic("fixture kin observation changed")}
    }
    fn kin_of(self,id:i32)->Kin?{
        for k in self.kin { if k.id==id {return some(k)} }
        return none
    }
    fn move_to_entity(mut self,_x:f64,_y:f64,_z:f64,_speed:f64)->bool{
        self.requests+=1
        return true
    }
CALX
extract world/mob '/^    fn parent_kind(self, s: i32)/,/^    }$/p'
extract world/mob '/^    fn goals_start_at(self, ticks: i32)/,/^    }$/p'
extract world/mob '/^    fn distance_sqr_to(self, x: f64,/,/^    }$/p'
# The exact native goal states, with the fixture's known kin observation
# and move_to_entity call receipt instead of the entire native level/AI.
extract world/mob '/^    fn follow_parent_goal<C,/,/^    }$/p' | sed -e '1c\    fn follow_parent_goal(mut self,g:mut FollowParent,call:i32)->bool{' \
    -e 's/self.look_for_kin(KIN_PARENT, none, rows, wake_ctx)/self.look_for_kin(KIN_PARENT)/' \
    -e 's/self.kin_of(id, rows, wake_ctx)/self.kin_of(id)/g' \
    -e 's/self.move_to_entity(lf, f, m, blocks, mut wake_ctx.cache, min_y, k.x, k.y, k.z, g.speed)/self.move_to_entity(k.x,k.y,k.z,g.speed)/'
cat <<'CALX'
}
pub fn main(){
    for scene in 0..4 {
        let child_id=if scene==1 {2} else {1}
        let parent_id=if child_id==1 {2} else {1}
        let competing=scene==1
        let age=if scene==3 {-1} else {-1000}
        let p=14.5
        let kin=Kin {id:parent_id,species:COW,age:0,alive:scene!=2,x:p,y:64.0,z:8.5,
            bounds:Aabb {min_x:p-0.45,min_y:64.0,min_z:8.05,max_x:p+0.45,max_y:65.4,max_z:8.95}}
        var mob=Mob {living:Living{body:Body{id:child_id,x:8.5,y:64.0,z:8.5}},age:age,species:COW,kin:[kin]}
        var g=FollowParent{speed:1.25}
        let selector=GoalSelector{entries:[Wrapped{flags:3u32},Wrapped{flags:0u32}]}
        let ticks=if scene==0 {16} else if scene==1 {24} else if scene==2 {12} else {5}
        for tick in 1..=ticks {
            if mob.goals_start_at(tick) {
                if g.parent!=none and not mob.follow_parent_goal(mut g,GOAL_CONTINUE){
                    _=mob.follow_parent_goal(mut g,GOAL_STOP)
                }
                if g.parent==none and selector.replaceable(1usize) and mob.follow_parent_goal(mut g,GOAL_CAN_USE){
                    _=mob.follow_parent_goal(mut g,GOAL_START)
                }
                if g.parent!=none{_=mob.follow_parent_goal(mut g,GOAL_TICK)}
            }
            println("{scene}|{tick}|{g.parent ?? 0}|{g.recalc}|{mob.requests}|{if competing {1} else {0}}")
            if mob.age<0{mob.age+=1}
        }
    }
}
CALX
} > "$work/src/parent_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/parent_fixture.calx -o fixture
./fixture
