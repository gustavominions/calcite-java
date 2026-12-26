#!/usr/bin/env bash
# usage: bash reproduce-tick-suggestions.sh <native checkout> <calx compiler>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
git -C "$repo" archive "$revision" src/java/text.calx | tar -x -C "$work"
extract(){ git -C "$repo" show "$revision:$1" | sed -n "$2"; }
{
cat <<'CALX'
module tick_fixture
import java.text.{string_hash}
pub struct Component {marker:String}
impl Component{
    pub fn translatable(key:String,_args:List<Component>)->Component{return Component{marker:key.copy()}}
    pub fn literal(text:String)->Component{return Component{marker:text.copy()}}
}
pub struct SyntaxError{message:Component,input:String,cursor:usize}
pub struct Suggestion {start:usize,end:usize,text:String,tooltip:Component?,number:i32?=none}
pub struct Suggestions {start:usize,end:usize,list:List<Suggestion>}
pub struct Builder {units:List<char>,start:usize,list:List<Suggestion>}
CALX
extract src/nbt/snbt.calx '/^pub fn units_of(/,/^}$/p; /^pub fn from_units(/,/^}$/p'
extract src/command/reader.calx '/^pub struct Reader {/,/^}$/p; /^pub fn is_number_unit(/,/^}$/p; /^pub fn java_float(/,/^}$/p; /^fn java_decimal(/,/^}$/p'
echo 'impl Reader {'
extract src/command/reader.calx '/^    pub fn new(/,/^    }$/p; /^    pub fn can_read(/,/^    }$/p; /^    pub fn peek(/,/^    }$/p; /^    pub fn error_here(/,/^    }$/p; /^    pub fn read_float(/,/^    }$/p; /^    fn number(/,/^    }$/p'
echo '}'
extract src/command/dispatcher.calx '/^fn matches_part(/,/^}$/p; /^pub fn create(/,/^}$/p; /^pub fn merge(/,/^}$/p; /^fn same_suggestion(/,/^}$/p; /^fn as_hash_set(/,/^}$/p; /^fn suggestion_hash(/,/^}$/p; /^fn compare_shown(/,/^}$/p'
echo 'fn tooltip_hash(t:Component?)->i32{if t!=none{panic("unexpected tooltip")};return 0}'
echo 'impl Builder {'
extract src/command/dispatcher.calx '/^    pub fn new(input: String, start: usize)/,/^    }$/p; /^    pub fn remaining(/,/^    }$/p; /^    pub fn suggest(mut self, text: own String, tooltip: own Component?)/,/^    }$/p; /^    pub fn suggest_matching(/,/^    }$/p; /^    pub fn from(/,/^    }$/p; /^    pub fn add(mut self, other: Builder)/,/^    }$/p'
echo '}'
extract src/command/dispatcher.calx '/^fn suggest_time(/,/^}$/p'
echo 'fn custom(path:str,b:mut Builder) {'
extract src/server/network.calx '/^        if path == "tick rate rate"/,/^        }$/p; /^        if path == "tick step time"/,/^        }$/p; /^        if path == "tick sprint time"/,/^        }$/p'
cat <<'CALX'
}
fn literal(command:String,start:usize,name:str)->Suggestions{
    var b=Builder.new(command.copy(),start)
    if String(name).starts_with(b.remaining().to_lower_root()){b.suggest(String(name),none)}
    return create(command,b.list.copy())
}
fn emit(prefix:str,typed:str,kind:i32){
    let input="{prefix}{typed}"
    let start=units_of(String(prefix)).len()
    var parts=List<Suggestions>()
    if kind==0{
        for name in ["query","rate","step","sprint","unfreeze","freeze"]{parts.push(literal(input.copy(),start,name))}
    }else{
        var b=Builder.new(input.copy(),start)
        if kind==1{custom("tick rate rate",mut b)}
        else{
            parts.push(literal(input.copy(),start,"stop"))
            suggest_time(mut b)
            custom(if kind==2{"tick step time"}else{"tick sprint time"},mut b)
        }
        parts.push(create(input.copy(),b.list.copy()))
    }
    let answer=merge(input,parts)
    println("{answer.start}|{answer.end}|{answer.list.map(|r|r.text.copy()).join(",")}")
}
pub fn main(){
    for typed in ["","f","un","Q","rate","s","nonexistent"]{emit("/tick ",typed,0)}
    for typed in ["","2","20","1","2.","200","x"]{emit("/tick rate ",typed,1)}
    for typed in ["","1","1t","1s","2","2.","2s","s","st","S","stop","-1","-.5","0.15","0.15s","1e","1.2.3",".5","5.","1-2","-","."]{emit("/tick step ",typed,2)}
    for typed in ["","60","6","1","3","2","60s","1d","5","s","0.1","-1","1e","1..","3d","3D"]{emit("/tick sprint ",typed,3)}
    emit("/execute run tick sprint ","3",3)
    emit("/execute run tick step ","20",2)
    emit("/execute as \"あ\" run tick step ","1",2)
}
CALX
} > "$work/src/tick_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/tick_fixture.calx -o fixture
./fixture
