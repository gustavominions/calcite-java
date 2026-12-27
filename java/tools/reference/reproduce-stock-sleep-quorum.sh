#!/usr/bin/env bash
# Usage: bash reproduce-stock-sleep-quorum.sh <native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
rev=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
if ! git -C "$repo" cat-file -e "$rev^{commit}" 2>/dev/null; then rev=HEAD; fi
[[ "$(git -C "$repo" rev-parse "$rev:src/server/play.calx")" == b96ee7863db75beb9733f1ac59415a30ba4bd5ee ]]
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
{
  echo 'module sleep_quorum_fixture'
  echo 'pub struct Level { active_players: i32 }'
  echo 'impl Level {'
  git -C "$repo" show "$rev:src/server/play.calx" | sed -n '/^    pub fn sleepers_needed(/,/^    }/p'
  echo '}'
  cat <<'CALX'
pub fn main() {
    for active in [0,1,2,3,4,5,7,8,27,31,32,63,64,127,128,255,256,511,512,1024] {
        let level = Level { active_players: active }
        for percent in [0,1,2,33,34,49,50,51,66,67,99,100,101,150,1000,16777215,16777216,16777217,1000000000,2147483647] {
            println("{active}|{percent}|{level.sleepers_needed(percent)}")
        }
    }
}
CALX
} > "$work/src/sleep_quorum_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp" CALX_JOBS=1
"$compiler" build src/sleep_quorum_fixture.calx -o fixture >&2
./fixture
