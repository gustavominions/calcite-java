#!/usr/bin/env bash
# usage: bash reproduce-stock-dried-ghast-hydration.sh <native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
extract(){ git -C "$repo" show "$revision:$1" | sed -n "$2"; }
{
echo 'module dried_ghast_fixture'
cat <<'CALX'
const UPDATE_LIMIT:i32=512
pub struct Facts{zero:u32=0u32}
impl Facts{
    pub fn get_bool(self,state:u32,key:str)->bool{if key!="waterlogged"{panic("native wet")};return state>=4u32+self.zero}
    pub fn get_int(self,state:u32,key:String)->i32?{if key!="hydration"{panic("native stage")};return some(i32.wrap((state+self.zero)%4u32))}
    pub fn get_name(self,_state:u32,key:str)->String?{if key!="facing" or self.zero!=0u32{panic("native facing")};return some(String("north"))}
    pub fn with_int(self,state:u32,key:String,age:i32)->u32 ! String{if key!="hydration"{panic("native stage")};return ((state+self.zero)/4u32)*4u32+u32.wrap(age)}
}
pub struct EventSource{}
pub struct Level{scheduled:bool=false,trace:List<String>=List<String>()}
impl Level{
    pub fn has_block_tick(self,block:u32,x:i32,y:i32,z:i32)->bool{
        if block!=1u32 or x!=4 or y!=6 or z!=4{panic("native timer")};return self.scheduled
    }
    pub fn schedule_block(mut self,block:u32,x:i32,y:i32,z:i32,delay:i32,priority:i32){
        if self.scheduled or block!=1u32 or delay!=5000 or priority!=0 or x!=4 or y!=6 or z!=4{panic("native schedule")}
        self.scheduled=true;self.trace.push("schedule:{delay}:{priority}")
    }
    pub fn play_sound(mut self,x:i32,y:i32,z:i32,id:String,volume:f32,pitch:f32){
        if x!=4 or y!=6 or z!=4 or id!="block.dried_ghast.transition" or volume!=1.0f32 or pitch!=1.0f32{panic("native wet sound")}
        self.trace.push("sound:{id}")
    }
    pub fn set_block_limited(mut self,x:i32,y:i32,z:i32,state:u32,flags:i32,limit:i32)->bool{
        if x!=4 or y!=6 or z!=4 or flags!=2 or limit!=512{panic("native stage flags")};let age=state%4u32;self.trace.push("set:{age}:2");return true
    }
    pub fn add_ghastling(mut self,_x:f64,_y:f64,_z:f64,_yaw:f32){self.trace.push(String("unsupported"));panic("wet stage 3 birth outside this witness")}
}
fn remove_block(_f:Facts,l:mut Level,_x:i32,_y:i32,_z:i32)->bool ! String{l.trace.push(String("unsupported"));panic("wet stage 3 birth outside this witness")}
fn post(_f:Facts,l:mut Level,id:String,x:f64,y:f64,z:f64,_src:EventSource,state:u32?) ! String{
    if id!="minecraft:block_change" or x!=4.5 or y!=6.5 or z!=4.5{panic("native old state post")}
    let stage=(state??0u32)%4u32;l.trace.push("post:{stage}")
}
fn schedule_random(f:Facts,level:mut Level,state:u32,block:u32,x:i32,y:i32,z:i32){
CALX
# Exact native random scheduling branch, not any unrelated random block behavior.
extract src/world/random_ticks.calx '/^        } else if kind == DRIED_GHAST {$/,/^        } else if kind == CHORUS_FLOWER {/p' | sed '1d;$d'
cat <<'CALX'
}
fn stage_tick(f:Facts,level:mut Level,state:u32,x:i32,y:i32,z:i32) ! String{
CALX
# Exact native scheduled body; birth calls panic in this fixture and never run.
extract src/world/block_updates.calx '/^    if kind == "DriedGhastBlock" {$/,/^    if kind == "SnifferEggBlock" {$/p' | sed '1d;$d;$!b'
cat <<'CALX'
pub fn main() ! String{
    for hydration in 0..4{for wet in 0..2{
        var level=Level{};let state=u32.wrap(hydration+wet*4)
        schedule_random(Facts{},mut level,state,1u32,4,6,4)
        schedule_random(Facts{},mut level,state,1u32,4,6,4)
        if wet==0 or hydration<3{try stage_tick(Facts{},mut level,state,4,6,4)}
        let trace=level.trace.join(",");println("{hydration}|{wet}|{trace}")
    }}
}
CALX
} > "$work/src/dried_ghast_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/dried_ghast_fixture.calx -o fixture >&2
./fixture
