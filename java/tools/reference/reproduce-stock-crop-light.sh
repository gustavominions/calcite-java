#!/usr/bin/env bash
# Native light-gate witness, not a full simulation of the crop growth owner.
# Usage: bash reproduce-stock-crop-light.sh <pinned native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
git -C "$repo" show "$revision:src/world/natural.calx" > "$work/natural.calx"
git -C "$repo" show "$revision:src/world/random_ticks.calx" > "$work/ticks.calx"
# Extract the original raw light and predicate implementations and the exact
# light expressions used in the four selected native tick branches.
python3 - "$work" <<'PY'
import re,sys
from pathlib import Path
p=Path(sys.argv[1]); natural=(p/'natural.calx').read_text(); ticks=(p/'ticks.calx').read_text()
def body(name,txt,indent=''):
    return re.search(r'^'+indent+r'(?:pub )?fn '+name+r'\b.*?\n'+indent+r'\}',txt,re.M|re.S).group()
raw=body('raw_brightness',natural)
atleast=body('raw_brightness_at_least',natural,'    ')
bound=body('growth_bound',ticks)
crop=body('grow_crop',ticks,'    ')
stem=body('grow_stem',ticks,'    ')
pitcher=body('grow_pitcher',ticks,'    ')
berry=ticks.split('} else if kind == BERRY_BUSH {',1)[1].split('} else if kind == NETHER_WART {',1)[0]
def shade_expr(s,n):
    exp=re.search(r'raw_brightness\(level, x, y, z, 0\) < '+str(n),s).group()
    return 'not ('+exp+')'
berry_expr=re.search(r'raw_brightness_at_least\(level, x, y \+ 1, z, 0, 9\)',berry).group()
data='''module crop_light_fixture
pub interface SpawnLevel {
    fn light(self, sky: bool, x: i32, y: i32, z: i32) -> i32
'''+atleast+'''
}
pub struct Level { sky: i32=0, block: i32=0 }
impl SpawnLevel for Level {
    fn light(self, sky: bool, x:i32, y:i32, z:i32)->i32 {
        _ = (x,y,z)
        return if sky {self.sky} else {self.block}
    }
}
'''+raw+'\n'+bound+'''
fn raw_brightness_at_least<L: SpawnLevel>(level:L,x:i32,y:i32,z:i32,darken:i32,threshold:i32)->bool {
    return level.raw_brightness_at_least(x,y,z,darken,threshold)
}
pub fn main(){
    for (sky,block,darken) in [(15,0,12),(0,0,12),(8,0,12),(9,0,12),(0,8,12),(0,9,12),(15,0,0)] {
        let level=Level{sky:sky,block:block}
        let (x,y,z)=(0,6,0)
        let crop='''+shade_expr(crop,9)+'''
        let stem='''+shade_expr(stem,9)+'''
        let pitcher='''+shade_expr(pitcher,8)+'''
        let berry='''+berry_expr+'''
        println("{sky}|{block}|{darken}|{if crop{1}else{0}}|{if stem{1}else{0}}|{if pitcher{1}else{0}}|{if berry{1}else{0}}|{raw_brightness(level,x,y,z,darken)}|{growth_bound(2.0f32)}")
    }
}
'''
(p/'src/crop_light_fixture.calx').write_text(data)
PY
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/crop_light_fixture.calx -o fixture >&2
./fixture
