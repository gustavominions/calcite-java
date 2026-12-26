#!/usr/bin/env bash
# usage: bash reproduce-stock-wet-sponge-placement.sh <native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
extract(){ git -C "$repo" show "$revision:$1" | sed -n "$2"; }
{
echo 'module wet_sponge_fixture'
extract src/world/water_blocks.calx '/^pub const WET_SPONGE_DRIES:/p'
cat <<'CALX'
const UPDATE_LIMIT:i32=512
pub struct Ids{sponge:u32=1u32}
pub struct Facts{ids:Ids=Ids{}}
impl Facts{pub fn default_state(self,id:u32)->u32{if self.ids.sponge!=id{panic("native sponge")};return id}}
pub struct Level{hot:bool,draw:f32,current:u32=2u32,draws:i32=0,trace:List<String>=List<String>()}
impl Level{
    pub fn water_evaporates(self,_x:i32,_y:i32,_z:i32)->bool{return self.hot}
    pub fn set_block_with_notice(mut self,x:i32,y:i32,z:i32,state:u32,flags:i32,limit:i32)->bool{
        if x!=4 or y!=6 or z!=4 or state!=1u32 or flags!=3 or limit!=512 or self.current!=2u32 or self.draws!=0{panic("native dry nested set")}
        self.current=state;self.trace.push(String("publish:dry:3"));return true
    }
    pub fn level_event(mut self,id:i32,x:i32,y:i32,z:i32,data:i32){if self.current!=1u32 or id!=2009 or data!=0 or x!=4 or y!=6 or z!=4 or self.draws!=0{panic("native dry event")};self.trace.push("event:{id}:{data}")}
    pub fn next_float(mut self)->f32{if self.draws!=0 or self.current!=1u32{panic("native dry RNG")};self.draws+=1;return self.draw}
    pub fn play_sound(mut self,x:i32,y:i32,z:i32,id:str,volume:f32,pitch:f32){if x!=4 or y!=6 or z!=4 or id!="block.wet_sponge.dries" or volume!=1.0f32 or self.draws!=1{panic("native dry sound")};self.trace.push("sound:{pitch.to_bits()}")}
}
CALX
extract src/world/water_blocks.calx '/^pub fn wet_sponge_placed_with_notice</,/^}$/p' | sed '1s/^pub fn wet_sponge_placed_with_notice.*{/pub fn wet_sponge_placed_with_notice(f:Facts,level:mut Level,x:i32,y:i32,z:i32){/;s/, UPDATE_LIMIT, notify)/, UPDATE_LIMIT)/'
cat <<'CALX'
pub fn main(){
    let f=Facts{}
    for (hot,draw) in [(true,0.0f32),(true,0.75f32),(false,0.5f32)]{
        var l=Level{hot:hot,draw:draw}
        wet_sponge_placed_with_notice(f,mut l,4,6,4)
        // Native outer setter checks final block after onPlace and suppresses superseded publication.
        if l.current==2u32{l.trace.push(String("publish:wet:3"))}
        let trace=l.trace.join(",");let h=if hot{1}else{0};println("{h}|{draw.to_bits()}|{trace}")
    }
}
CALX
} > "$work/src/wet_sponge_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/wet_sponge_fixture.calx -o fixture >&2
./fixture
