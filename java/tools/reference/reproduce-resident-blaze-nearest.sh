#!/usr/bin/env bash
# usage: bash reproduce-resident-blaze-nearest.sh <calcite checkout> <calx executable>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src,cache,tmp}
extract(){ git -C "$repo" show "$revision:src/$1.calx" | sed -n "$2"; }
# Verify the two independent native goals: full-only target selector
# and every-tick attack goal, with standard must-see player targeting.
extract world/mob '/^        if s == BLAZE {$/,/^        }$/p' |
    grep -F 'goals.add(4, FLAG_MOVE | FLAG_LOOK, true, Goal.BlazeAttack(BlazeAttack()))' >/dev/null
extract world/mob '/^        if s == BLAZE {$/,/^        }$/p' |
    grep -F 'self.add_seek(2, SEEK_PLAYER, 10, true)' >/dev/null
{
cat <<'CALX'
module blaze_nearest_fixture
const GOAL_CAN_USE:i32=0
const GOAL_CONTINUE:i32=1
const GOAL_START:i32=2
const GOAL_STOP:i32=3
const GOAL_TICK:i32=4
struct Body {id:i32,x:f64=8.5,y:f64=80.0,z:f64=8.5,height:f32=1.8f32}
struct Living {body:Body,range:f64}
impl Living {
    fn cached_follow_range_val(self,_lf:i32)->f64{return self.range}
}
struct Side {team:i32?=none}
struct Follower {id:i32,x:f64,y:f64,z:f64,height:f32=1.8f32,eyes:f32=1.62f32,spectator:bool=false,dead:bool=false,enemy:bool=true,side:Side=Side{}}
struct Moves {writes:i32=0}
impl Moves {
    fn set_wanted(mut self,_x:f64,_y:f64,_z:f64,_speed:f64){self.writes+=1}
}
struct Look {writes:i32=0}
impl Look {
    fn set_look_at(mut self,_x:f64,_y:f64,_z:f64,_yaw:f32,_pitch:f32){self.writes+=1}
}
struct Mob {living:Living,target:i32?=none,visible:bool=true,charged:bool=false,shots:i32=0,melee:i32=0,moves:Moves=Moves{},look:Look=Look{}}
impl Mob {
    fn target_in(self,players:List<Follower>)->Follower?{
        if let id=self.target {return self.followed(players,id)}
        return none
    }
    fn followed(self,players:List<Follower>,id:i32)->Follower?{
        if id==self.living.body.id {panic("self target")}
        for p in players {if p.id==id{return some(p)}}
        return none
    }
    fn golem_refuses(self,p:Follower)->bool{
        if p.id==self.living.body.id {panic("unexpected self")}
        return false
    }
    fn get_team(self)->i32?{
        if self.living.body.id<1{panic("invalid fixture id")}
        return none
    }
    fn set_target(mut self,target:i32?,_players:List<Follower>){self.target=target}
    fn set_blaze_charged(mut self,charged:bool){self.charged=charged}
    fn blaze_shoots(mut self,dist:f64,xd:f64,yd:f64,zd:f64){
        if dist<=0.0 or xd!=0.0 or yd>=0.0 or zd!=0.0 {panic("fixture shot direction")}
        self.shots+=1
    }
CALX
extract world/mob '/^    fn goals_start_at(self, ticks: i32)/,/^    }$/p'
extract world/mob '/^    fn distance_sqr_to(self, x: f64,/,/^    }$/p'
extract world/mob '/^    fn targeting_continues<B: CollisionBlocks>/,/^    }$/p' | sed \
    -e '1c\    fn targeting_continues(mut self,g:mut Targeting,lf:i32,players:List<Follower>)->bool{' \
    -e '/let me = self.looker()/d' \
    -e 's/if sees_player(m, f, blocks, mut self.live_ai\[0\].sensing, me, p) {/if self.visible {/'
# Exact native attack goal, substitute real held ray visibility receipt
# and action observation counters for full Look/Move/Shown/Fireball hosts.
extract world/mob '/^    fn blaze_goal<B: CollisionBlocks>/,/^    }$/p' | sed \
    -e '1c\    fn blaze_goal(mut self,g:mut BlazeAttack,call:i32,lf:i32,players:List<Follower>)->bool{' \
    -e '/let me = self.looker()/d' \
    -e 's/let sight = sees_player(m, f, blocks, mut self.live_ai\[0\].sensing, me, p)/let sight = self.visible/' \
    -e '/let (ax, ay, az) =/d' \
    -e 's/self.living.show(Shown.Attack((p.id, ax, ay, az)), sounds.len())/self.melee+=1/' \
    -e 's/self.blaze_shoots(dist, xd, yd, zd, sounds)/self.blaze_shoots(dist, xd, yd, zd)/'
cat <<'CALX'
}
CALX
extract world/goals '/^pub struct Targeting {$/,/^}$/p'
extract world/goals '/^pub struct BlazeAttack {$/,/^}$/p'
extract world/goals '/^pub fn reduced_tick_delay(ticks:/,/^}$/p'
cat <<'CALX'
pub fn main(){
    for scene in 0..6{
        let id=if scene==1 or scene==3 {2} else {1}
        let narrow=scene==2 or scene==3
        var mob=Mob{living:Living{body:Body{id:id},range:if narrow {16.0} else {48.0}},target:some(100)}
        var target=Targeting{must_see:true}
        var attack=BlazeAttack{}
        var running=false
        let ticks=if narrow {5} else if scene==4 {81} else if scene==5 {125} else {65}
        for tick in 1..=ticks{
            // The reduced odd tick for ID 2 exposes sight to its attack
            // goal but not to the full target selector. Scene 5 resets
            // the target's memory on a full tick, exactly when firing.
            mob.visible=narrow or scene==4 or tick==1 or (scene==1 and tick==11) or (scene==5 and tick==61)
            let y=if narrow {if tick==1 {if scene==3 {64.5} else {64.0}} else {63.75}} else {64.0}
            let players:List<Follower>=[Follower{id:100,x:8.5,y:y,z:8.5}]
            if mob.goals_start_at(tick){
                // Selection receipt at first turn. Acquisition RNG is not
                // represented by this test; native continuation is.
                if tick>1 and mob.target!=none and not mob.targeting_continues(mut target,0,players){mob.target=none}
                if running and not mob.blaze_goal(mut attack,GOAL_CONTINUE,0,players){
                    _=mob.blaze_goal(mut attack,GOAL_STOP,0,players);running=false
                }
                if not running and mob.blaze_goal(mut attack,GOAL_CAN_USE,0,players){
                    _=mob.blaze_goal(mut attack,GOAL_START,0,players);running=true
                }
            }
            if running{_=mob.blaze_goal(mut attack,GOAL_TICK,0,players)}
            println("{scene}|{tick}|{if mob.visible {1} else {0}}|{y.to_bits()}|{mob.target ?? 0}|{if mob.charged {1} else {0}}|{mob.shots}|{mob.melee}")
        }
    }
}
CALX
} > "$work/src/blaze_nearest_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/blaze_nearest_fixture.calx -o fixture
./fixture
