#!/usr/bin/env bash
# usage: bash reproduce-resident-nearest-continuation.sh <calcite checkout> <calx executable>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src,cache,tmp}
extract(){ git -C "$repo" show "$revision:src/$1.calx" | sed -n "$2"; }
{
cat <<'CALX'
module nearest_fixture
struct Body {id:i32,x:f64=8.5,y:f64=64.0,z:f64=8.5}
struct Living {body:Body,range:f64}
impl Living {
    fn cached_follow_range_val(self,_lf:i32)->f64{return self.range}
}
struct Side {team:i32?=none}
struct Follower {id:i32,x:f64,y:f64,z:f64,spectator:bool=false,dead:bool=false,enemy:bool=true,side:Side=Side{}}
struct Mob {living:Living,target:i32?=none,visible:bool=true}
impl Mob {
    fn target_in(self,players:List<Follower>)->Follower?{
        if let id=self.target {return self.followed(players,id)}
        return none
    }
    fn followed(self,players:List<Follower>,id:i32)->Follower?{
        if id==self.living.body.id {panic("self target")}
        for p in players {if p.id==id {return some(p)}}
        return none
    }
    fn golem_refuses(self,p:Follower)->bool{
        if p.id==self.living.body.id {panic("unexpected self")}
        return false // ordinary zombie, not IronGolem
    }
    fn get_team(self)->i32?{
        if self.living.body.id<1 {panic("invalid fixture id")}
        return none // fixture unteamed target and zombie
    }
    fn set_target(mut self,target:i32?,_players:List<Follower>){self.target=target}
CALX
extract world/mob '/^    fn goals_start_at(self, ticks: i32)/,/^    }$/p'
extract world/mob '/^    fn distance_sqr_to(self, x: f64,/,/^    }$/p'
# Extract actual native continuation. The fixture supplies the visible/blocked
# observer receipt in place of the full native collision ray and sensing cache.
extract world/mob '/^    fn targeting_continues<B: CollisionBlocks>/,/^    }$/p' | sed \
    -e '1c\    fn targeting_continues(mut self,g:mut Targeting,lf:i32,players:List<Follower>)->bool{' \
    -e '/let me = self.looker()/d' \
    -e 's/if sees_player(m, f, blocks, mut self.live_ai\[0\].sensing, me, p) {/if self.visible {/'
cat <<'CALX'
}
CALX
extract world/goals '/^pub struct Targeting {$/,/^}$/p'
extract world/goals '/^pub fn reduced_tick_delay(ticks:/,/^}$/p'
cat <<'CALX'
pub fn main(){
    for scene in 0..5 {
        let id=if scene==1 or scene==3 {2} else {1}
        let narrow=scene==2 or scene==3
        var mob=Mob{living:Living{body:Body{id:id},range:if narrow {4.0} else {35.0}},target:some(100)}
        var g=Targeting{must_see:true}
        let ticks=if narrow {5} else if scene==4 {105} else {65}
        for tick in 1..=ticks {
            mob.visible=narrow or tick==1 or (scene==1 and tick==11) or (scene==4 and tick==41)
            let x=if narrow {if tick==1 {12.5} else {12.75}} else {13.5}
            let players:List<Follower>=[Follower{id:100,x:x,y:64.0,z:8.5}]
            // Start with the actual nearest-player goal already acquired;
            // no claim about the rest of the native acquisition/body RNG.
            if tick>1 and mob.target!=none and mob.goals_start_at(tick) {
                if not mob.targeting_continues(mut g,0,players){mob.target=none}
            }
            println("{scene}|{tick}|{if mob.visible {1} else {0}}|{x.to_bits()}|{mob.target ?? 0}|{g.unseen_ticks}")
        }
    }
}
CALX
} > "$work/src/nearest_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/nearest_fixture.calx -o fixture
./fixture
