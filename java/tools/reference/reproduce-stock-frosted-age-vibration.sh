#!/usr/bin/env bash
# usage: bash reproduce-stock-frosted-age-vibration.sh <native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
extract(){ git -C "$repo" show "$revision:$1" | sed -n "$2"; }
{
echo 'module frosted_age_fixture'
extract src/world/vibrations.calx '/^pub const LISTENER_SENSOR:/p; /^pub const LISTENER_CALIBRATED:/p; /^pub fn listener_radius_of(/,/^}$/p; /^pub fn builtin_game_event_path_index(/,/^}$/p; /^pub fn builtin_game_event_index(/,/^}$/p; /^pub const EVENT_FREQ_BY_IDX:/,/^]/p; /^pub const EVENT_RADIUS_BY_IDX:/,/^]/p; /^pub fn frequency(/,/^}$/p; /^pub fn notification_radius(/,/^}$/p'
cat <<'CALX'
const UPDATE_LIMIT:i32=512
pub struct Facts{dampening:i32}
impl Facts{
    pub fn block(self,state:u32)->u32{return if state==0u32 or self.dampening<0{0u32}else{1u32}}
    pub fn get_int(self,state:u32,key:String)->i32?{if key!="age" or self.dampening<0{panic("unexpected property")}
        return some(i32.wrap(state)-1)}
    pub fn with_int(self,_state:u32,key:String,value:i32)->u32 ! String{if key!="age" or self.dampening<0{panic("unexpected property")}
        return u32.wrap(value+1)}
    pub fn light_dampening(self,_state:u32)->i32{return self.dampening}
}
fn step_x(d:i32)->i32{return if d==4{-1}else if d==5{1}else{0}}
fn step_y(d:i32)->i32{return if d==0{-1}else if d==1{1}else{0}}
fn step_z(d:i32)->i32{return if d==2{-1}else if d==3{1}else{0}}
pub struct Level{count:i32,block:i32,sky:i32,end:bool,chance:i32,delay:i32,checks:i32=0,draws:i32=0,trace:List<String>=List<String>()}
impl Level{
    pub fn state(self,_f:Facts,x:i32,y:i32,z:i32)->u32 ! String{
        for d in 0..6{if x==step_x(d) and y==step_y(d) and z==step_z(d){return if d<self.count{1u32}else{0u32}}}
        return 0u32
    }
    pub fn set_block_limited(mut self,_x:i32,_y:i32,_z:i32,state:u32,flags:i32,limit:i32)->bool{
        if flags!=2 or limit!=512{panic("native age flags")}
        self.trace.push("set:{state-1u32}");return true
    }
    pub fn next_int_below(mut self,n:i32)->i32{if n!=3 or self.checks!=0{panic("native chance")}
        self.checks+=1;return self.chance}
    pub fn next_int_between(mut self,a:i32,b:i32)->i32{if a!=20 or b!=40 or self.checks!=1 or self.draws!=0{panic("native delay")}
        self.draws+=1;return self.delay}
    pub fn is_end(self)->bool{return self.end}
    pub fn block_light(self,_x:i32,_y:i32,_z:i32)->i32{return self.block}
    pub fn local_brightness(self,_x:i32,_y:i32,_z:i32)->i32{return if self.block>self.sky{self.block}else{self.sky}}
    pub fn schedule_block(mut self,_kind:u32,_x:i32,_y:i32,_z:i32,delay:i32,priority:i32){if priority!=0{panic("unexpected priority")}
        self.trace.push("schedule:{delay}")}
}
fn post_at_block(_f:Facts,l:mut Level,event:String,_x:i32,_y:i32,_z:i32,state:u32?) ! String{
    if event!="block_change"{panic("unexpected event")}
    let old=(state??0u32)-1u32
    l.trace.push("post:{old}")
}
fn melt(_f:Facts,_l:mut Level,_state:u32,_x:i32,_y:i32,_z:i32) ! String{_l.trace.push(String("unsupported"));panic("age 3 melt outside primary age witness")}
CALX
# Exact native branch bodies with only the generic signatures concrete.
extract src/world/water_blocks.calx '/^pub fn frosted_tick</,/^}$/p' | sed '1s/^pub fn frosted_tick.*{/pub fn frosted_tick(f:Facts,level:mut Level,state:u32,x:i32,y:i32,z:i32) ! String{/'
extract src/world/water_blocks.calx '/^fn slightly_melt</,/^}$/p' | sed '1s/^fn slightly_melt.*{/fn slightly_melt(f:Facts,level:mut Level,state:u32,x:i32,y:i32,z:i32)->bool ! String{/'
extract src/world/water_blocks.calx '/^fn fewer_neighbours</,/^}$/p' | sed '1s/^fn fewer_neighbours.*{/fn fewer_neighbours(f:Facts,level:Level,block:u32,x:i32,y:i32,z:i32,most:i32)->bool ! String{/'
cat <<'CALX'
pub fn main() ! String{
    for age in 0..3{for end in [false,true]{for chance in 0..3{for count in [0,3,4,6]{for block in 0..16{for sky in [0,15]{for dampening in [0,1,3]{
        let f=Facts{dampening:dampening};var l=Level{count:count,block:block,sky:sky,end:end,chance:chance,delay:20+age*10}
        try frosted_tick(f,mut l,u32.wrap(age+1),0,0,0)
        if l.checks!=1 or l.draws!=1{panic("native primary draws")}
        let e=if end{1}else{0}
        let trace=l.trace.join(",")
        println("{age}|{e}|{chance}|{count}|{block}|{sky}|{dampening}|{trace}")
    }}}}}}}
    let key=String("minecraft:block_change");println("R|{frequency(key.copy())}|{notification_radius(key)}|{listener_radius_of(LISTENER_SENSOR)}")
}
CALX
} > "$work/src/frosted_age_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/frosted_age_fixture.calx -o fixture
./fixture
