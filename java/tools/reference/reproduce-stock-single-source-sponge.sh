#!/usr/bin/env bash
# usage: bash reproduce-stock-single-source-sponge.sh <native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
extract(){ git -C "$repo" show "$revision:$1" | sed -n "$2"; }
{
echo 'module single_source_sponge_fixture'
extract src/world/water_blocks.calx '/^.*const SPONGE_MOST:/p; /^.*const SPONGE_DEPTH:/p'
cat <<'CALX'
const UPDATE_LIMIT:i32=512
pub struct Pos{ x:i32,y:i32,z:i32 }
impl Pos{pub fn pack(self)->i64{return i64(self.x)*1000000+i64(self.y)*1000+i64(self.z)}}
pub struct Ids{air_state:u32=0u32,wet_sponge:u32=2u32}
pub struct Facts{ids:Ids=Ids{}}
impl Facts{
    pub fn default_state(self,id:u32)->u32{if id!=self.ids.wet_sponge{panic("native wet state")};return id}
    pub fn fluid_in(self,state:u32,name:str)->bool{return state==self.ids.wet_sponge+1u32 and name=="minecraft:water"}
    pub fn block(self,state:u32)->u32{return state+self.ids.air_state}
    pub fn class_name(self,state:u32)->String{if state!=self.ids.wet_sponge+1u32{panic("not source water")};return String("LiquidBlock")}
    pub fn get_int(self,state:u32,key:str)->i32?{if state!=self.ids.wet_sponge+1u32 or key!="level"{panic("native source water")};return some(0)}
}
pub struct Env{facts:Facts}
fn step_x(d:i32)->i32{return if d==4{-1}else if d==5{1}else{0}}
fn step_y(d:i32)->i32{return if d==0{-1}else if d==1{1}else{0}}
fn step_z(d:i32)->i32{return if d==2{-1}else if d==3{1}else{0}}
pub struct Level{wx:i32,wy:i32,wz:i32,wet:bool=false,water:bool=true,asking:bool=false,trace:List<String>=List<String>()}
impl Level{
    pub fn ask_writes(mut self,value:bool)->bool{let previous=self.asking;self.asking=value;return previous}
    pub fn state(self,_f:Facts,x:i32,y:i32,z:i32)->u32 ! String{
        if x==4 and y==6 and z==4{return if self.wet{2u32}else{1u32}}
        return if x==self.wx and y==self.wy and z==self.wz and self.water{3u32}else{0u32}
    }
    pub fn change_refused(self,x:i32,y:i32,z:i32)->bool{if x!=self.wx or y!=self.wy or z!=self.wz or not self.asking{panic("native held water notice")};return false}
    pub fn set_block_with_notice(mut self,x:i32,y:i32,z:i32,state:u32,flags:i32,limit:i32)->bool{
        if limit!=512{panic("native update limit")}
        if x==self.wx and y==self.wy and z==self.wz and state==0u32 and flags==11 and self.water and self.asking{
            self.water=false;self.trace.push(String("water:air:11"));return true
        }
        if x==4 and y==6 and z==4 and state==2u32 and flags==2 and not self.water and not self.asking{
            self.wet=true;self.trace.push(String("sponge:wet:2"));return true
        }
        panic("unexpected native set")
    }
    pub fn play_sound(mut self,x:i32,y:i32,z:i32,id:str,volume:f32,pitch:f32){
        if x!=4 or y!=6 or z!=4 or id!="block.sponge.absorb" or volume!=1.0f32 or pitch!=1.0f32 or not self.wet or self.asking or self.water{panic("native sound")}
        self.trace.push("sound:{id}")
    }
}
CALX
extract src/world/water_blocks.calx '/^pub fn sponge_absorb_with_notice</,/^}$/p' | sed '1s/^pub fn sponge_absorb_with_notice.*{/pub fn sponge_absorb_with_notice(e:Env,level:mut Level,x:i32,y:i32,z:i32) ! String{/;s/, notify)/)/g'
extract src/world/water_blocks.calx '/^fn remove_water_with_notice</,/^}$/p' | sed '1s/^fn remove_water_with_notice.*{/fn remove_water_with_notice(e:Env,level:mut Level,sx:i32,sy:i32,sz:i32)->bool ! String{/;s/, notify)/)/g;s/BlockPos {/Pos {/'
# Exact visitor through the admitted plain source-water branch. No aquatic/waterlogged/custom block path.
extract src/world/water_blocks.calx '/^fn take_water_with_notice</,/^    if kind == "BubbleColumnBlock" {$/p' | sed '1s/^fn take_water_with_notice.*{/fn take_water_with_notice(e:Env,level:mut Level,sx:i32,sy:i32,sz:i32,x:i32,y:i32,z:i32)->bool ! String{/;s/, notify)/)/g;$d'
echo '    panic("unsupported visitor kind")'
echo '}'
cat <<'CALX'
pub fn main() ! String{
    for (name,d) in [("east",5),("down",0),("north",2)]{
        var l=Level{wx:4+step_x(d),wy:6+step_y(d),wz:4+step_z(d)}
        try sponge_absorb_with_notice(Env{facts:Facts{}},mut l,4,6,4)
        if not l.wet or l.water or l.asking{panic("native final pair")}
        // Outer dry publication is superseded by nested wet result in the native setter.
        let ordered=l.trace.join(",");println("{name}|{ordered}")
    }
}
CALX
} > "$work/src/single_source_sponge_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/single_source_sponge_fixture.calx -o fixture >&2
./fixture
