#!/usr/bin/env bash
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src,cache,tmp}
git -C "$repo" show "$revision:src/worldgen/scheduler.calx" > "$work/scheduler.calx"
python3 - "$work" <<'PY'
import re,sys
from pathlib import Path
p=Path(sys.argv[1]); s=(p/'scheduler.calx').read_text()
assert 'Saved.Decorated(d) => {\n                self.goes_on_below_zero(key, d)\n                self.saved.insert(key, d)\n                seed = SAVED_DECORATED' in s
assert 'if seed == SAVED_DECORATED {\n                // Decorated already: its terrain is read from what was saved, and nothing else.\n                out.push(node(TERRAIN, x, z))' in s
names=['SAVED_NOTHING','SAVED_TERRAIN','SAVED_DECORATED','SAVED_FULL','SAVED_RETROGEN','TERRAIN','DECORATE','FINISH']
consts='\n'.join(re.search(r'^const '+n+r':.*$',s,re.M).group() for n in names)
helper=re.search(r'^    fn nothing_to_do\b.*?\n    \}',s,re.M|re.S).group()
source='''module retrogen_dep_fixture
'''+consts+'''
pub struct Seeds{value:u8}
impl Seeds{
    pub fn get(self,key:i64)->u8?{
        if key!=7i64{panic("unexpected dependency")}
        return some(self.value)
    }
}
pub struct Scheduler{seeds:Seeds}
fn kind_of(n:i64)->i64{return n}
fn x_of(n:i64)->i32{return if n>=0i64{3}else{0}}
fn z_of(n:i64)->i32{return if n>=0i64{4}else{0}}
fn chunk_key(x:i32,z:i32)->i64{return i64(x+z)}
impl Scheduler{
'''+helper+'''
}
pub fn main(){
    for seed in [SAVED_NOTHING,SAVED_TERRAIN,SAVED_DECORATED,SAVED_FULL,SAVED_RETROGEN]{
        let scheduler=Scheduler{seeds:Seeds{value:seed}}
        for kind in [TERRAIN,DECORATE,FINISH]{
            println("{seed}|{kind}|{scheduler.nothing_to_do(kind)}")
        }
    }
}
'''
(p/'src/retrogen_dep_fixture.calx').write_text(source)
PY
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
(cd "$work"; "$compiler" build --jobs 1 src/retrogen_dep_fixture.calx -o fixture; ./fixture)
