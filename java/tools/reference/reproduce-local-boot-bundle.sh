#!/usr/bin/env bash
# usage: bash reproduce-local-boot-bundle.sh <native checkout> <calx compiler> <pinned local server jar>
# No client retrieval, remote access or server startup. Uses the actual native rig parser.
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2"); jar=$(realpath "$3")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp}
extract(){ git -C "$repo" show "$revision:$1" | sed -n "$2"; }
{
cat <<'CALX'
module local_archive
import std.env.{args}
import std.fs.{read}
import std.hash.{sha1, sha256}
import std.zip.{Zip}
CALX
extract src/pack/pin.calx '/^pub fn jar_version()/,/^}$/p; /^pub fn jar_sha1()/,/^}$/p; /^pub const JAR_SIZE:/p'
extract src/pack/vanilla.calx '/^pub fn vanilla_jar(/,/^}$/p; /^fn pieces(/,/^}$/p; /^fn hex(/,/^}$/p'
cat <<'CALX'
pub fn main(){
    let a=args()
    let zip=vanilla_jar(a[0].copy())!
    var files=List<String>()
    for i in 0..zip.len(){
        let name=zip.name(i)
        if name.ends_with("/") {continue}
        if not(name.starts_with("data/") or name=="assets/minecraft/lang/en_us.json" or name=="assets/minecraft/lang/deprecated.json"){continue}
        let bytes=zip.read(i)!
        files.push("{name}\t{bytes.len()}\t{hex(sha256(bytes))}")
    }
    files.sort()
    for line in files {println(line)}
}
CALX
} > "$work/local_archive.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 local_archive.calx -o fixture
./fixture "$jar"
