#!/usr/bin/env bash
# usage: bash reproduce-stock-sniffer-prehatch.sh <native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
extract(){ git -C "$repo" show "$revision:$1" | sed -n "$2"; }
{
echo 'module sniffer_prehatch_fixture'
cat <<'CALX'
const UPDATE_LIMIT:i32=512
pub struct Facts{zero:u32=0u32}
impl Facts{
    pub fn in_tag(self,state:u32,tag:str)->bool{if tag!="minecraft:sniffer_egg_hatch_boost"{panic("native tag")};return state==10u32+self.zero}
    pub fn get_int(self,state:u32,key:String)->i32?{if key!="hatch"{panic("native hatch")};return some(i32.wrap(state+self.zero))}
    pub fn with_int(self,_state:u32,key:String,hatch:i32)->u32 ! String{if key!="hatch"{panic("native hatch")};return u32.wrap(hatch)+self.zero}
}
pub struct Env{facts:Facts}
pub struct EventSource{}
pub struct Level{moss:bool,hatch:u32,crack:bool,pitch:i32=0,delay:i32=0,trace:List<String>=List<String>()}
impl Level{
    pub fn state(self,_f:Facts,x:i32,y:i32,z:i32)->u32 ! String{if x!=4 or y!=5 or z!=4{panic("native support")};return if self.moss{10u32}else{11u32}}
    pub fn level_event(mut self,id:i32,x:i32,y:i32,z:i32,data:i32){
        if not self.moss or id!=3009 or x!=4 or y!=6 or z!=4 or data!=0 or self.delay!=0{panic("native boost")};self.trace.push("boost:{id}")
    }
    pub fn next_int_below(mut self,n:i32)->i32{if n!=300 or self.delay!=0{panic("native delay draw")};self.delay+=1;return 17}
    pub fn schedule_block(mut self,block:u32,x:i32,y:i32,z:i32,delay:i32,priority:i32){
        if block!=1u32 or x!=4 or y!=6 or z!=4 or priority!=0 or self.delay!=1 or delay!=(if self.moss{4017}else{8017}){panic("native egg timer")}
        self.trace.push("schedule:{delay}:0")
    }
    pub fn next_float(mut self)->f32{if not self.crack or self.pitch!=0{panic("native first crack draw")};self.pitch+=1;return 0.25f32}
    pub fn play_sound(mut self,x:i32,y:i32,z:i32,id:String,volume:f32,pitch:f32){
        if x!=4 or y!=6 or z!=4 or id!="block.sniffer_egg.crack" or volume!=0.7f32 or pitch.to_bits()!=0x3f733333u32 or self.pitch!=1 or self.delay!=0{panic("native crack sound")}
        self.trace.push("sound:{id}")
    }
    pub fn set_block_limited(mut self,x:i32,y:i32,z:i32,state:u32,flags:i32,limit:i32)->bool{
        if x!=4 or y!=6 or z!=4 or state!=1u32 or self.hatch!=0u32 or flags!=2 or limit!=512 or self.pitch!=1{panic("native first crack set")};self.hatch=state;return true
    }
    pub fn add_sniffer(mut self,_x:f64,_y:f64,_z:f64,_yaw:f32){self.trace.push(String("unsupported"));panic("birth outside the witness")}
}
fn post(_f:Facts,l:mut Level,event:String,x:f64,y:f64,z:f64,_src:EventSource,state:u32?) ! String{
    if event!="minecraft:block_place" or x!=4.5 or y!=6.5 or z!=4.5 or (state??10u32)!=l.hatch or l.delay!=0{panic("native placement post")}
    l.trace.push("post:{l.hatch}")
}
fn wrap_degrees(n:f32)->f32{return n}
fn destroy_block(_e:Env,l:mut Level,_x:i32,_y:i32,_z:i32,_drops:bool,_none:u32?,_limit:i32)->bool ! String{l.trace.push(String("unsupported"));panic("birth outside the witness")}
fn on_place(f:Facts,level:mut Level,state:u32,block:u32,x:i32,y:i32,z:i32) ! String{
CALX
extract src/world/block_updates.calx '/^pub fn on_place</,/^}$/p' | sed -n '/^    if kind == "SnifferEggBlock" {$/,/^    if kind == "PotentSulfurBlock" {$/p' | sed '1d;$d'
cat <<'CALX'
fn first_crack(e:Env,level:mut Level,state:u32,x:i32,y:i32,z:i32) ! String{
    let f=e.facts
CALX
extract src/world/block_updates.calx '/^    if kind == "SnifferEggBlock" {$/,/^    if kind == "FrogspawnBlock" {$/p' | awk '/^        \/\/ `SnifferEggBlock.tick`/{p=1} /^    if kind == "FrogspawnBlock"/{if(p)exit} p'
cat <<'CALX'
pub fn main() ! String{
    let f=Facts{}
    for (crack,moss,hatch) in [(false,true,0u32),(false,false,1u32),(true,true,0u32),(true,false,0u32)]{
        var l=Level{moss:moss,hatch:hatch,crack:crack}
        if crack{try first_crack(Env{facts:f},mut l,hatch,4,6,4)}
        // Native level setter invokes onPlace for both new and same-block egg states.
        let now=l.hatch;try on_place(f,mut l,now,1u32,4,6,4)
        let trace=l.trace.join(",");let c=if crack{1}else{0};let m=if moss{1}else{0}
        println("{c}|{m}|{hatch}|{trace}")
    }
}
CALX
} > "$work/src/sniffer_prehatch_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/sniffer_prehatch_fixture.calx -o fixture >&2
./fixture
