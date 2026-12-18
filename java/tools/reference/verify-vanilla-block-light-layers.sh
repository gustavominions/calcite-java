#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/../.."
if [[ $# -ne 2 ]]; then
  echo 'Usage: verify-vanilla-block-light-layers.sh /path/to/26.4.1/server.jar /path/to/java25' >&2
  exit 2
fi
bundle=$(realpath "$1")
vanilla_java=$(realpath "$2")
javac=javac
if [[ -n "${JAVA_HOME:-}" ]]; then javac="$JAVA_HOME/bin/javac"; fi
printf '%s  %s\n' 20079a472e74225dc17f924ae69eb7710b372f58 "$bundle" | sha1sum -c -
work=$(mktemp -d)
trap 'rm -rf -- "$work"' EXIT
export CALCITE_BUILD_DIR="$work/build"
./build.sh build
mkdir -p "$work/vanilla/libs" "$work/compare"
python3 - "$bundle" "$work/vanilla" <<'PY'
from pathlib import Path
import sys
from zipfile import ZipFile
root = Path(sys.argv[2])
with ZipFile(sys.argv[1]) as z:
    (root / 'server.jar').write_bytes(z.read('META-INF/versions/26.4.1/server-26.4.1.jar'))
    for entry in z.namelist():
        if entry.startswith('META-INF/libraries/') and entry.endswith('.jar'):
            (root / 'libs' / entry.rsplit('/', 1)[-1]).write_bytes(z.read(entry))
PY
"$javac" --release 21 -cp "$work/build/classes" -d "$work/compare" src/test/java/calcite/world/BlockLightLayerStoreTest.java
test_resources="$(pwd)/src/test/resources"
cd "$work"
"$vanilla_java" -XX:-UsePerfData -cp "$work/compare:$test_resources:$work/build/classes:$work/vanilla/server.jar:$work/vanilla/libs/*" calcite.world.BlockLightLayerStoreTest --official
