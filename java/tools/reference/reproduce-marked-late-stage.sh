#!/usr/bin/env bash
# Actual native late_data/parked_with status and marker-selection source.
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src,cache,tmp}
python3 - "$repo" "$work" <<'PY'
import hashlib,re,sys
from pathlib import Path
repo,work=map(Path,sys.argv[1:])
def pinned(path,sha):
    raw=(repo/path).read_bytes()
    if hashlib.sha256(raw).hexdigest()!=sha:
        raise ValueError("source not pinned: "+path)
    return raw.decode()
storage=pinned('src/storage/chunk.calx','84d15cd7b90eead3823974480571bfd9102569bc5c8ef062b07bae92f728775a')
gen=pinned('src/worldgen/generator.calx','0daebc74525b71ae7d4388ec07633a52607d7d97ad6f9115464ac81ccc20164a')
builtin=pinned('src/registry/builtin.calx','4599dae380fd102f8392884719c4e672ad244adc4a3ba745d7cfdc37784bf13c')
names=re.search(r'^        13 => (\[.*\]),$',builtin,re.M).group(1)
methods='\n'.join(re.search(r'^    pub fn '+n+r'\b.*?\n    \}',storage,re.M|re.S).group(0) for n in ['has_features','has_spawned','part_way_status'])
selected=re.search(r'^    data.status = format.part_way_status\(p.decorated\).max\(status\)\n.*?\n    if let r = p.made.below_zero \{.*?\n    \}',gen,re.M|re.S).group(0)
assert 'p.made.saved_status.max(before.status), kept' in gen
source='''module marked_late_stage_fixture
pub struct ChunkFormat { terrain_status:u32=5u32,features_status:u32=6u32,spawn_status:u32=9u32 }
impl ChunkFormat {
'''+methods+'''
}
struct Retrogen {target_status:u32,statuses_to_rerun:List<u32>=[]}
struct FixtureMade {below_zero:Retrogen?}
struct FixtureParked {decorated:bool,made:FixtureMade}
struct Data {status:u32=0u32,retrogen:Retrogen?=none}
fn transition(format:ChunkFormat,p:FixtureParked,status:u32)->Data{
    var data=Data{}
'''+selected+'''
    return data
}
fn statuses()->List<String>{return '''+names+'''}
pub fn main(){
    let format=ChunkFormat{}
    let names=statuses()
    for target in [7u32,8u32] {
        for initial in [6u32,7u32] {
            if initial>=target {continue}
            for latest in [6u32,7u32] {
                if latest<initial {continue}
                let p=FixtureParked{decorated:true,made:FixtureMade{below_zero:some(Retrogen{target_status:target})}}
                let data=transition(format,p,initial.max(latest))
                let has_marker=data.retrogen!=none
                println("{names[usize(initial)].copy()}|{names[usize(target)].copy()}|{names[usize(latest)].copy()}|{names[usize(data.status)].copy()}|{has_marker}|{format.has_features(target)}|{format.has_spawned(target)}")
            }
        }
    }
}
'''
(work/'src/marked_late_stage_fixture.calx').write_text(source)
PY
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
(cd "$work"; "$compiler" build src/marked_late_stage_fixture.calx -o fixture; ./fixture)
