#!/usr/bin/env bash
# usage: bash reproduce-resident-birth-stat.sh <calcite checkout> <calx executable>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src,cache,tmp}
extract(){ git -C "$repo" show "$revision:src/$1.calx" | sed -n "$2"; }
{
cat <<'CALX'
module bred_fixture
struct Uuid {most:i64,least:i64}
struct Profile {id:Uuid}
struct Stats {bred:i32=0}
impl Stats {
    fn award_custom(mut self,name:str,amount:i32){
        if name!="animals_bred" {panic("unexpected criterion")}
        self.bred+=amount
    }
}
struct Player {removed:bool,dimension:i32,dead:bool,spectator:bool,stats:Stats=Stats{}}
struct Connection {profile:Profile?,playing:bool,player:Player}
struct Server {connections:List<Connection>}
impl Server {
    fn playing(self,slot:usize)->bool{return self.connections[slot].playing}
CALX
# The actual native playing-slot predicate, with two concrete fixture
# connections instead of the server's borrowed optional connection list.
extract server/network '/^    fn playing_slot_of(self, who:/,/^    }$/p' | sed \
    -e '/let cx_cb_40295 = self.connections\[slot\] else continue/d' \
    -e 's/let c = cx_cb_40295.value else panic("empty conn")/let c = self.connections[slot]/'
cat <<'CALX'
    fn choose(self,own_cause:(i64,i64)?,their_cause:(i64,i64)?)->(i64,i64)?{
CALX
# Exact mine-first/partner-fallback selection from bred, before offspring.
extract server/network '/^    fn bred(mut self, d: usize, parent: i32, b: Bred, lf: LivingFacts)/,/^        if b.species == VILLAGER {$/p' | sed -n '/^        var cause: (i64, i64)? = none$/,$p' | sed '$d'
cat <<'CALX'
        return cause
    }
    fn complete(mut self,mine:(i64,i64)?,partner:(i64,i64)?){
        if let cause=self.choose(mine,partner){
            if let slot=self.playing_slot_of(cause){
                var con=self.connections[slot]
CALX
extract server/network '/^    fn bred_for(mut self, con:/,/^        con.player.stats.award_custom("animals_bred", 1)$/p' | tail -1
cat <<'CALX'
                self.connections[slot]=con
            }
        }
    }
}
fn cause_of(which:i32)->(i64,i64)?{
    if which==0{return none}
    return some((1806i64,i64(which)))
}
pub fn main(){
    let mine=[1,1,1,0,3,1,1,1,2,3,0]
    let partner=[2,2,2,2,2,1,2,1,1,2,0]
    for i in 0..mine.len(){
        let pa=i!=1
        let ra=i==2 or i==7
        let pb=true
        let rb=i==4
        var server=Server {connections:[
            Connection{profile:some(Profile{id:Uuid{most:1806,least:1}}),playing:pa,
                player:Player{removed:ra,dimension:1,dead:i==6,spectator:i==6}},
            Connection{profile:some(Profile{id:Uuid{most:1806,least:2}}),playing:pb,
                player:Player{removed:rb,dimension:2,dead:false,spectator:false}}
        ]}
        server.complete(cause_of(mine[i]),cause_of(partner[i]))
        let a=server.connections[0].player
        let b=server.connections[1].player
        println("{i}|{mine[i]}|{partner[i]}|{if pa {1} else {0}}|{if ra {1} else {0}}|{if pb {1} else {0}}|{if rb {1} else {0}}|{a.stats.bred}|{b.stats.bred}")
    }
}
CALX
} > "$work/src/bred_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/bred_fixture.calx -o fixture
./fixture
