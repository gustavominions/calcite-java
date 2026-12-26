#!/usr/bin/env bash
# usage: bash reproduce-resident-tempt-goal.sh <calcite checkout> <calx executable>
set -euo pipefail
source_repo=$(realpath "$1");compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d);trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
extract(){ git -C "$source_repo" show "$revision:src/world/$1.calx" | sed -n "$2"; }
{
cat <<'CALX'
module tempt_fixture
struct Mask { types:List<i32>,visibility:f32 }
struct Follower { id:i32,x:f64,y:f64=64.0,z:f64=8.5,spectator:bool=false,dead:bool=false,tempts:u64=0u64,unseen:bool=false,discrete:bool=false,invisible:bool=false,armor_cover:f32=0.0f32,masks:List<Mask>=List<Mask>() }
struct Looker { id:i32=1,x:f64=8.5,y:f64=64.0,z:f64=8.5,kind:i32=0 }
impl Follower {
CALX
extract experience_orb '/^    pub fn visibility(self, kind: i32)/,/^    }$/p'
echo '}'
# The ordinary non-scaring TemptGoal calls nearest_player with sight=false.
# Specialize only that signature/compile-time false check; keep the selection body.
extract goals '/^pub fn nearest_player<B: CollisionBlocks>(/,/^}$/p' | sed '1c\fn nearest_player(who:Looker,players:List<Follower>,range:f64,from_y:f64,tempting:u64)->i32? {' | sed '/^        if sight and not sees_player(/,+2d'
extract goals '/^pub fn reduced_tick_delay(/,/^}$/p'
cat <<'CALX'
struct Body { id:i32=1 }
struct Living { body:Body=Body() }
struct GoalOwner { living:Living=Living() }
impl GoalOwner {
CALX
extract mob '/^    fn goals_start_at(self, ticks: i32)/,/^    }$/p'
echo '}'
cat <<'CALX'
// The fixture's only active MOVE/LOOK candidates are the ordinary
// TemptGoal(s). stop_pass runs before start_pass; equal-priority
// active control owners cannot be replaced. Each goal has its own calm.
struct GoalState { calm:i32=0,player:i32?=none }
impl GoalState {
    fn can_use(mut self,who:Looker,players:List<Follower>,range:f64,bit:u64)->bool {
        if self.calm > 0 {
            self.calm -= 1
            return false
        }
        self.player=nearest_player(who,players,range,who.y,bit)
        return self.player!=none
    }
    fn stop(mut self) {
        self.player=none
        self.calm=reduced_tick_delay(100)
    }
}
struct Input {x:f64,bits:u64,flags:i32=0,armor:i32=0}
fn observer(id:i32,p:Input)->Follower? {
    // Actual players_in_order does not include removed/other-level rows.
    if p.flags & 12 != 0 { return none }
    var f=Follower {id:id,x:p.x,tempts:p.bits,spectator:p.flags&1!=0,dead:p.flags&2!=0,
       discrete:p.flags&32!=0,invisible:p.flags&64!=0,armor_cover:f32.nearest(f64(p.armor))/4.0f32}
    if p.flags&128!=0 { f.masks.push(Mask {types:[2],visibility:0.5f32}) }
    return some(f)
}
fn inputs(s:i32,t:i32)->(Input,Input) {
    if s==0 {
        if t==1 { return (Input {x:18.5,bits:1u64},Input {x:30.0,bits:1u64}) }
        if t<=4 { return (Input {x:18.5,bits:1u64},Input {x:12.5,bits:1u64}) }
        if t==5 {return (Input {x:18.5,bits:0u64},Input {x:12.5,bits:0u64})}
        if t<=105 {return (Input {x:11.5,bits:1u64,flags:16},Input {x:5.5,bits:1u64})}
        if t<=108 {return (Input {x:11.5,bits:1u64,flags:4},Input {x:5.5,bits:1u64})}
        return (Input {x:11.5,bits:1u64,flags:8},Input {x:5.5,bits:1u64,flags:2})
    }
    if s==1 {
        if t<=4 {return (Input {x:12.5,bits:1u64},Input {x:16.5,bits:2u64})}
        if t<=6 {return (Input {x:12.5,bits:1u64},Input {x:16.5,bits:0u64})}
        if t<=8 {return (Input {x:12.5,bits:1u64},Input {x:10.5,bits:2u64})}
        return (Input {x:12.5,bits:0u64},Input {x:10.5,bits:2u64})
    }
    if s==2 {
        if t<=2 {return (Input {x:11.7,bits:1u64,flags:32},Input {x:12.6,bits:1u64})}
        if t<=4 {return (Input {x:10.5,bits:1u64,flags:64},Input {x:12.49,bits:1u64})}
        if t<=6 {return (Input {x:10.500000000000002,bits:1u64,flags:64},Input {x:12.49,bits:1u64})}
        if t<=8 {return (Input {x:11.1,bits:1u64,flags:64,armor:4},Input {x:12.49,bits:1u64})}
        if t<=10 {return (Input {x:10.5,bits:1u64,flags:128},Input {x:12.49,bits:1u64})}
        if t<=12 {return (Input {x:10.5,bits:1u64,flags:1},Input {x:12.49,bits:1u64})}
        return (Input {x:11.0,bits:1u64},Input {x:6.0,bits:1u64})
    }
    if t<=4 {return (Input {x:11.0,bits:0u64},Input {x:18.5,bits:1u64})}
    return (Input {x:11.0,bits:1u64},Input {x:18.5,bits:1u64})
}
pub fn main(){
    let g=GoalOwner {}
    for s in 0..6 {
        let who=Looker {kind:s}
        let range=if s==2 {4.0} else {10.0}
        let limit=if s<=1 {115} else {16}
        var stick=GoalState {}
        var food=GoalState {}
        for t in 1..=limit {
            let (a,b)=inputs(s,t)
            var players=List<Follower>()
            if let p=observer(100,a){players.push(p)}
            if let p=observer(101,b){players.push(p)}
            if g.goals_start_at(t) {
                if stick.player!=none and not stick.can_use(who,players,range,2u64){stick.stop()}
                if food.player!=none and not food.can_use(who,players,range,1u64){food.stop()}
                if stick.player==none and food.player==none {
                    if s!=1 or not stick.can_use(who,players,range,2u64){
                        _=food.can_use(who,players,range,1u64)
                    }
                }
            }
            let target=stick.player??food.player??0
            println("{s}:{t}:{a.x.to_bits()}:{a.bits}:{a.flags}:{a.armor}:{b.x.to_bits()}:{b.bits}:{b.flags}:{b.armor}:{target}")
        }
    }
}
CALX
} > "$work/src/tempt_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/tempt_fixture.calx -o fixture
./fixture
