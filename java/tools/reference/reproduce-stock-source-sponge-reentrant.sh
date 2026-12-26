#!/usr/bin/env bash
# usage: bash reproduce-stock-source-sponge-reentrant.sh <native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
extract(){ git -C "$repo" show "$revision:$1" | sed -n "$2"; }
{
echo 'module source_sponge_reentrant_fixture'
extract src/world/water_blocks.calx '/^.*const SPONGE_MOST:/p; /^.*const SPONGE_DEPTH:/p'
cat <<'CALX'
const UPDATE_LIMIT:i32=512
const DOWN:i32=0
const UP:i32=1
const NORTH:i32=2
const SOUTH:i32=3
const WEST:i32=4
const EAST:i32=5
pub struct Pos{ x:i32,y:i32,z:i32 }
impl Pos{pub fn pack(self)->i64{return i64(self.x)*1000000+i64(self.y)*1000+i64(self.z)}}
pub struct Ids{air_state:u32=0u32,wet_sponge:u32=2u32}
pub struct Facts{ids:Ids=Ids{}}
impl Facts{
    pub fn default_state(self,id:u32)->u32{if id!=self.ids.wet_sponge{panic("native wet state")};return id}
    pub fn fluid_in(self,state:u32,name:str)->bool{return state==self.ids.wet_sponge+1u32 and (name=="minecraft:water" or name=="minecraft:bubble_column_can_occupy")}
    pub fn block(self,state:u32)->u32{return state+self.ids.air_state}
    pub fn class_name(self,state:u32)->String{if state!=self.ids.wet_sponge+1u32{panic("not source water")};return String("LiquidBlock")}
    pub fn get_int(self,state:u32,key:str)->i32?{if state!=self.ids.wet_sponge+1u32 or key!="level"{panic("native source water")};return some(0)}
    pub fn fluid(self,state:u32)->u32{return if state==self.ids.wet_sponge+1u32{1u32}else{0u32}}
    pub fn is_source(self,state:u32)->bool{return self.fluid(state)==1u32}
    pub fn fluid_amount(self,state:u32)->i32{return if self.is_source(state){8}else{0}}
    pub fn in_tag(self,state:u32,_key:str)->bool{if state>self.ids.wet_sponge+1u32{panic("unknown tier")};return false}
    pub fn bubble_column_can_occupy(self,state:u32)->bool{return self.is_source(state)}
    pub fn enables_bubble_drag_down(self,state:u32)->bool{if state>self.ids.wet_sponge+1u32{panic("unknown neighbor")};return false}
    pub fn enables_bubble_push_up(self,state:u32)->bool{if state>self.ids.wet_sponge+1u32{panic("unknown neighbor")};return false}
}
pub struct Env{facts:Facts}
fn opposite(d:i32)->i32{return d^1}
fn step_x(d:i32)->i32{return if d==4{-1}else if d==5{1}else{0}}
fn step_y(d:i32)->i32{return if d==0{-1}else if d==1{1}else{0}}
fn step_z(d:i32)->i32{return if d==2{-1}else if d==3{1}else{0}}
pub struct Level{water:Set<i64>=Set<i64>(),wet:bool=false,asking:bool=false,running:bool=false,added:List<Pos>=List<Pos>(),sounds:i32=0,trace:List<String>=List<String>(),timers:Set<i64>=Set<i64>(),timer_order:List<String>=List<String>(),removed:i32=0,inner:i32=0}
impl Level{
    pub fn ask_writes(mut self,value:bool)->bool{let previous=self.asking;self.asking=value;return previous}
    pub fn state(self,_f:Facts,x:i32,y:i32,z:i32)->u32 ! String{
        if x==6 and y==12 and z==6{return if self.wet{2u32}else{1u32}}
        return if self.water.contains(Pos{x:x,y:y,z:z}.pack()){3u32}else{0u32}
    }
    pub fn change_refused(self,x:i32,y:i32,z:i32)->bool{if not self.water.contains(Pos{x:x,y:y,z:z}.pack()) or not self.asking{panic("native held water notice")};return false}
    pub fn schedule_fluid(mut self,fluid:u32,x:i32,y:i32,z:i32){
        if fluid!=1u32{panic("expected water fluid")};
        let key=Pos{x:x,y:y,z:z}.pack();self.trace.push("T:{x},{y},{z}")
        if not self.timers.contains(key){self.timers.insert(key);self.timer_order.push("{x},{y},{z}")}
    }
    pub fn schedule_block(mut self,_kind:u32,_x:i32,_y:i32,_z:i32,_delay:i32,_priority:i32){self.trace.push(String("unexpected"));panic("no bubble block tick")}
    pub fn neighbours(mut self,x:i32,y:i32,z:i32){
        for i in 0..6{
            let d=update_order(i);let nx=x+step_x(d);let ny=y+step_y(d);let nz=z+step_z(d)
            if nx==6 and ny==12 and nz==6 and not self.wet{
                self.inner+=1
                match sponge_absorb_with_notice(Env{facts:Facts{}},mut self,nx,ny,nz){ok=>{},err(e)=>panic(e)}
                if not self.wet or self.sounds!=1{panic("actual nested search did not finish")}
                // Native CollectingNeighborUpdater.runUpdates processes
                // added entries in insertion order before resuming a
                // partly-run Multi entry. Nested plain-source writes add
                // exactly Multi then six Shape entries; all sample live
                // state at execution, after the inner wet/sound.
                for j in 0..self.added.len(){
                    let pos=self.added[j]
                    self.neighbours(pos.x,pos.y,pos.z)
                    self.shapes(pos.x,pos.y,pos.z)
                }
                self.added.clear()
            }else if self.water.contains(Pos{x:nx,y:ny,z:nz}.pack()){match liquid_changed(Env{facts:Facts{}},mut self,3u32,nx,ny,nz){ok=>{},err(e)=>panic(e)}}
        }
    }
    pub fn shapes(mut self,x:i32,y:i32,z:i32){
        for i in 0..6{
            let d=shape_order(i);let nx=x+step_x(d);let ny=y+step_y(d);let nz=z+step_z(d)
            if self.water.contains(Pos{x:nx,y:ny,z:nz}.pack()){match liquid_shape(Facts{},mut self,3u32,nx,ny,nz,opposite(d),0u32){ok(s)=>if s!=3u32{panic("native source shape mutated")},err(e)=>panic(e)}}
        }
    }
    pub fn set_block_with_notice(mut self,x:i32,y:i32,z:i32,state:u32,flags:i32,limit:i32)->bool{
        if limit!=512{panic("native update limit")}
        let key=Pos{x:x,y:y,z:z}.pack()
        if state==0u32 and flags==11 and self.water.contains(key) and self.asking{
            self.water.remove(key);self.removed+=1;self.trace.push("W:{x},{y},{z}:11")
            if self.running{
                self.added.push(Pos{x:x,y:y,z:z})
            }else{
                self.running=true
                self.neighbours(x,y,z)
                self.running=false
                self.shapes(x,y,z)
            }
            return true
        }
        if x==6 and y==12 and z==6 and state==2u32 and flags==2{
            if self.wet{return false}
            if not self.running or not self.asking{panic("inner wet runs inside outer neighbor chain")}
            self.wet=true;self.trace.push(String("S:wet:2"))
            // Inner wet adds six shape entries. Its direct neighbours
            // are already dry: no fluid update when dequeued.
            for d in 0..6{
                if self.water.contains(Pos{x:x+step_x(d),y:y+step_y(d),z:z+step_z(d)}.pack()){panic("wet direct fluid")}
            }
            return true
        }
        panic("unexpected native set")
    }
    pub fn play_sound(mut self,x:i32,y:i32,z:i32,id:str,volume:f32,pitch:f32){
        if x!=6 or y!=12 or z!=6 or id!="block.sponge.absorb" or volume!=1.0f32 or pitch!=1.0f32 or not self.wet{panic("native sound")}
        if self.asking!=(self.sounds==0){panic("native nested ask-writes state")}
        self.sounds+=1
        self.trace.push("A:{id}")
    }
}

CALX
extract src/world/block_updates.calx '/^pub fn update_order(/,/^}$/p; /^pub fn shape_order(/,/^}$/p'
# Actual liquid neighbor handler with the plain source-only should-spread guard
# (no blue ice, lava, bubble makers or custom fluid in this closed fixture).
cat <<'CALX'
fn should_spread(e:Env,level:Level,state:u32,x:i32,y:i32,z:i32)->bool ! String{
    if e.facts.fluid(state)!=1u32{panic("plain water required")}
    for d in 0..6{let cell=try level.state(e.facts,x+step_x(d),y+step_y(d),z+step_z(d));if cell>3u32{panic("unknown plain contact")}}
    return true
}
CALX
extract src/world/block_updates.calx '/^fn liquid_changed</,/^}$/p' | sed '1s/^fn liquid_changed.*{/fn liquid_changed(e:Env,level:mut Level,state:u32,x:i32,y:i32,z:i32) ! String{/;s/should_spread(e, mut level, state, x, y, z, notify)/should_spread(e, level, state, x, y, z)/'
cat <<'CALX'
fn liquid_shape(f:Facts,r:mut Level,state:u32,x:i32,y:i32,z:i32,d:i32,neighbour:u32)->u32 ! String{
    let block=f.block(state)
CALX
extract src/worldgen/shapes.calx '/^    if kind == SHAPE_LIQUID {$/,/^    }$/p' | sed '1d'
extract src/world/water_blocks.calx '/^pub fn sponge_absorb_with_notice</,/^}$/p' | sed '1s/^pub fn sponge_absorb_with_notice.*{/pub fn sponge_absorb_with_notice(e:Env,level:mut Level,x:i32,y:i32,z:i32) ! String{/;s/, notify)/)/g'
extract src/world/water_blocks.calx '/^fn remove_water_with_notice</,/^}$/p' | sed '1s/^fn remove_water_with_notice.*{/fn remove_water_with_notice(e:Env,level:mut Level,sx:i32,sy:i32,sz:i32)->bool ! String{/;s/, notify)/)/g;s/BlockPos {/Pos {/'
# Exact visitor through the admitted plain source-water branch. No aquatic/waterlogged/custom block path.
extract src/world/water_blocks.calx '/^fn take_water_with_notice</,/^    if kind == "BubbleColumnBlock" {$/p' | sed '1s/^fn take_water_with_notice.*{/fn take_water_with_notice(e:Env,level:mut Level,sx:i32,sy:i32,sz:i32,x:i32,y:i32,z:i32)->bool ! String{/;s/, notify)/)/g;$d'
echo '    panic("unsupported visitor kind")'
echo '}'
cat <<'CALX'
fn add(l:mut Level,x:i32,y:i32,z:i32){l.water.insert(Pos{x:x,y:y,z:z}.pack())}
pub fn main() ! String{
    for name in ["two","cross","depth","lake"]{
        var l=Level{};add(mut l,7,12,6)
        if name=="two"{add(mut l,5,12,6)}
        else if name=="cross"{
            add(mut l,5,12,6);add(mut l,6,11,6);add(mut l,6,13,6);add(mut l,6,12,5);add(mut l,6,12,7)
            add(mut l,7,11,6);add(mut l,5,11,6);add(mut l,6,11,5);add(mut l,6,13,7)
        }else if name=="depth"{
            add(mut l,6,12,5);for x in 8..14{add(mut l,x,12,6)}
        }else{
            for x in 0..13{for z in 0..13{if x!=6 or z!=6{add(mut l,x,12,z)}}}
        }
        try sponge_absorb_with_notice(Env{facts:Facts{}},mut l,6,12,6)
        if not l.wet or l.asking or l.inner!=1 or l.sounds!=2 or l.running or not l.added.is_empty(){panic("native final pair/reentry")}
        let expected=if name=="two"{2}else if name=="cross"{10}else if name=="depth"{7}else{65}
        if l.removed!=expected{panic("native reentrant cap/depth {l.removed} != {expected}")}
        let trace=l.trace.join(";");let queue=l.timer_order.join(";")
        println("{name}|{l.removed}|{trace}|{queue}")
    }
}
CALX
} > "$work/src/source_sponge_reentrant_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/source_sponge_reentrant_fixture.calx -o fixture >&2
./fixture
