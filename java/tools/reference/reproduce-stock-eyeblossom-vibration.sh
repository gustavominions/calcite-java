#!/usr/bin/env bash
# usage: bash reproduce-stock-eyeblossom-vibration.sh <native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
extract(){ git -C "$repo" show "$revision:$1" | sed -n "$2"; }
{
echo 'module eyeblossom_fixture'
cat <<'CALX'
const UPDATE_LIMIT:i32=512
const UPDATE_ALL:i32=3
pub struct Blocks{zero:u32=0u32}
impl Blocks{
    pub fn name(self,state:u32)->String{
        return if state==1u32+self.zero{String("minecraft:open_eyeblossom")}else if state==2u32{String("minecraft:closed_eyeblossom")}else if state==3u32{String("minecraft:potted_open_eyeblossom")}else if state==4u32{String("minecraft:potted_closed_eyeblossom")}else{String("minecraft:air")}
    }
}
pub struct Codec{blocks:Blocks=Blocks{}}
pub struct Facts{codec:Codec=Codec{}}
impl Facts{
    pub fn block(self,state:u32)->u32{return state+self.codec.blocks.zero}
    pub fn block_named(self,name:String)->u32?{
        for n in 1u32..5u32{if self.codec.blocks.name(n)==name{return some(n)}};return none
    }
    pub fn default_state(self,state:u32)->u32{return state+self.codec.blocks.zero}
}
pub struct Level{initial:u32,should:i32,current:u32,neighbor:u32,long:bool,draws:i32=0,delay_draws:i32=0,bottom:i32=0,trace:List<String>=List<String>()}
impl Level{
    pub fn eyeblossom_open(self,_x:i32,_y:i32,_z:i32)->i32{return self.should}
    pub fn set_block_limited(mut self,x:i32,y:i32,z:i32,state:u32,flags:i32,limit:i32)->bool{
        if x!=4 or y!=6 or z!=4 or flags!=3 or limit!=512{panic("native source set")}
        self.current=state;self.trace.push("set:{state}:3");return true
    }
    pub fn set_block(mut self,x:i32,y:i32,z:i32,state:u32,flags:i32)->bool{return self.set_block_limited(x,y,z,state,flags,512)}
    pub fn min_y(self)->i32{return self.bottom}
    pub fn in_height(self,y:i32)->bool{return y>=self.bottom and y<self.bottom+32}
    pub fn state(self,_f:Facts,x:i32,y:i32,z:i32)->u32 ! String{
        if x==4 and y==6 and z==4{return self.current}
        if x==5 and y==6 and z==4{return self.neighbor};return 0u32
    }
    pub fn next_double(mut self)->f64{
        let v=[0.25,0.75,0.0,0.25 ][usize.wrap(self.draws)];self.draws+=1;return v
    }
    pub fn next_int_below(mut self,bound:i32)->i32{if bound!=6 or self.draws!=4 or self.delay_draws!=0{panic("native delay draw")};self.delay_draws+=1;return 5}
    pub fn send_trail(mut self,x:f64,y:f64,z:f64,tx:f64,ty:f64,tz:f64,color:i32,duration:i32){
        if x!=4.5 or y!=6.5 or z!=4.5 or tx!=4.6875 or ty!=7.25 or tz!=4.3125 or duration!=15 or self.draws!=4{panic("native trail")}
        self.trace.push("trail:{color}:{duration}")
    }
    pub fn schedule_block(mut self,block:u32,x:i32,y:i32,z:i32,delay:i32,priority:i32){
        if block!=self.initial or x!=5 or y!=6 or z!=4 or delay!=10 or priority!=0 or self.delay_draws!=1{panic("native queue")}
        self.trace.push("schedule:{block}:10:0")
    }
    pub fn play_sound(mut self,x:i32,y:i32,z:i32,id:String,volume:f32,pitch:f32){
        if x!=4 or y!=6 or z!=4 or volume!=1.0f32 or pitch!=1.0f32 or self.draws!=4{panic("native sound")};self.trace.push("sound:{id}")
    }
}
fn post_at_block(_f:Facts,l:mut Level,event:String,x:i32,y:i32,z:i32,state:u32?) ! String{
    if event!="block_change" or x!=4 or y!=6 or z!=4 or (state??0u32)!=l.initial or l.current==l.initial or l.draws!=0{panic("native old-state post")}
    l.trace.push("post:{state??0u32}")
}
CALX
extract src/world/block_updates.calx '/^pub fn eyeblossom_trail</,/^}$/p' | sed '1s/^pub fn eyeblossom_trail.*{/pub fn eyeblossom_trail(level:mut Level,x:i32,y:i32,z:i32,open:bool){/'
extract src/world/block_updates.calx '/^pub fn eyeblossom_turn</,/^}$/p' | sed '1s/^pub fn eyeblossom_turn.*{/pub fn eyeblossom_turn(f:Facts,level:mut Level,state:u32,x:i32,y:i32,z:i32,long:bool)->bool ! String{/'
extract src/world/random_ticks.calx '/^fn turn_potted</,/^}$/p' | sed '1s/^fn turn_potted.*{/fn turn_potted(f:Facts,level:mut Level,state:u32,x:i32,y:i32,z:i32) ! String{/'
cat <<'CALX'
pub fn main() ! String{
    let f=Facts{}
    for initial in 1u32..5u32{for should in -1..2{for long in [false,true]{
        if initial>=3u32 and not long{continue}
        var l=Level{initial:initial,current:initial,neighbor:initial,should:should,long:long}
        if initial<=2u32{_=try eyeblossom_turn(f,mut l,initial,4,6,4,long)}else{try turn_potted(f,mut l,initial,4,6,4)}
        let native_trace=l.trace.join(",");let lng=if long{1}else{0}
        println("{initial}|{should}|{lng}|{native_trace}")
    }}}
}
CALX
} > "$work/src/eyeblossom_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/eyeblossom_fixture.calx -o fixture >&2
./fixture
