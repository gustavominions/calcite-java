#!/usr/bin/env bash
# Native saved_of's terminal status condition, for ordinary marker-free slots.
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src,cache,tmp}
python3 - "$repo" "$work" <<'PY'
import hashlib,re,sys
from pathlib import Path
repo,work=map(Path,sys.argv[1:])
def pinned(name,sha):
    raw=(repo/name).read_bytes()
    if hashlib.sha256(raw).hexdigest()!=sha:
        raise ValueError('not pinned: '+name)
    return raw.decode()
chunk=pinned('src/storage/chunk.calx','84d15cd7b90eead3823974480571bfd9102569bc5c8ef062b07bae92f728775a')
jobs=pinned('src/server/chunk_jobs.calx','c0d9a4aa0fd4400f8572a9d0c23da8b96d7c08331c4abde1c39a383d6978d3fd')
builtin=pinned('src/registry/builtin.calx','4599dae380fd102f8392884719c4e672ad244adc4a3ba745d7cfdc37784bf13c')
scheduler=pinned('src/worldgen/scheduler.calx','80fa8a0de794f9bc9756af17aada6b451894a3d8d3861214813b71ed7d7e1b26')
names=re.search(r'^        13 => (\[.*\]),$',builtin,re.M).group(1)
method=re.search(r'^    pub fn has_light\b.*?\n    \}',chunk,re.M|re.S).group(0)
saved_of=re.search(r'^pub fn saved_of\b.*?\n\}',jobs,re.M|re.S).group(0)
branch=re.search(r'^    if context\.format\.has_light\(eff\) \{\n        return \(Saved\.Full, starts, old, refs\)\n    \}',saved_of,re.M).group(0)
assert 'if seed == SAVED_FULL {\n                // Never decorated again (CAL-1185).\n                return\n            }' in scheduler
source='''module terminal_status_fixture
pub struct ChunkFormat {light_status:u32=8u32}
impl ChunkFormat {
'''+method+'''
}
pub struct Context {format:ChunkFormat}
fn terminal(context:Context,eff:u32)->bool{
'''+branch.replace('return (Saved.Full, starts, old, refs)','return true')+'''
    return false
}
pub fn main(){
    let names='''+names+'''
    let context=Context{format:ChunkFormat{}}
    for (i,n) in names.enumerate(){println("{n}|{terminal(context,u32.wrap(i))}")}
}
'''
(work/'src/terminal_status_fixture.calx').write_text(source)
PY
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
(cd "$work"; "$compiler" build src/terminal_status_fixture.calx -o fixture; ./fixture)
