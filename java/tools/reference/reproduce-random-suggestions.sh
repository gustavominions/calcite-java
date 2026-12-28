#!/usr/bin/env bash
# usage: bash reproduce-random-suggestions.sh <native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src/java}
cp "$repo/src/java/text.calx" "$work/src/java/text.calx"
extract(){ sed -n "$2" "$repo/$1"; }
{
cat <<'CALX'
module random_fixture
import java.text.{string_hash}
pub struct Component {marker:String}
pub struct Suggestion {start:usize,end:usize,text:String,tooltip:Component?,number:i32?=none}
pub struct Suggestions {start:usize,end:usize,list:List<Suggestion>}
pub struct Builder {units:List<char>,start:usize,list:List<Suggestion>}
CALX
extract src/nbt/snbt.calx '/^pub fn units_of(/,/^}$/p; /^pub fn from_units(/,/^}$/p'
extract src/command/dispatcher.calx '/^fn matches_part(/,/^}$/p; /^pub fn create(/,/^}$/p; /^pub fn merge(/,/^}$/p; /^fn same_suggestion(/,/^}$/p; /^fn as_hash_set(/,/^}$/p; /^fn suggestion_hash(/,/^}$/p; /^fn compare_shown(/,/^}$/p'
echo 'fn tooltip_hash(t:Component?)->i32{if t!=none{panic("unexpected tooltip")};return 0}'
echo 'impl Builder {'
extract src/command/dispatcher.calx '/^    pub fn new(input: String, start: usize)/,/^    }$/p; /^    pub fn remaining(/,/^    }$/p; /^    pub fn suggest(mut self, text: own String, tooltip: own Component?)/,/^    }$/p; /^    pub fn suggest_matching(/,/^    }$/p'
echo '}'
cat <<'CALX'
fn emit(prefix:str, typed:str, reset:bool, bools:bool) {
    let input="{prefix}{typed}"
    let start=units_of(String(prefix)).len()
    var parts=List<Suggestions>()
    var b=Builder.new(input.copy(),start)
    if bools{
        // Dispatcher ArgType.Bool branch.
        for word in ["true","false"]{
            if String(word).starts_with(b.remaining().to_lower_root()){b.suggest(String(word),none)}
        }
    }else{
        // Network custom_suggestions random branch: names already kept by level.
        b.suggest_matching([String("fixture:alpha"),String("fixture:beta_data"),String("minecraft:quest"),
            String("other:branch/path"),String("mod.extra:sub_name")])
    }
    parts.push(create(input.copy(),b.list.copy()))
    if reset{
        var star=Builder.new(input.copy(),start)
        if String("*").starts_with(star.remaining().to_lower_root()){star.suggest(String("*"),none)}
        parts.push(create(input.copy(),star.list.copy()))
    }
    let found=merge(input.copy(),parts)
    println("{input}\t{found.start}\t{found.end}\t{found.list.map(|r|r.text.copy()).join("|")}")
}
pub fn main() {
    for prefix in ["/random value 1..3 ","/random roll ..5 ","/random reset ","/execute as \"あ\" run random reset "] {
        for typed in ["","A","alpha","fixture","fixture:a","DATA","path","quest","minecraft:q","EXTRA","NAME","unknown","fixture:alpha","*"] {
            emit(prefix,typed,String(prefix).ends_with("random reset "),false)
        }
    }
    for prefix in ["/random reset * 5 ","/random reset fixture:alpha -5 false ","/execute run random reset fixture:alpha 6 ","/random reset * 4 true "] {
        for typed in ["","t","F","true","false","FALSE","x"] {emit(prefix,typed,false,true)}
    }
}
CALX
} > "$work/src/random_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build src/random_fixture.calx -o fixture
./fixture
