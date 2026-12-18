#!/usr/bin/env bash
# Build the local, offline comparison adapter from the exact Calcite and Calx sources.
set -euo pipefail
if [[ $# -ne 3 ]]; then
  echo "Usage: $0 /path/to/pinned/checkout /path/to/calx /path/to/output" >&2
  exit 2
fi
upstream=$(realpath "$1")
calx=$(realpath "$2")
binary=$(realpath -m "$3")
commit=2246d8100a78d9ab7784a3907e5d95fb0e051c80
[[ $(git -C "$upstream" rev-parse HEAD) == "$commit" ]] || { echo "Calcite source revision differs" >&2; exit 2; }
git -C "$upstream" diff --quiet HEAD -- || { echo "Pinned source contains tracked modifications" >&2; exit 2; }
required_calx=$(<"$upstream/.github/calx-min-commit")
[[ $required_calx == 34c6db6258fa2dc92ddef2946e2702d3eb702c76 ]]
version=$("$calx" --version)
[[ $version == *"(${required_calx:0:12},"* ]] || { echo "Calx compiler revision differs: $version" >&2; exit 2; }
[[ -d "$(dirname "$binary")" ]] || { echo "Output directory does not exist" >&2; exit 2; }
# This builds only the stdin/stdout oracle adapter. It never starts or fetches Minecraft.
(cd "$upstream" && "$calx" build --release src/rig/adapter.calx -o "$binary")
"${PYTHON:-python3}" - "$commit" "$required_calx" "$version" "$binary" <<'PY'
import hashlib, json, pathlib, sys
_, commit, compiler, version, raw = sys.argv
file = pathlib.Path(raw)
out = dict(source_commit=commit, calx_commit=compiler, calx_version=version,
           target="src/rig/adapter.calx", release=True, binary_sha256=hashlib.sha256(file.read_bytes()).hexdigest())
file.with_name(file.name + ".json").write_text(json.dumps(out, indent=2, sort_keys=True) + "\n")
print(file.with_name(file.name + ".json"))
PY
