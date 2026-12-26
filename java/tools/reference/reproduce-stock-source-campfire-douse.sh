#!/usr/bin/env bash
# usage: bash reproduce-stock-source-campfire-douse.sh <native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
extract(){ git -C "$repo" show "$revision:$1" | sed -n "$2"; }
{
echo 'module source_campfire_fixture'
extract src/world/vibrations.calx '/^pub const LISTENER_SENSOR:/p; /^pub const LISTENER_CALIBRATED:/p; /^pub fn listener_radius_of(/,/^}$/p; /^pub fn builtin_game_event_path_index(/,/^}$/p; /^pub fn builtin_game_event_index(/,/^}$/p; /^pub const EVENT_FREQ_BY_IDX:/,/^]/p; /^pub const EVENT_RADIUS_BY_IDX:/,/^]/p; /^pub fn frequency(/,/^}$/p; /^pub fn notification_radius(/,/^}$/p'
cat <<'CALX'
const WATER_FLUID:u32=1u32
const UPDATE_ALL:i32=3
const UPDATE_LIMIT:i32=512
pub struct Liquid{fluid:u32,source:bool}
pub struct Facts{one:u32=1u32}
impl Facts{
    pub fn block(self,_state:u32)->u32{return self.one}
    pub fn fixed_container(self,block:u32)->bool{return block!=self.one}
    pub fn get_bool(self,state:u32,key:String)->bool{
        return if key=="lit"{(state&self.one)!=0u32}else{(state&2u32)!=0u32}
    }
    pub fn with_bool(self,state:u32,key:String,value:bool)->u32 ! String{
        let bit=if key=="lit"{self.one}else{2u32}
        return if value{state|bit}else{state&~bit}
    }
    pub fn is_a(self,block:u32,kind:String)->bool{return block==self.one and kind=="CampfireBlock"}
}
pub struct EventSource{}
pub struct Level{now:u32,trace:List<String>=List<String>()}
impl Level{
    pub fn set_block_limited(mut self,_x:i32,_y:i32,_z:i32,state:u32,flags:i32,_limit:i32)->bool{
        self.now=state
        self.trace.push("set:{flags}")
        return true
    }
    pub fn play_sound(mut self,_x:i32,_y:i32,_z:i32,key:String,vol:f32,pitch:f32){
        if vol!=1.0f32 or pitch!=1.0f32{panic("unexpected pitch or volume")}
        self.trace.push("sound:{key}")
    }
    pub fn schedule_fluid(mut self,fluid:u32,_x:i32,_y:i32,_z:i32){
        if fluid!=WATER_FLUID{panic("unexpected fluid")}
        self.trace.push(String("water"))
    }
}
fn double_slab(_f:Facts,_block:u32,_state:u32)->bool{return false}
fn post(_f:Facts,l:mut Level,event:String,x:f64,y:f64,z:f64,_source:EventSource,state:u32?) ! String{
    if event!="minecraft:block_change" or x!=0.5 or y!=0.5 or z!=0.5 or state!=none{panic("unexpected post")}
    l.trace.push(String("post:block_change"))
}
CALX
# Run the native full place_liquid body unchanged with a trace-only, pinned
# campfire-state facts seam. Substitute only the generic wrapper signature.
extract src/world/flowing.calx '/^pub fn place_liquid</,/^}$/p' | sed '1s/^pub fn place_liquid.*{/pub fn place_liquid(f:Facts,level:mut Level,x:i32,y:i32,z:i32,state:u32,new:Liquid) ! String{/'
cat <<'CALX'
pub fn main() ! String{
    let facts=Facts{}
CALX
git -C "$repo" show "$revision:src/registry/builtin.calx" | python -c 'import sys; source=next(line for line in sys.stdin.read().splitlines() if line.lstrip().startswith("5 => [")); names=[s for s in source.split(chr(34))[1::2] if s in {"campfire","soul_campfire"}]; assert names==["campfire","soul_campfire"]; print("    let names:List<String>=["+",".join("String("+chr(34)+s+chr(34)+")" for s in names)+"]")'
cat <<'CALX'
    let facings=["north","south","west","east"]
    for name in names{
        for i in 0usize..facings.len(){
            for signal in [false,true]{
                for lit in [false,true]{
                    for wet in [false,true]{
                        let state=(u32.wrap(i)<<3u32)|(if signal{4u32}else{0u32})|(if lit{1u32}else{0u32})|(if wet{2u32}else{0u32})
                        let expected=(state&~1u32)|2u32
                        var l=Level{now:state}
                        try place_liquid(facts,mut l,0,0,0,state,Liquid{fluid:WATER_FLUID,source:true})
                        let trace=l.trace.join(",")
                        if lit and not wet{
                            if trace!="sound:entity.generic.extinguish_fire,post:block_change,set:3,water" or l.now!=expected{panic("native campfire douse order/state")}
                        }else if not wet{
                            if trace!="set:3,water" or l.now!=expected{panic("unlit native waterlogging")}
                        }else if trace!="" or l.now!=state{panic("already wet native refusal")}
                        var non_source=Level{now:state}
                        try place_liquid(facts,mut non_source,0,0,0,state,Liquid{fluid:WATER_FLUID,source:false})
                        if not non_source.trace.is_empty() or non_source.now!=state{panic("non-source native refusal")}
                        println("{name}|{facings[i]}|{if signal{1}else{0}}|{if lit{1}else{0}}|{if wet{1}else{0}}|{if lit and not wet{1}else{0}}")
                    }
                }
            }
        }
    }
    let key=String("minecraft:block_change")
    println("R|{frequency(key.copy())}|{notification_radius(key)}|{listener_radius_of(LISTENER_SENSOR)}")
}
CALX
} > "$work/src/source_campfire_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/source_campfire_fixture.calx -o fixture
./fixture
