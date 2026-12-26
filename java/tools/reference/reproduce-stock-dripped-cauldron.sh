#!/usr/bin/env bash
# usage: bash reproduce-stock-dripped-cauldron.sh <native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
extract(){ git -C "$repo" show "$revision:$1" | sed -n "$2"; }
{
echo 'module drip_cauldron_fixture'
extract src/world/vibrations.calx '/^pub const LISTENER_SENSOR:/p; /^pub const LISTENER_CALIBRATED:/p; /^pub fn listener_radius_of(/,/^}$/p; /^pub fn builtin_game_event_path_index(/,/^}$/p; /^pub fn builtin_game_event_index(/,/^}$/p; /^pub const EVENT_FREQ_BY_IDX:/,/^]/p; /^pub const EVENT_RADIUS_BY_IDX:/,/^]/p; /^pub fn frequency(/,/^}$/p; /^pub fn notification_radius(/,/^}$/p'
cat <<'CALX'
const WATER_FLUID:u32=1u32
const LAVA_FLUID:u32=2u32
const UPDATE_LIMIT:i32=512
pub struct Facts{tip:u32=7u32}
impl Facts{
    pub fn block(self,s:u32)->u32{return if s>=1u32 and s<=3u32 and self.tip==7u32{1u32}else{s}}
    pub fn in_tag(self,s:u32,key:String)->bool{return s==self.tip and key=="minecraft:speleothems"}
    pub fn get_name(self,s:u32,key:String)->String?{
        return if s!=self.tip{none}else if key=="vertical_direction"{some(String("down"))}else if key=="thickness"{some(String("tip"))}else{none}
    }
    pub fn get_bool(self,s:u32,_key:String)->bool{return s!=self.tip}
    pub fn block_named(self,key:String)->u32?{
        if self.tip!=7u32{panic("invalid fixture")}
        return if key=="minecraft:cauldron"{some(0u32)}else if key=="minecraft:water_cauldron"{some(1u32)}else if key=="minecraft:lava_cauldron"{some(4u32)}else if key=="minecraft:mud"{some(11u32)}else{none}
    }
    pub fn default_state(self,s:u32)->u32{if self.tip!=7u32{panic("fixture")}
        return s
    }
    pub fn fluid(self,s:u32)->u32{return if s==self.tip+2u32{WATER_FLUID}else if s==self.tip+3u32{LAVA_FLUID}else{0u32}}
    pub fn is_source(self,s:u32)->bool{return self.fluid(s)!=0u32}
    pub fn get_int(self,s:u32,key:String)->i32?{return if self.block(s)==1u32 and key=="level"{some(i32.wrap(s))}else{none}}
    pub fn with_int(self,s:u32,key:String,level:i32)->u32 ! String{if self.block(s)!=1u32 or key!="level"{panic("fixture")}
        return u32.wrap(level)
    }
}
pub struct Level{water:bool,now:u32,trace:List<String>=List<String>(),event:i32=0}
impl Level{
    pub fn state(self,_f:Facts,_x:i32,y:i32,_z:i32)->u32 ! String{
        return if y==3{7u32}else if y==4{8u32}else if y==5{if self.water{9u32}else{10u32}}else{6u32}
    }
    pub fn water_evaporates(self,_x:i32,_y:i32,_z:i32)->bool{return self.now>11u32}
    pub fn set_block_limited(mut self,_x:i32,_y:i32,_z:i32,s:u32,flags:i32,limit:i32)->bool{
        if flags!=3 or limit!=512{panic("native fill flags")}
        self.now=s;self.trace.push(String("set"));return true
    }
    pub fn level_event(mut self,id:i32,_x:i32,_y:i32,_z:i32,data:i32){if data!=0{panic("wrong drip event data")}
        self.event=id;self.trace.push(String("level"))
    }
}
fn drip_through(_f:Facts,_level:Level,s:u32,_x:i32,_y:i32,_z:i32)->bool{return s==6u32}
fn post_at_block(_f:Facts,l:mut Level,event:String,_x:i32,_y:i32,_z:i32,state:u32?) ! String{
    if event!="block_change" or state!=some(l.now){panic("native new-state event")}
    l.trace.push(String("post"))
}
CALX
# Exact native stock tag/direction, fluid-above, receiver and cauldron branch.
# The fixture's drip path contains only clear air (native drip_through's first branch).
extract src/world/speleothem.calx '/^pub fn tip_toward(/,/^}$/p; /^fn free_hanging(/,/^}$/p; /^fn is_block(/,/^}$/p; /^fn receives(/,/^}$/p'
extract src/world/speleothem.calx '/^fn fluid_above</,/^}$/p' | sed '1s/^fn fluid_above.*{/fn fluid_above(f:Facts,level:Level,state:u32,x:i32,y:i32,z:i32)->(u32,bool,i32,u32)? ! String{/'
extract src/world/speleothem.calx '/^pub fn cauldron_drip</,/^}$/p' | sed '1s/^pub fn cauldron_drip.*{/pub fn cauldron_drip(f:Facts,level:mut Level,state:u32,x:i32,y:i32,z:i32) ! String{/;s/drip_through(f, mut level,/drip_through(f, level,/'
cat <<'CALX'
pub fn main() ! String{
    for before in 0..6u32{for water in [false,true]{
        var l=Level{water:water,now:before};try cauldron_drip(Facts{},mut l,before,0,0,0)
        let trace=l.trace.join(",")
        let after=if l.now==before{-1}else{i32.wrap(l.now)}
        if after<0 and (l.event!=0 or trace!=""){panic("unexpected no-fill event")}
        if after>=0 and (trace!="set,post,level" or l.event!=if water{1047}else{1046}){panic("wrong native drip publication order")}
        println("{before}|{if water{1}else{0}}|{after}|{l.event}")
    }}
    let key=String("minecraft:block_change");println("R|{frequency(key.copy())}|{notification_radius(key)}|{listener_radius_of(LISTENER_SENSOR)}")
}
CALX
} > "$work/src/drip_cauldron_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/drip_cauldron_fixture.calx -o fixture
./fixture
