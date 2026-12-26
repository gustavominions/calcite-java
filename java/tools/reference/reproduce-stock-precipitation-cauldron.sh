#!/usr/bin/env bash
# usage: bash reproduce-stock-precipitation-cauldron.sh <native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
extract(){ git -C "$repo" show "$revision:$1" | sed -n "$2"; }
{
echo 'module precipitation_fixture'
extract src/world/vibrations.calx '/^pub const LISTENER_SENSOR:/p; /^pub const LISTENER_CALIBRATED:/p; /^pub fn listener_radius_of(/,/^}$/p; /^pub fn builtin_game_event_path_index(/,/^}$/p; /^pub fn builtin_game_event_index(/,/^}$/p; /^pub const EVENT_FREQ_BY_IDX:/,/^]/p; /^pub const EVENT_RADIUS_BY_IDX:/,/^]/p; /^pub fn frequency(/,/^}$/p; /^pub fn notification_radius(/,/^}$/p'
cat <<'CALX'
const CAULDRON:i32=0
const LAYERED_CAULDRON:i32=1
const UPDATE_ALL:i32=3
pub struct Facts{one:u32=1u32}
impl Facts{
    pub fn block(self,state:u32)->u32{return if state==0u32{0u32}else if state<=3u32{self.one}else{2u32}}
    pub fn default_state(self,block:u32)->u32{return if block==self.one{1u32}else{4u32}}
    pub fn get_int(self,state:u32,key:String)->i32?{
        if key!="level" or state==0u32{return none}
        return some(i32.wrap(if self.block(state)==self.one{state}else{state-3u32}))
    }
    pub fn with_int(self,state:u32,key:String,value:i32)->u32 ! String{
        if key!="level" or value<1 or value>3{panic("unexpected layer")}
        return if self.block(state)==self.one{u32.wrap(value)}else{u32.wrap(value)+3u32}
    }
}
pub struct Level{draw:f32,now:u32,draws:i32=0,posted:bool=false,context:u32?=none}
impl Level{
    pub fn next_float(mut self)->f32{self.draws+=1;return self.draw}
    pub fn set_block(mut self,_x:i32,_y:i32,_z:i32,state:u32,flags:i32)->bool{
        if flags!=UPDATE_ALL{panic("unexpected update flags")}
        self.now=state
        return true
    }
}
fn post_at_block(_f:Facts,level:mut Level,event:str,_x:i32,_y:i32,_z:i32,state:u32?) ! String{
    if event!="block_change" or level.posted{panic("unexpected post")}
    level.posted=true
    level.context=state
}
CALX
# Leave the source threshold body unchanged, using a trace-only draw owner.
extract src/world/precipitation.calx '/^fn handles</,/^}$/p' | sed '1s/^fn handles.*{/fn handles(level:mut Level,snow:bool)->bool{/'
cat <<'CALX'
pub struct Weather{kinds:[i32;3]=[0,1,1],powder_snow_cauldron:u32=2u32,water_cauldron:u32=1u32}
impl Weather{
    pub fn handle(self,f:Facts,level:mut Level,state:u32,x:i32,y:i32,z:i32,snow:bool) ! String{
        let block=f.block(state)
        let kind=self.kinds[usize(block)]
CALX
# Exact native empty and layered cauldron branches, with the pinned
# seven-state mapping and a trace-only world. No native world execution claim.
extract src/world/precipitation.calx '/^        if kind == CAULDRON {/,/^        }$/p; /^        if kind == LAYERED_CAULDRON {/,/^        }$/p'
cat <<'CALX'
    }
}
pub fn main() ! String{
    let facts=Facts{}
    let weather=Weather{}
    for a in 0u32..7u32{
        var rain=Level{draw:0.0f32,now:a}
        var snow=Level{draw:0.0f32,now:a}
        try weather.handle(facts,mut rain,a,0,0,0,false)
        try weather.handle(facts,mut snow,a,0,0,0,true)
        let absent:u32?=none
        for l in [rain,snow]{
            if l.draws!=1 or l.posted!=(l.now!=a){panic("wrong trace")}
            if l.posted{
                if a==0u32 and l.context!=absent{panic("empty fill state")}
                if a!=0u32 and l.context!=some(l.now){panic("layer fill state")}
            }
        }
        for b in 0u32..7u32{
            println("T|{a}|{b}|{if (rain.posted and rain.now==b) or (snow.posted and snow.now==b){1}else{0}}")
        }
    }
    let key=String("minecraft:block_change")
    println("R|{frequency(key.copy())}|{notification_radius(key)}|{listener_radius_of(LISTENER_SENSOR)}")
    for snow in [false,true]{
        let values=if snow{[0.0f32,0.09999999403953552f32,0.1f32,0.10000000894069672f32]}else{[0.0f32,0.04999999701976776f32,0.05f32,0.05000000447034836f32]}
        for i in 0usize..values.len(){
            var l=Level{draw:values[i],now:0u32}
            let accepted=handles(mut l,snow)
            if l.draws!=1{panic("one draw")}
            println("H|{if snow{1}else{0}}|{i}|{if accepted{1}else{0}}")
        }
    }
}
CALX
} > "$work/src/precipitation_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/precipitation_fixture.calx -o fixture
./fixture
