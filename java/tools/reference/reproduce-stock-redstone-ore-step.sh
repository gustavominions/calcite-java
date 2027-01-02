#!/usr/bin/env bash
# usage: reproduce-stock-redstone-ore-step.sh <pinned checkout> <compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src,cache,tmp}
for file in world/digging world/block_flags worldgen/facts random/legacy random/source; do
    git -C "$repo" show "$revision:src/$file.calx" > "$work/${file##*/}.calx"
done
python3 - "$work" <<'PY'
import re,sys
from pathlib import Path
p=Path(sys.argv[1]);dig=(p/'digging.calx').read_text();flags=(p/'block_flags.calx').read_text();facts=(p/'facts.calx').read_text();legacy=(p/'legacy.calx').read_text();source=(p/'source.calx').read_text()
def fn(name,txt):return re.search(r'^pub fn '+name+r'\b.*?\n\}',txt,re.M|re.S).group()
ore=fn('interact_ore',dig).replace('pub fn interact_ore','fn interact_ore').replace(' ! Thrown',' ! String')
assert 'self.seed = (self.seed * MULTIPLIER + INCREMENT) & MASK' in legacy and 'return f32.nearest(r.next(24)) * 5.9604645e-8f32' in source
header='''module ore_step_fixture
const UPDATE_LIMIT:i32=512
const DOWN:i32=0
const UP:i32=1
const NORTH:i32=2
const SOUTH:i32=3
const WEST:i32=4
const EAST:i32=5
const SOLID_RENDER:u32=128
'''
body='''
struct Facts{flags:List<u32>}
impl Facts{
    fn solid_render(self,state:u32)->bool{return self.flags[usize(state)] & SOLID_RENDER !=0u32}
    fn get_bool(self,state:u32,name:str)->bool{_=self.flags.len();assert(name=="lit","lit");return state%2u32==1u32}
    fn with_bool(self,state:u32,name:String,value:bool)->u32 ! String{_=self.flags.len();assert(name=="lit" and value,"lit true");return state+1u32}
}
interface BlockAccess {fn state(mut self,f:Facts,x:i32,y:i32,z:i32)->u32 ! String}
interface BlockLevel {fn set_block_limited(mut self,x:i32,y:i32,z:i32,state:u32,flags:i32,limit:i32)->bool}
interface RandomSource {fn next_float(mut self)->f32}
struct Level{mask:i32,result:u32,seed:i64,reads:List<i32>=[],writes:i32=0,flags:i32=0}
impl BlockAccess for Level {
    fn state(mut self,f:Facts,x:i32,y:i32,z:i32)->u32 ! String{
        _=f
        for d in 0..6{if (x,y,z)==(step_x(d),step_y(d),step_z(d)){
            self.reads.push(d);return if (self.mask & (1<<d))!=0{1u32}else{0u32}
        }}
        fail String("not a neighbor")
    }
}
impl BlockLevel for Level{
    fn set_block_limited(mut self,x:i32,y:i32,z:i32,state:u32,flags:i32,limit:i32)->bool{
        assert((x,y,z)==(0,0,0) and limit==512,"limited update");self.result=state;self.flags=flags;self.writes+=1;return true
    }
}
impl RandomSource for Level{
    // Exact native LegacyRandom.next(24) and bits_float, checked above.
    fn next_float(mut self)->f32{self.seed=(self.seed*0x5DEECE66Di64+11i64)&0xFFFFFFFFFFFFi64;return f32.nearest(i32.wrap(self.seed>>24))*5.9604645e-8f32}
}
'''
main='''
pub fn main() ! String {
    let flags=state_flags();assert(flags.len()==37840,"pinned state count")
    let f=Facts{flags:flags.copy()};assert(not f.solid_render(0u32) and f.solid_render(1u32),"air and stone")
    var bits=String();let digits:[rune;16]=['0','1','2','3','4','5','6','7','8','9','a','b','c','d','e','f']
    for start in 0usize..(flags.len()/8){var b=0u32;for j in 0usize..8{if f.solid_render(u32.wrap(start*8+j)){b|=1u32<<u32.wrap(j)}};bits.push(digits[usize(b/16)]);bits.push(digits[usize(b%16)])}
    println("flags|{bits}")
    for s in 0u32..4u32{for mask in 0..64{
        let seed=7612345i64+i64(s)*67+i64(mask)
        var level=Level{mask:mask,result:s,seed:(seed^0x5DEECE66Di64)&0xFFFFFFFFFFFFi64}
        try interact_ore(f,mut level,s,0,0,0)
        assert(level.reads==[0,1,2,3,4,5],"native directional visit order")
        println("{s}|{mask}|{seed}|{level.seed}|{level.result}|{level.flags}|{level.writes}")
    }}
}
'''
(p/'src/ore_step_fixture.calx').write_text(header+'\n'.join(fn(n,facts) for n in ['step_x','step_y','step_z'])+'\n'+fn('state_flags',flags)+'\n'+body+ore+'\n'+main)
PY
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" XDG_CACHE_HOME="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/ore_step_fixture.calx -o fixture >&2
./fixture
