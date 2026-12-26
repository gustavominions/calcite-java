#!/usr/bin/env bash
# usage: bash reproduce-stock-berry-growth-vibration.sh <native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
extract(){ git -C "$repo" show "$revision:$1" | sed -n "$2"; }
{
echo 'module berry_growth_fixture'
extract src/world/vibrations.calx '/^pub const LISTENER_SENSOR:/p; /^pub const LISTENER_CALIBRATED:/p; /^pub fn listener_radius_of(/,/^}$/p; /^pub fn builtin_game_event_path_index(/,/^}$/p; /^pub fn builtin_game_event_index(/,/^}$/p; /^pub const EVENT_FREQ_BY_IDX:/,/^]/p; /^pub const EVENT_RADIUS_BY_IDX:/,/^]/p; /^pub fn frequency(/,/^}$/p; /^pub fn notification_radius(/,/^}$/p'
cat <<'CALX'
pub struct Facts{present:bool=true}
impl Facts{
    pub fn get_int(self,state:u32,key:String)->i32?{if not self.present or key!="age"{panic("wrong fixture")}
        return some(i32.wrap(state))
    }
    pub fn with_int(self,_state:u32,key:String,value:i32)->u32 ! String{if not self.present or key!="age"{panic("wrong fixture")}
        return u32.wrap(value)
    }
}
pub struct Level{chance:i32,light:i32,now:u32,draws:i32=0,trace:List<String>=List<String>()}
impl Level{
    pub fn next_int_below(mut self,bound:i32)->i32{if bound!=5 or self.draws!=0 or self.now>=3u32{panic("native berry draw")}
        self.draws+=1;return self.chance
    }
    pub fn set_block(mut self,_x:i32,_y:i32,_z:i32,state:u32,flags:i32)->bool{if flags!=2 or self.draws!=1{panic("native berry flags")}
        self.now=state;self.trace.push(String("set"));return true
    }
}
fn raw_brightness_at_least(l:Level,_x:i32,y:i32,_z:i32,darken:i32,min:i32)->bool{
    if y!=1 or darken!=0 or min!=9 or l.draws!=1{panic("wrong native raw brightness")}
    return l.light>=min
}
fn post_at_block(_f:Facts,l:mut Level,event:String,_x:i32,_y:i32,_z:i32,state:u32?) ! String{
    if event!="block_change" or state!=some(l.now){panic("wrong native new-state post")}
    l.trace.push(String("post"))
}
fn berry_tick(f:Facts,level:mut Level,state:u32,x:i32,y:i32,z:i32) ! String{
CALX
# Extract the actual selected BERRY_BUSH branch body unchanged.
git -C "$repo" show "$revision:src/world/random_ticks.calx" | python -c 'import sys; s=sys.stdin.read(); print(s.split("        } else if kind == BERRY_BUSH {",1)[1].split("        } else if kind == NETHER_WART {",1)[0])'
echo '}'
cat <<'CALX'
pub fn main() ! String{
    for age in 0..4{for chance in 0..5{for light in 0..16{
        var l=Level{chance:chance,light:light,now:u32.wrap(age)}
        try berry_tick(Facts{},mut l,u32.wrap(age),0,0,0)
        let changed=l.now!=u32.wrap(age)
        let trace=l.trace.join(",")
        if (changed and trace!="set,post") or (not changed and trace!=""){panic("native berry event order")}
        println("{age}|{chance}|{light}|{l.now}|{if changed{1}else{0}}|{l.draws}")
    }}}
    let key=String("minecraft:block_change");println("R|{frequency(key.copy())}|{notification_radius(key)}|{listener_radius_of(LISTENER_SENSOR)}")
}
CALX
} > "$work/src/berry_growth_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/berry_growth_fixture.calx -o fixture
./fixture
