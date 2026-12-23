#!/usr/bin/env bash
# Build the local, offline comparison adapter from the exact Calcite and Calx sources.
set -euo pipefail
reference=()
if [[ ${1:-} == --reference && $# -ge 2 ]]; then
  reference=("$1" "$2")
  shift 2
fi
if [[ $# -ne 3 ]]; then
  echo "Usage: $0 [--reference baseline|faf2c24c|1644c95e|1478e4db|c431579e|6bfff64a|19e1adf0|c469ddf9|3184491e] /path/to/pinned/checkout /path/to/calx /path/to/output" >&2
  exit 2
fi
upstream=$(realpath "$1")
calx=$(realpath "$2")
binary=$(realpath -m "$3")
tool_dir=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
pins=$("${PYTHON:-python3}" "$tool_dir/reference_profiles.py" "${reference[@]}")
read -r commit expected_calx <<< "$pins"
check_source() {
  [[ $(git -C "$upstream" rev-parse HEAD) == "$commit" ]] || { echo "Calcite source revision differs" >&2; exit 2; }
  git -C "$upstream" diff --quiet HEAD -- || { echo "Pinned source contains tracked modifications" >&2; exit 2; }
}
check_source
required_calx=$(<"$upstream/.github/calx-min-commit")
[[ $required_calx == "$expected_calx" ]] || { echo "Pinned Calx compiler revision differs" >&2; exit 2; }
version=$("$calx" --version)
[[ $version == *"(${required_calx:0:12},"* ]] || { echo "Calx compiler revision differs: $version" >&2; exit 2; }
[[ -d "$(dirname "$binary")" ]] || { echo "Output directory does not exist" >&2; exit 2; }
# This builds only the stdin/stdout oracle adapter. It never starts or fetches Minecraft.
(cd "$upstream" && "$calx" build --release src/rig/adapter.calx -o "$binary")
check_source
"${PYTHON:-python3}" - "$commit" "$required_calx" "$version" "$binary" <<'PY'
import hashlib, json, pathlib, sys
_, commit, compiler, version, raw = sys.argv
file = pathlib.Path(raw)
out = dict(source_commit=commit, calx_commit=compiler, calx_version=version,
           target="src/rig/adapter.calx", release=True, binary_sha256=hashlib.sha256(file.read_bytes()).hexdigest())
file.with_name(file.name + ".json").write_text(json.dumps(out, indent=2, sort_keys=True) + "\n")
print(file.with_name(file.name + ".json"))
PY
