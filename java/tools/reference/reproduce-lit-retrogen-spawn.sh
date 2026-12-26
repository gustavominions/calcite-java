#!/usr/bin/env bash
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src,cache,tmp}
git -C "$repo" show "$revision:src/server/chunk_jobs.calx" > "$work/jobs.calx"
python3 - "$work" <<'PY'
import re,sys
from pathlib import Path
p=Path(sys.argv[1]); jobs=(p/'jobs.calx').read_text()
assert 'let retrogen = lit_only and not biomes_upgraded and data.retrogen != none' in jobs
assert 'unspawned: lit_only and not context.format.has_spawned(eff_status), upgrade: upgrade_left, upgrading: retrogen' in jobs
helper=re.search(r'^pub fn lit_as_saved\b.*?\n\}',jobs,re.M|re.S).group()
source='''module lit_retrogen_fixture
pub struct SavedChunk{spawn_due:bool=false,legacy:bool=false,unspawned:bool=false,upgrading:bool=false}
pub enum Loaded{Generate,Saved(SavedChunk),Lit(SavedChunk)}
'''+helper+'''
pub fn main(){
    for unspawned in [false,true]{
        for upgrading in [false,true]{
            for mobs in [false,true]{
                for legacy in [false,true]{
                    let output=lit_as_saved(Loaded.Lit(SavedChunk{unspawned:unspawned,upgrading:upgrading}),mobs,legacy)
                    let Loaded.Saved(saved)=output else panic("lit body not admitted")
                    println("{unspawned}|{upgrading}|{mobs}|{legacy}|{saved.spawn_due}|{saved.legacy}")
                }
            }
        }
    }
}
'''
(p/'src/lit_retrogen_fixture.calx').write_text(source)
PY
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
(cd "$work"; "$compiler" build --jobs 1 src/lit_retrogen_fixture.calx -o fixture; ./fixture)
