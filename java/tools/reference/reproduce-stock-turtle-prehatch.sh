#!/usr/bin/env bash
# usage: bash reproduce-stock-turtle-prehatch.sh <native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
extract(){ git -C "$repo" show "$revision:$1" | sed -n "$2"; }
{
echo 'module turtle_prehatch_fixture'
cat <<'CALX'
const BLOCK_BROKEN:i32=2001
pub struct Config{sand:List<u32>=[10u32,11u32,12u32]}
pub struct Facts{zero:u32=0u32}
impl Facts{
    pub fn in_set(self,state:u32,set:List<u32>)->bool{for n in set{if n+self.zero==state{return true}};return false}
    pub fn in_tag(self,state:u32,key:str)->bool{if key!="minecraft:sand"{panic("native sand tag")};return self.in_set(state,[10u32,11u32,12u32])}
    pub fn get_int(self,state:u32,key:String)->i32?{let egg=state+self.zero;return if key=="hatch"{some(i32.wrap(egg%3u32))}else if key=="eggs"{some(i32.wrap(egg/3u32)+1)}else{none}}
    pub fn with_int(self,state:u32,key:String,hatch:i32)->u32 ! String{if key!="hatch"{panic("native hatch")};return ((state+self.zero)/3u32)*3u32+u32.wrap(hatch)}
}
pub struct Level{support:u32,chance:f32,draw:f32,current:u32,draws:i32=0,trace:List<String>=List<String>()}
impl Level{
    pub fn hatch_chance(self,_x:i32,_y:i32,_z:i32)->f32{return self.chance}
    pub fn next_float(mut self)->f32{self.draws+=1;if self.draws==1{return self.draw};if self.draws==2{return 0.25f32};panic("unexpected native draw")}
    pub fn state(self,_f:Facts,x:i32,y:i32,z:i32)->u32 ! String{if x!=4 or y!=5 or z!=4{panic("native support")};return self.support}
    pub fn play_sound(mut self,x:i32,y:i32,z:i32,id:String,volume:f32,pitch:f32){
        if x!=4 or y!=6 or z!=4 or id!="entity.turtle.egg_crack" or volume!=0.7f32 or pitch.to_bits()!=0x3f733333u32 or self.draws!=2{panic("native crack sound")}
        self.trace.push("sound:{id}")
    }
    pub fn level_event(mut self,id:i32,x:i32,y:i32,z:i32,data:i32){if x!=4 or y!=6 or z!=4 or id!=2012 or data!=15{panic("native onPlace")};self.trace.push("place:{id}:{data}")}
    pub fn set_block(mut self,x:i32,y:i32,z:i32,state:u32,flags:i32)->bool{
        if x!=4 or y!=6 or z!=4 or flags!=2 or self.draws!=2 or state!=self.current+1u32{panic("native flags2")}
        self.current=state
        // Native same-block setter invokes TurtleEggBlock.onPlace before outward flags2.
        match placed(Facts{},mut self,x,y,z){ok=>{},err(e)=>panic(e)}
        let hatch=state%3u32;self.trace.push("set:{hatch}:{flags}");return true
    }
    pub fn add_turtle(mut self,_x:f64,_y:f64,_z:f64,_home:(i32,i32,i32)){self.trace.push(String("unsupported"));panic("birth outside prehatch witness")}
}
fn post_at_block(_f:Facts,l:mut Level,id:String,x:i32,y:i32,z:i32,state:u32?) ! String{
    let old=state??100u32;if id!="block_change" or x!=4 or y!=6 or z!=4 or old+1u32!=l.current{panic("native old-state post")}
    let hatch=old%3u32;l.trace.push("post:{hatch}")
}
fn remove_block(_f:Facts,l:mut Level,_x:i32,_y:i32,_z:i32)->bool ! String{l.trace.push(String("unsupported"));panic("birth outside prehatch fixture")}
fn placed(f:Facts,level:mut Level,x:i32,y:i32,z:i32) ! String{
CALX
extract src/world/block_updates.calx '/^pub fn on_place</,/^}$/p' | sed -n '/^    if kind == "TurtleEggBlock" {$/,/^    }$/p' | sed '1d'
extract src/world/random_ticks.calx '/^    fn egg_tick</,/^    }$/p' | sed '1s/^    fn egg_tick.*{/fn egg_tick(cfg:Config,f:Facts,level:mut Level,state:u32,x:i32,y:i32,z:i32) ! String{/;s/self.sand/cfg.sand/'
cat <<'CALX'
pub fn main() ! String{
    for (eggs,hatch,support,chance,draw) in [(1,0,10u32,1.0f32,0.999f32),(4,1,11u32,1.0f32,0.5f32),(2,0,12u32,0.002f32,0.001f32),(3,0,10u32,0.002f32,0.002f32),(2,1,13u32,1.0f32,0.0f32),(3,1,10u32,0.002f32,0.001f32)]{
        let state=u32.wrap((eggs-1)*3+hatch);var l=Level{support:support,chance:chance,draw:draw,current:state}
        try egg_tick(Config{},Facts{},mut l,state,4,6,4)
        let support_name=["sand","red_sand","suspicious_sand","dirt"][usize(support-10u32)]
        let trace=l.trace.join(",");println("{eggs}|{hatch}|{support_name}|{chance.to_bits()}|{draw.to_bits()}|{l.draws}|{trace}")
    }
}
CALX
} > "$work/src/turtle_prehatch_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/turtle_prehatch_fixture.calx -o fixture >&2
./fixture
