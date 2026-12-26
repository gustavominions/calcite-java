#!/usr/bin/env bash
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src,cache,tmp}
git -C "$repo" show "$revision:src/world/block_updates.calx" > "$work/updates.calx"
python3 - "$work" <<'PY'
import re,sys
from pathlib import Path
p=Path(sys.argv[1]);s=(p/'updates.calx').read_text()
def helper(name):
 source=re.search(r'^(?:pub )?fn '+name+r'\b.*?\n\}',s,re.M|re.S).group()
 source=re.sub(r'<L: .*?>\(', '(',source,count=1).replace('level: mut L','level: mut Level').replace('! Thrown','! String')
 source=source.replace(', notify: F)',')').replace(', notify)',')').replace(', |_| {})',')')
 return source
prefix='''module tilt_fixture
const UPDATE_LIMIT:i32=512
pub struct Facts{block_kind:u32=1u32}
impl Facts{
    pub fn block(self,_state:u32)->u32{return self.block_kind}
    pub fn get_name(self,state:u32,_name:str)->String?{
        if self.block_kind!=1u32{panic("unexpected block")}
        return some(if state==0u32{String("none")}else if state==1u32{String("unstable")}else if state==2u32{String("partial")}else{String("full")})
    }
    pub fn with_name(self,_state:u32,_key:str,value:String)->u32 ! String{
        if self.block_kind!=1u32{panic("unexpected block")}
        return if value=="none"{0u32}else if value=="unstable"{1u32}else if value=="partial"{2u32}else{3u32}
    }
}
pub struct EventSource{}
pub struct Level{state:u32=0u32,powered:bool=false,flags:i32=0,event:i32=0,sound:i32=0,draw:f32=0.0f32,pitch:f32=0.0f32,draws:i32=0,delay:i32=0}
impl Level{
    pub fn set_block_limited(mut self,_x:i32,_y:i32,_z:i32,state:u32,flags:i32,_limit:i32)->bool{
        if self.state==state{return false}; self.state=state;self.flags=flags;return true
    }
    pub fn set_block_with_notice(mut self,x:i32,y:i32,z:i32,state:u32,flags:i32,limit:i32)->bool{return self.set_block_limited(x,y,z,state,flags,limit)}
    pub fn next_float(mut self)->f32{self.draws+=1;return self.draw}
    pub fn draw_toggle_float(mut self)->f32{return self.next_float()}
    pub fn play_sound(mut self,_x:i32,_y:i32,_z:i32,id:str,volume:f32,pitch:f32){
        if volume!=1.0f32{panic("sound volume")}
        self.sound=if id=="block.big_dripleaf.tilt_up"{1}else if id=="block.big_dripleaf.tilt_down"{2}else{panic("unexpected sound")}
        self.pitch=pitch
    }
    pub fn schedule_block(mut self,block:u32,_x:i32,_y:i32,_z:i32,delay:i32,priority:i32){if block!=1u32 or priority!=0{panic("unexpected schedule")};self.delay=delay}
}
fn has_neighbour_signal(_f:Facts,level:Level,_x:i32,_y:i32,_z:i32,strong:bool)->bool ! String{if not strong{panic("expected strong")};return level.powered}
fn post(_f:Facts,level:mut Level,event:String,_x:f64,_y:f64,_z:f64,_source:EventSource,_none:u32?) ! String{
    if event!="minecraft:block_change"{panic("unexpected game event")}; level.event+=1
}
'''
body='\n'.join(helper(n) for n in ['dripleaf_tick','tilt_leaf','tilt_event','reset_tilt','reset_tilt_with_notice'])
main='''pub fn main() ! String{
    let f=Facts{}
    for state in 0u32..4u32{
        for powered in [false,true]{
            for i in 0..4{
                let draw=f32.nearest(i)*0.25f32
                var level=Level{state:state,powered:powered,draw:draw}
                try dripleaf_tick(f,mut level,state,0,0,0)
                let p=if powered{1}else{0}
                println("{state}|{p}|{i}|{level.state}|{level.flags}|{level.event}|{level.sound}|{level.draws}|{level.delay}|{level.pitch.to_bits()}")
            }
        }
    }
}
'''
(p/'src/tilt_fixture.calx').write_text(prefix+body+'\n'+main)
PY
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/tilt_fixture.calx -o fixture >&2
./fixture
