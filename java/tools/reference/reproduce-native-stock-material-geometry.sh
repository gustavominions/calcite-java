#!/usr/bin/env bash
# usage: bash reproduce-native-stock-material-geometry.sh <native checkout> <calx compiler> <stock server jar>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2"); bundle=$(realpath "$3")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
test "$(git -C "$repo" rev-parse HEAD)" = "$revision"
here=$(cd "$(dirname "$0")" && pwd)
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src,cache,tmp,oracle/jars}
for p in "$repo"/src/*; do ln -s "$p" "$work/src/$(basename "$p")"; done
for p in calx.toml assets bench; do ln -s "$repo/$p" "$work/$p"; done
ln -s "$bundle" "$work/oracle/jars/server-26.4.1.jar"
cp "$here/native-stock-material-geometry-fixture.calx" "$work/src/native_stock_material_geometry_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build src/native_stock_material_geometry_fixture.calx -o fixture >&2
python3 - "$here/../../src/test/resources/native-stock-material-geometry/cases.json" <<'PYTHON' | ./fixture
import json
import sys
with open(sys.argv[1], encoding="utf-8") as stream:
    for case in json.load(stream):
        body = json.dumps(case, separators=(",", ":")).encode()
        sys.stdout.buffer.write(len(body).to_bytes(4, "big") + body)
PYTHON
