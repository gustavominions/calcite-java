#!/usr/bin/env bash
# usage: bash reproduce-world-build-record.sh <calcite checkout> <calx executable>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp}
extract(){ git -C "$repo" show "$revision:$1" | sed -n "$2"; }
{
cat <<'CALX'
module build_fixture
import std.fs.{make_dir_all, metadata, read_text, write_text}
import std.path
import std.time.{Timestamp}
CALX
extract src/server/build_info.calx '/^pub fn tag_version(/,/^}$/p; /^pub fn build_name(/,/^}$/p'
echo 'pub enum Locale { En, Zh, Ja, Es, Pt, Nb, Sv }'
extract src/server/i18n.calx '/^pub fn log_world_newer_build(/,/^}$/p'
extract src/server/updater.calx '/^fn compare_tags(/,/^}$/p; /^pub fn is_ahead(/,/^}$/p; /^fn is_ascii_digit(/,/^}$/p; /^fn is_all_digits(/,/^}$/p; /^fn is_dated_suffix(/,/^}$/p; /^fn is_mc_version(/,/^}$/p; /^pub fn valid_release_tag(/,/^}$/p; /^pub fn compare_mc_versions(/,/^}$/p'
extract src/server/build_record.calx '/^pub const WORLD_FILE:/p; /^const LONGEST:/p; /^pub fn note_in(/,/^}$/p; /^fn small(/,/^}$/p; /^fn keep(/,/^}$/p'
cat <<'CALX'
pub fn main(){
    let current=String("nightly-2026-12-25")
    let base=String("2026-12-25T12:00:00Z")
    var i=0
    for old in [
        "", "v1.0.0\n", "v1.0.0\n2026-12-26T12:00:00Z\n",
        "nightly-2026-12-24\n2026-12-24T00:00:00Z\n",
        "nightly-2026-12-26\n2026-12-26T00:00:00Z\n",
        "nightly-2026-12-25\n2026-12-26T12:00:00Z\n",
        "nightly-2026-12-26\nsoon\n", "not-a-tag\n2026-12-26T00:00:00Z\n",
        "v1.0.0\n\n", "v1.0.0\n2026-12-26T00:00:00Z\n\n",
        "v1.0.0\r\n2026-12-26T00:00:00Z\r\n",
        "v1.0.0\r2026-12-26T00:00:00Z",
        "nightly\n2026-12-25T12:00:00.0009Z\n",
        "nightly\n2026-12-25T12:00:00,001Z\n",
        "nightly\n2026-12-25T13:00:00+01:00\n",
        "nightly\n2026-12-25 13:01+0100\n",
        "nightly\n2026-12-25T13+01\n",
        "nightly\n2026-12-26Z\n",
        "nightly\n2026-12-25t13:00:00z\n",
        "nightly\n2026-12-25T13:00:00+23:59\n",
        "nightly\n2026-12-25T24:00:00Z\n",
        "nightly-26.4.1\n2026-12-26T00:00:00Z\n",
        "26.4.1-2026-12-26.1\n2026-12-26T00:00:00Z\n"
    ]{
        let dir="world-{i}";let file=path.join(dir.copy(),WORLD_FILE)
        if not old.is_empty(){make_dir_all(path.join(dir.copy(),"data/calcite"))!;write_text(file.copy(),String(old))!}
        let result=note_in(dir,current.copy(),base.copy())
        let ok(saved)=read_text(file) else panic("missing record")
        if saved != some("{current}\n{base}\n"){panic("wrong record")}
        println("{i}:{result ?? String("-")}")
        i+=1
    }
    for (a,base_a,b,base_b) in [
        ("v1.0.10","soon","v1.0.9","later"),
        ("v1.0.1","2026-12-24T00:00:00Z","v1.1.0","2026-12-23T00:00:00Z"),
        ("v1.0.0","2026-12-25T00:00:00Z","v1.0.0","2026-12-24T00:00:00Z"),
        ("nightly","soon","v1.0.0",""),
        ("v1.0.0","2026-12-26T00:00:00Z","nightly","2026-12-25T00:00:00Z")
    ]{
        println("ahead:{is_ahead(String(a),String(base_a),String(b),String(base_b))}")
    }
    for t in ["v1.0.0","v00.1.0","v9.9999.0","v9.10000.0","nightly","nightly-2026-13-99","nightly-26.4.1",
              "nightly-26","26.4.1-2026-12-26.001","26.4-2026-12-26.","26.4.1-2026-12-26/","../v1.0.0"]{
        println("tag:{t}:{valid_release_tag(String(t))}")
    }
    println(log_world_newer_build(Locale.En,build_name(String("v1.0.0")),build_name(String("v0.1.0"))))
}
CALX
} > "$work/build_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 build_fixture.calx -o fixture
./fixture
