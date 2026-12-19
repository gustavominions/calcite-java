#!/usr/bin/env bash
# usage: reproduce-rescue-plan.sh <pinned calcite source checkout> <pinned calx compiler>
set -euo pipefail
source_repo=$(realpath "$1")
compiler=$(realpath "$2")
here=$(cd "$(dirname "$0")" && pwd)
work=$(mktemp -d)
trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src,cache,tmp}
revision=2246d8100a78d9ab7784a3907e5d95fb0e051c80
git -C "$source_repo" archive "$revision" src/nbt src/json src/java src/hash | tar -x -C "$work"
extract() { git -C "$source_repo" show "$revision:$1" | sed -n "$2"; }
{
  cat <<'IMPORTS'
module rescue_plan_fixture
import std.bytes.{hex, u16_le, u32_le, u64_le}
import std.hash.{sha256}
import std.lz4.{compress_into as lz4_compress}
import std.zlib.{Format, compress, compress_into as zlib_compress}
import nbt.tag.{Tag}
import java.uuid.{Uuid}

pub struct ChunkPos { x: i32, z: i32 }
IMPORTS
  extract src/protocol/ids.calx '13p'
  extract src/storage/rescue.calx '135p;137,622p;631,632p;634p;640p;643,644p;651,652p;655,657p;705,758p;816,852p;978,1290p;1560,1604p'
  git -C "$source_repo" show "$revision:src/plugin/storage.calx" | sed -n '36s/pub const FOLDER/const PLUGIN_FOLDER/p'
  extract src/storage/world.calx '367,373p'
  extract src/storage/region.calx '36,85p;109,136p'
  extract src/storage/regions.calx '90,97p'
  extract src/test/rescue.calx '23,24p;38,54p;466,476p'
  cat "$here/rescue_plan_rows.calx.inc"
} > "$work/src/rescue_plan_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build src/rescue_plan_fixture.calx -o fixture
./fixture
