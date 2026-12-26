#!/usr/bin/env bash
# usage: bash reproduce-stock-powered-door-order.sh <native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
{
cat <<'CALX'
module door_order_fixture
const UPDATE_LIMIT:i32=512
pub struct Facts{bit:u32=1u32}
impl Facts{
    pub fn get_bool(self,state:u32,key:str)->bool{
        return match key {"open" => (state&self.bit)!=0u32,"powered" => (state&2u32)!=0u32,_ => (state&4u32)!=0u32}
    }
    pub fn with_bool(self,state:u32,key:str,value:bool)->u32 ! String{
        let bit=if key=="open"{self.bit}else{2u32}
        return if value{state|bit}else{state&~bit}
    }
    pub fn block(self,_state:u32)->u32{return self.bit}
    pub fn get_name(self,state:u32,key:str)->String?{
        if key!="half"{return none}
        return some(if (state&(self.bit<<2u32))!=0u32{String("upper")}else{String("lower")})
    }
}
pub struct Level{here:bool,other:bool,trace:List<String>=List<String>()}
impl Level{
    pub fn set_block_with_notice(mut self,_x:i32,_y:i32,_z:i32,state:u32,flags:i32,_limit:i32,_notify:i32)->bool{
        self.trace.push("set:{state}:{flags}");return true
    }
    pub fn schedule_fluid(mut self,fluid:i32,_x:i32,_y:i32,_z:i32){
        self.trace.push("water:{fluid}")
    }
}
fn has_neighbour_signal(_f:Facts,l:Level,_x:i32,y:i32,_z:i32,_strong:bool)->bool ! String{return if y==0{l.here}else{l.other}}
fn toggle_sound(_f:Facts,l:mut Level,_block:u32,_x:i32,_y:i32,_z:i32,open:bool){
    l.trace.push(if open{String("sound:open")}else{String("sound:close")})
}
fn post_at_block(_f:Facts,l:mut Level,event:str,_x:i32,_y:i32,_z:i32,state:u32?) ! String{
    if state!=none{panic("unexpected event state")}
    l.trace.push("post:{event}")
}
fn edge(f:Facts,level:mut Level,state:u32,x:i32,y:i32,z:i32,source:u32,notify:i32) ! String{
    let kind=String("DoorBlock")
CALX
git -C "$repo" show "$revision:src/world/block_updates.calx" | sed -n '/^    if kind == "DoorBlock" {/,/^    }$/p'
cat <<'CALX'
}
pub fn main() ! String{
    let f=Facts{}
    for state in 0u32..8u32{
        for here in [false,true]{
            for other in [false,true]{
                for source in [1u32,2u32]{
                    var level=Level{here:here,other:other}
                    try edge(f,mut level,state,0,0,0,source,0)
                    println("{state}|{if here{1}else{0}}|{if other{1}else{0}}|{source}|{level.trace.join(",")}")
                }
            }
        }
    }
}
CALX
} > "$work/src/door_order_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/door_order_fixture.calx -o fixture
./fixture
