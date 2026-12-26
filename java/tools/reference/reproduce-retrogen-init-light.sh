#!/usr/bin/env bash
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src,cache,tmp}
for f in storage/chunk registry/builtin server/chunk_jobs worldgen/generator; do
    git -C "$repo" show "$revision:src/$f.calx" > "$work/${f##*/}.calx"
done
python3 - "$work" <<'PY'
import re,sys
from pathlib import Path
p=Path(sys.argv[1]); storage=(p/'chunk.calx').read_text(); builtin=(p/'builtin.calx').read_text(); jobs=(p/'chunk_jobs.calx').read_text(); gen=(p/'generator.calx').read_text()
names=re.search(r'^        13 => (\[.*\]),$',builtin,re.M).group(1)
assert 'data.status = format.part_way_status(p.decorated).max(status)' in gen
assert 'if data.status < r.target_status {' in gen
assert 'if context.format.has_features(eff) {\n        return (Saved.Decorated(data), starts, old, refs)' in jobs
methods='\n'.join(re.search(r'^    pub fn '+n+r'\b.*?\n    \}',storage,re.M|re.S).group(0) for n in ['has_terrain','has_features','has_light','has_spawned','part_way_status','init_light_status'])
source='''module retrogen_init_fixture
pub struct ChunkFormat{
    terrain_status:u32=5u32,features_status:u32=6u32,init_status:u32=7u32,light_status:u32=8u32,spawn_status:u32=9u32
}
impl ChunkFormat{
'''+methods+'''
}
fn statuses()->List<String>{return '''+names+'''}
pub fn main(){
    let format=ChunkFormat{}
    let names=statuses()
    for eff in 5u32..11u32{
        for target in 9u32..11u32{
            let decorated=format.has_features(eff)
            let lit=format.has_light(eff)
            let status=format.part_way_status(decorated).max(eff)
            let retained=status<target
            println("{names[usize(eff)].copy()}|{names[usize(target)].copy()}|{format.has_terrain(eff)}|{decorated}|{lit}|{format.has_spawned(target)}|{status}|{retained}")
        }
    }
    assert(format.init_light_status()==7u32,"stock initialize_light status")
}
'''
(p/'src/retrogen_init_fixture.calx').write_text(source)
PY
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
(cd "$work"; "$compiler" build --jobs 1 src/retrogen_init_fixture.calx -o fixture; ./fixture)
