#!/usr/bin/env bash
# usage: bash reproduce-resident-ground-navigation.sh <calcite checkout> <calx executable>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src,cache,tmp}
extract(){ git -C "$repo" show "$revision:src/$1.calx" | sed -n "$2"; }
# Keep the fixture tied to the ordinary entity-goal call and the native
# update/read order. These checks deliberately do not execute a full mob.
extract world/mob '/^    fn breed_goal<C, B: CollisionBlocks + NavLevel>/,/^    }$/p' |
    grep -F '_ = self.move_to_entity(lf, f, m, blocks, mut wake_ctx.cache, min_y, k.x, k.y, k.z, g.speed)' >/dev/null
extract world/navigation '/^    pub fn move_to_entity<B: CollisionBlocks + NavLevel,/,/^    }$/p' |
    grep -F 'let p = found else return false' >/dev/null
extract world/navigation '/^    pub fn create_path<B: CollisionBlocks,/,/^    }$/p' |
    grep -F 'ty = surface_of(f, nf, blocks, x, y, z)' >/dev/null
{
cat <<'CALX'
module ground_navigation_fixture
struct Facts {air:u32=2u32,solid:u32=1u32}
impl Facts {
    fn is_air(self,state:u32)->bool{return state & self.air != 0}
    fn is_solid(self,state:u32)->bool{return state & self.solid != 0}
}
struct NavFacts {min_y:i32,top_y:i32}
struct Blocks {scene:i32}
fn state_at(blocks:Blocks,x:i32,y:i32,_z:i32)->u32{
    if y < -64 or y>319{return 2u32}
    if blocks.scene==0 {
        if x==3 and y==63{return 1u32}
        if x==4 and y>=65 and y<=67{return 1u32}
        if x==5 and y==63{return 0u32}
        if x==7 and y==319{return 1u32}
        if x==8 and y==63{return 1u32}
    } else if y==63 and x>=2 and x<=15 {return 1u32}
    return 2u32
}
CALX
extract world/navigation '/^fn surface_of<B: CollisionBlocks>/,/^}$/p' |
    sed '1c\fn surface_of(f: Facts, nf: NavFacts, blocks: Blocks, x: i32, y: i32, z: i32) -> i32 {'
cat <<'CALX'
struct Walker {y:f64,on_ground:bool,in_liquid:bool=false,passenger:bool=false}
struct Path {nodes:List<i32>,id:i32}
struct Navigation {path:Path?=none,next:usize=0,target:(i32,i32,i32)?=none,made:i32=0,
    swimming:bool=false,flying:bool=false,amphibious:bool=false,breaching:bool=false,can_float:bool=false}
impl Navigation {
CALX
extract world/navigation '/^    pub fn is_done(self) -> bool {$/,/^    }$/p'
extract world/navigation '/^    fn can_update(self, w: Walker) -> bool {$/,/^    }$/p'
# The native create_paths gate and reuse branch. The test supplies explicit
# search receipts (one node in a closed room, two in the open fixture).
extract world/navigation '/^    fn create_paths<B: CollisionBlocks,/,/        \/\/ `createPath`/p' |
    sed -e '1c\    fn create_paths(mut self,nf:NavFacts,w:Walker,targets:List<(i32,i32,i32)>,closed:bool) -> Path? {' -e '$d'
cat <<'CALX'
        self.made+=1
        self.target=some(targets[0])
        return some(Path{nodes:if closed {[0]} else {[0,1]},id:self.made})
    }
}
struct Body {id:i32,x:f64,y:f64,z:f64}
struct Living {body:Body}
struct Mob {living:Living}
struct Tempt {stop:f64=2.5}
impl Mob {
CALX
extract world/mob '/^    fn goals_start_at(self, ticks: i32)/,/^    }$/p'
extract world/mob '/^    fn distance_sqr_to(self, x: f64,/,/^    }$/p'
cat <<'CALX'
    fn stops(self,g:Tempt,x:f64,y:f64,z:f64)->bool{
CALX
# Exact ordinary TemptGoal stop predicate, the other branch does move_to_entity.
extract world/mob '/^    fn tempt_goal<B: CollisionBlocks + NavLevel>/,/^    }$/p' |
    grep -F 'if self.distance_sqr_to(x, y, z) < g.stop * g.stop {' |
    sed 's/if /return /;s/ {$//'
cat <<'CALX'
    }
}
pub fn main(){
    let nf=NavFacts{min_y:-64,top_y:319}
    let f=Facts{}
    let surface_blocks=Blocks{scene:0}
    for x in 3..9{
        for y in [63,64,66,70,319]{
            let projected=surface_of(f,nf,surface_blocks,x,y,8)
            println("surface|{x}|{y}|{projected}")
        }
    }
    // scene 0 is the closed room, 1 the open path, 2 dry airborne,
    // 3 the closed room BreedGoal (which always requests moveTo(entity)).
    for scene in 0..4{
        var nav=Navigation{}
        let mob=Mob{living:Living{body:Body{id:1,x:8.5,y:64.0,z:8.5}}}
        let w=Walker{y:64.0,on_ground:scene!=2}
        let blocks=Blocks{scene:if scene==2 {0} else {1}}
        for tick in 1..=15{
            var requests=0
            let x=if scene==3 {14.5} else if tick>=13 and tick<15 {16.5} else if tick>=9 and tick<11 {8.5} else if scene==1 and tick>=5 and tick<9 {3.5} else {14.5}
            let y=if scene==1 and tick>=3 and tick<5 {66.0} else {64.0}
            if mob.goals_start_at(tick){
                if scene!=3 and mob.stops(Tempt{},x,y,8.5){
                    nav.path=none
                } else {
                    requests=1
                    if x<16.0{
                        let bx=i32.saturate(x.floor())
                        let by=surface_of(f,nf,blocks,bx,i32.saturate(y.floor()),8)
                        if let p=nav.create_paths(nf,w,[(bx,by,8)],scene==0 or scene==3){
                            nav.path=some(p)
                            // End-of-turn receipt: closed-room native start-only
                            // path is exhausted; open-room receipt still has a node.
                            nav.next=1usize
                        }
                    }
                }
            }
            println("goal|{scene}|{tick}|{requests}|{nav.made}")
        }
    }
}
CALX
} > "$work/src/ground_navigation_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/ground_navigation_fixture.calx -o fixture
./fixture
