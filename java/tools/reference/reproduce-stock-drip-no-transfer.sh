#!/usr/bin/env bash
# usage: bash reproduce-stock-drip-no-transfer.sh <native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
extract(){ git -C "$repo" show "$revision:$1" | sed -n "$2"; }
{
echo 'module drip_no_transfer_fixture'
cat <<'CALX'
const WATER_FLUID:u32=1u32
const LAVA_FLUID:u32=2u32
const EMPTY_FLUID:u32=0u32
const UPDATE_LIMIT:i32=512
pub struct Facts{tip:u32=7u32}
impl Facts{
    pub fn block(self,s:u32)->u32{return if s>=1u32 and s<=3u32 and self.tip==7u32{1u32}else if s==14u32{self.tip}else{s}}
    pub fn in_tag(self,s:u32,key:String)->bool{return self.block(s)==self.tip and key=="minecraft:speleothems"}
    pub fn get_name(self,s:u32,key:String)->String?{
        return if self.block(s)!=self.tip{none}else if key=="vertical_direction"{some(String("down"))}else if key=="thickness"{some(if s==self.tip{String("tip")}else{String("middle")})}else{none}
    }
    pub fn block_named(self,key:String)->u32?{
        if self.tip!=7u32{panic("fixture")}
        return if key=="minecraft:cauldron"{some(0u32)}else if key=="minecraft:water_cauldron"{some(1u32)}else if key=="minecraft:mud"{some(11u32)}else if key=="minecraft:clay"{some(12u32)}else if key=="minecraft:dripstone_block"{some(13u32)}else{none}
    }
    pub fn default_state(self,s:u32)->u32{if self.tip!=7u32{panic("fixture")}
        return s
    }
    pub fn fluid(self,s:u32)->u32{return if s==self.tip+2u32 or s==15u32{WATER_FLUID}else if s==self.tip+3u32 or s==16u32{LAVA_FLUID}else{0u32}}
    pub fn is_source(self,s:u32)->bool{return s==self.tip+2u32 or s==self.tip+3u32}
    pub fn is_air(self,s:u32)->bool{return s==self.tip-1u32}
    pub fn solid_render(self,s:u32)->bool{return s==self.tip+1u32}
    pub fn is_a(self,s:u32,key:String)->bool{return self.block(s)==0u32 and key=="AbstractCauldronBlock"}
}
pub struct Env{facts:Facts}
pub struct Aabb{min_x:f64,min_y:f64,min_z:f64,max_x:f64,max_y:f64,max_z:f64}
pub struct Level{length:i32,source:i32,stone:i32,value:f32,second:f32,draws:i32=0,timer:i32=0,trace:List<String>=List<String>()}
impl Level{
    pub fn state(self,_f:Facts,_x:i32,y:i32,_z:i32)->u32 ! String{
        return if y==1-self.length{7u32}else if y<=0 and y>1-self.length{14u32}else if y==1{8u32}else if y==2{[6u32,15u32,16u32,9u32,10u32][usize.wrap(self.source)]}else if self.stone>0 and y==1-self.length-self.stone{8u32}else if self.stone>0 and y==-self.length-self.stone{0u32}else{6u32}
    }
    pub fn water_evaporates(self,_x:i32,_y:i32,_z:i32)->bool{return self.length<0}
    pub fn next_float(mut self)->f32{
        self.draws+=1
        if self.draws==1{return self.value}
        if self.draws!=2{panic("extra draw with stone root")}
        self.trace.push(String("growth_draw"));return self.second
    }
    pub fn level_event(mut self,_id:i32,_x:i32,_y:i32,_z:i32,_data:i32){self.trace.push(String("unexpected"));panic("no transfer event")}
    pub fn schedule_block(mut self,_block:u32,_x:i32,_y:i32,_z:i32,_delay:i32,_priority:i32){self.trace.push(String("unexpected"));panic("no transfer timer")}
    pub fn set_block_limited(mut self,_x:i32,_y:i32,_z:i32,_s:u32,_flags:i32,_limit:i32)->bool{self.trace.push(String("unsupported"));panic("mud outside fixture")}
    pub fn add_push_up(mut self,_a:Aabb){self.trace.push(String("unsupported"));panic("mud outside fixture")}
}
fn post_at_block(_f:Facts,l:mut Level,_event:String,_x:i32,_y:i32,_z:i32,_state:u32?) ! String{l.trace.push(String("unsupported"));panic("mud outside fixture")}
CALX
# Actual native air and solid-render/fluid early decisions; no shape path is admitted.
extract src/world/speleothem.calx '/^fn drip_through</,/^    if f.block(state) == f.ids.moving_piston/p' | sed '1s/^fn drip_through.*{/fn drip_through(f:Facts,_level:Level,state:u32,_x:i32,_y:i32,_z:i32)->bool{/;$d'
echo '    panic("unknown shaped drip path")'
echo '}'
# The exact stone-root guard in native grow (before any growth-direction draw).
# No growth implementation on the far side of that guard.
extract src/world/speleothem.calx '/^fn grow</,/^    if dripstone and not f.is_source_of/p' | sed '1s/^fn grow.*{/fn grow(e:Env,level:Level,state:u32,x:i32,y:i32,z:i32,dripstone:bool) ! String{/;$d'
echo '    if state==7u32 or state==14u32{panic("actual growth outside stone-root fixture")}'
echo '}'
extract src/world/speleothem.calx '/^pub fn tip_toward(/,/^}$/p; /^fn is_tip(/,/^}$/p; /^fn is_block(/,/^}$/p; /^fn receives(/,/^}$/p'
extract src/world/speleothem.calx '/^fn start_of_stalactite</,/^}$/p' | sed '1s/^fn start_of_stalactite.*{/fn start_of_stalactite(f:Facts,level:Level,state:u32,x:i32,y:i32,z:i32)->bool ! String{/'
extract src/world/speleothem.calx '/^fn find_tip</,/^}$/p' | sed '1s/^fn find_tip.*{/fn find_tip(f:Facts,level:Level,state:u32,x:i32,y:i32,z:i32,most:i32,merged:bool)->i32? ! String{/'
extract src/world/speleothem.calx '/^fn fluid_above</,/^}$/p' | sed '1s/^fn fluid_above.*{/fn fluid_above(f:Facts,level:Level,state:u32,x:i32,y:i32,z:i32)->(u32,bool,i32,u32)? ! String{/'
extract src/world/speleothem.calx '/^fn transfer_fluid</,/^}$/p' | sed '1s/^fn transfer_fluid.*{/fn transfer_fluid(f:Facts,level:mut Level,state:u32,x:i32,y:i32,z:i32,value:f32) ! String{/;s/drip_through(f, mut level,/drip_through(f, level,/'
extract src/world/speleothem.calx '/^pub fn speleothem_random</,/^}$/p' | sed '1s/^pub fn speleothem_random.*{/pub fn speleothem_random(e:Env,level:mut Level,state:u32,x:i32,y:i32,z:i32,dripstone:bool) ! String{/;s/grow(e, mut level,/grow(e, level,/'
cat <<'CALX'
pub fn main() ! String{
    for (length,source,stone,value,second) in [(1,0,0,0.0f32,0.0f32),(5,1,0,0.0f32,0.0f32),(2,2,0,0.0f32,0.5f32),(5,3,0,0.0f32,0.0f32),(1,4,0,0.5f32,0.0f32),(2,3,1,0.0f32,0.0f32),(5,4,10,0.0f32,0.0f32),(5,3,10,0.5f32,0.5f32)]{
        var l=Level{length:length,source:source,stone:stone,value:value,second:second}
        try speleothem_random(Env{facts:Facts{}},mut l,if length==1{7u32}else{14u32},0,0,0,true)
        if l.draws!=2 or l.timer!=0 or l.trace.join(",")!="growth_draw"{panic("native exact negative transfer")}
        println("{length}|{source}|{stone}|{value.to_bits()}|{second.to_bits()}|{l.draws}")
    }
}
CALX
} > "$work/src/drip_no_transfer_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/drip_no_transfer_fixture.calx -o fixture
./fixture
