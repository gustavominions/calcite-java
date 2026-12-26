#!/usr/bin/env bash
# usage: bash reproduce-kept-local-spawn-count.sh <calcite checkout> <calx executable>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src,cache,tmp}
extract(){ git -C "$repo" show "$revision:src/$1.calx" | sed -n "$2"; }
{
cat <<'CALX'
module counted_fixture
CALX
extract world/entity_facts '/^pub const MONSTER: i32 = 0$/,/^pub const MISC: i32 = 7$/p'
extract world/natural '/^pub fn max_per_chunk(/,/^}$/p'
cat <<'CALX'
// Scalar near-player path for the two-player fixture. Grid optimisations
// are irrelevant here. The mutable fields are those used by the real
// extracted add_mob/can_spawn_local/can_spawn_global methods below.
interface SpawnLevel {
    fn players_near(mut self,chunk_x:i32,chunk_z:i32)->bool
}
struct Near {far:i32=100}
impl SpawnLevel for Near {
    fn players_near(mut self,chunk_x:i32,chunk_z:i32)->bool {
        return chunk_x < self.far and chunk_z < self.far
    }
}
struct SpawnState {
    chunks:i32,
    cat_count:usize=8,
    counts:List<i32>=[0,0,0,0,0,0,0,0],
    local_has:List<bool>=[false,false],
    local:List<i32>=[0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0],
    near_idx:List<usize>=List<usize>(),
    player_under_mask:List<u32>=[127u32,127u32],
    under_cap:List<usize>=[2usize,2usize,2usize,2usize,2usize,2usize,2usize,0usize],
    under_cap_mask:u32=127u32,
    cap_gen:u32=0u32,
    active_players:List<(usize,f64,f64)>
}
impl SpawnState {
    fn players_near_span<L: SpawnLevel>(mut self,level:mut L,chunk_x:i32,chunk_z:i32)->(usize,usize){
        let start=self.near_idx.len()
        if level.players_near(chunk_x,chunk_z){
            let mid_x=f64(chunk_x*16+8)
            let mid_z=f64(chunk_z*16+8)
CALX
# Exact native non-grid player-distance predicate.
extract world/natural '/^                for (i, px, pz) in self.grid.value.active_players {$/,/^                }$/p' | tail -7 | sed 's/self.grid.value.active_players/self.active_players/'
cat <<'CALX'
        }
        return (start,self.near_idx.len())
    }
CALX
extract world/natural '/^    fn add_mob<L: SpawnLevel>/,/^    }$/p'
extract world/natural '/^    pub fn can_spawn_global(self,/,/^    }$/p' | head -3
extract world/natural '/^    pub fn can_spawn_any_local(self,/,/^    }$/p' | head -6
extract world/natural '/^    pub fn can_spawn_local<L: SpawnLevel>/,/^    }$/p'
cat <<'CALX'
}
pub fn main(){
    for i in 0..6 {
        let cat=if i==1 {MONSTER} else {CREATURE}
        let cap=max_per_chunk(cat)
        let other=if i==3 {8} else {7}
        let p2=if i==4 {-112.0} else {328.0}
        let tracked=if i==4 {408} else {578}
        for stage in 0..3 {
            var level=Near {}
            var state=SpawnState {chunks:tracked,active_players:[(0usize,8.0,8.0),(1usize,p2,8.0)]}
            for _ in 0..cap-(if i==5 {2} else {1}) {state.add_mob(mut level,cat,8.5,8.5)}
            // Entity.counted's persistence and removed predicates plus
            // spawn_state_of's full(pos) on an ordinary saved root.
            let full=stage!=1
            let persistence_required=i==2
            let custom_persistence=false
            let removed=false
            if full and not persistence_required and not custom_persistence and not removed {
                state.add_mob(mut level,cat,f64(other*16)+8.5,8.5)
            }
            let allowed=state.can_spawn_global(cat) and state.can_spawn_local(mut level,cat,0,0)
            println("{i}|{stage}|{state.counts[usize.wrap(cat)]}|{state.local[usize.wrap(cat)]}|{state.local[8usize+usize.wrap(cat)]}|{if allowed {1} else {0}}")
        }
    }
}
CALX
} > "$work/src/counted_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/counted_fixture.calx -o fixture
./fixture
