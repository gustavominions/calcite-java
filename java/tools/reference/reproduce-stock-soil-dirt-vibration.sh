#!/usr/bin/env bash
# usage: bash reproduce-stock-soil-dirt-vibration.sh <native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
extract(){ git -C "$repo" show "$revision:$1" | sed -n "$2"; }
{
echo 'module soil_dirt_fixture'
extract src/world/vibrations.calx '/^pub const LISTENER_SENSOR:/p; /^pub const LISTENER_CALIBRATED:/p; /^pub fn listener_radius_of(/,/^}$/p; /^pub fn builtin_game_event_path_index(/,/^}$/p; /^pub fn builtin_game_event_index(/,/^}$/p; /^pub const EVENT_FREQ_BY_IDX:/,/^]/p; /^pub const EVENT_RADIUS_BY_IDX:/,/^]/p; /^pub fn frequency(/,/^}$/p; /^pub fn notification_radius(/,/^}$/p'
cat <<'CALX'
const UPDATE_ALL:i32=3
const UPDATE_LIMIT:i32=512
pub struct Aabb{min_x:f64,min_y:f64,min_z:f64,max_x:f64,max_y:f64,max_z:f64}
pub struct Ids{dirt:u32=8u32}
pub struct Facts{ids:Ids=Ids{}}
impl Facts{
    pub fn get_int(self,s:u32,key:String)->i32?{if key!="moisture" or self.ids.dirt!=8u32{panic("native moisture fixture")}
        return some(i32.wrap(s))
    }
    pub fn with_int(self,_s:u32,key:String,value:i32)->u32 ! String{if key!="moisture" or self.ids.dirt!=8u32{panic("native moisture fixture")}
        return u32.wrap(value)
    }
    pub fn fluid_in(self,s:u32,name:String)->bool{return s==self.ids.dirt+2u32 and name=="minecraft:water"}
    pub fn in_set(self,s:u32,set:u32)->bool{return s==self.ids.dirt+1u32 and set==1u32}
    pub fn default_state(self,kind:u32)->u32{if kind!=self.ids.dirt{panic("native dirt fixture")}
        return kind
    }
}
pub struct Env{facts:Facts}
pub struct RandomTicks{dirt:u32=8u32,maintains_farmland:u32=1u32}
pub struct Level{wet:bool,rain:bool,crop:bool,now:u32,survives:bool=true,flags:i32=0,trace:List<String>=List<String>()}
impl Level{
    pub fn spawn_state(self,x:i32,y:i32,z:i32)->u32{
        return if self.crop and x==0 and y==1 and z==0{9u32}else if self.wet and x==1 and y==0 and z==0{10u32}else{11u32}
    }
    pub fn raining_at(self,x:i32,y:i32,z:i32)->bool ! String{if x!=0 or y!=1 or z!=0{panic("native rain position")}
        return self.rain
    }
    pub fn add_push_up(mut self,a:Aabb){
        if a.min_x!=0.0 or a.min_y!=0.9375 or a.min_z!=0.0 or a.max_x!=1.0 or a.max_y!=1.0 or a.max_z!=1.0{panic("native top slab bounds")}
        self.trace.push(String("lift"))
    }
    pub fn set_block(mut self,_x:i32,_y:i32,_z:i32,state:u32,flags:i32)->bool{self.now=state;self.flags=flags;self.trace.push(String("set"));return true}
    pub fn set_block_limited(mut self,x:i32,y:i32,z:i32,state:u32,flags:i32,limit:i32)->bool{if limit!=512{panic("native update limit")}
        return self.set_block(x,y,z,state,flags)
    }
}
fn post_at_block(_f:Facts,l:mut Level,event:String,_x:i32,_y:i32,_z:i32,state:u32?) ! String{
    if event!="block_change" or state!=some(8u32) or l.now!=8u32{panic("native new dirt event")}
    l.trace.push(String("post"))
}
fn can_survive(_e:Env,l:Level,_state:u32,_x:i32,_y:i32,_z:i32)->bool ! String{return l.survives}
CALX
# Exact random farmland and near-water source bodies.
echo 'impl RandomTicks{'
extract src/world/random_ticks.calx '/^    fn farmland_tick</,/^    }$/p' | sed '1s/^    fn farmland_tick.*{/    pub fn farmland_tick(self,f:Facts,level:mut Level,state:u32,x:i32,y:i32,z:i32) ! String{/'
echo '}'
extract src/world/random_ticks.calx '/^fn near_water</,/^}$/p' | sed '1s/^fn near_water.*{/fn near_water(f:Facts,level:Level,x:i32,y:i32,z:i32)->bool{/'
echo 'fn scheduled_soil(e:Env,level:mut Level,state:u32,x:i32,y:i32,z:i32,kind:String) ! String{'
echo '    let f=e.facts'
git -C "$repo" show "$revision:src/world/block_updates.calx" | python -c 'import sys;s=sys.stdin.read(); marker="    if kind == \"FarmlandBlock\" or kind == \"PathBlock\" {\n"; section=s.split(marker,1)[1].split("    if kind == \"FireBlock\" {",1)[0];print(marker+section)'
echo '}'
cat <<'CALX'
pub fn main() ! String{
    let f=Facts{}
    for moisture in 0..8u32{for wet in [false,true]{for rain in [false,true]{for crop in [false,true]{
        var l=Level{wet:wet,rain:rain,crop:crop,now:moisture}
        try RandomTicks{}.farmland_tick(f,mut l,moisture,0,0,0)
        let trace=l.trace.join(",")
        let dirt=l.now==8u32
        if dirt and (l.flags!=3 or trace!="lift,set,post"){panic("native dirt order")}
        if not dirt and l.now!=moisture and (l.flags!=2 or trace!="set"){panic("native moisture order")}
        if l.now==moisture and trace!=""{panic("native unchanged")}
        println("{moisture}|{if wet{1}else{0}}|{if rain{1}else{0}}|{if crop{1}else{0}}|{l.now}|{l.flags}|{if dirt{1}else{0}}")
    }}}}
    // Native scheduled path always converts, farmland only if survival recheck fails.
    for path in [false,true]{for survives in [false,true]{
        var l=Level{wet:false,rain:false,crop:false,now:0u32,survives:survives}
        try scheduled_soil(Env{facts:f},mut l,0u32,0,0,0,String(if path{"PathBlock"}else{"FarmlandBlock"}))
        let trace=l.trace.join(",")
        if path or not survives{if l.now!=8u32 or l.flags!=3 or trace!="lift,set,post"{panic("native scheduled soil order")}}
        else if l.now!=0u32 or trace!=""{panic("native surviving farmland")}
    }}
    let key=String("minecraft:block_change");println("R|{frequency(key.copy())}|{notification_radius(key)}|{listener_radius_of(LISTENER_SENSOR)}")
}
CALX
} > "$work/src/soil_dirt_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/soil_dirt_fixture.calx -o fixture
./fixture
