#!/usr/bin/env bash
# usage: bash reproduce-stock-redstone-ore-tick.sh <native checkout> <compiler> [--owners]
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src,cache,tmp}
for file in world/random_ticks world/block_facts registry/builtin; do
    git -C "$repo" show "$revision:src/$file.calx" > "$work/${file##*/}.calx"
done
python3 - "$work" "${3:-}" <<'PY'
import re,sys
from pathlib import Path
p=Path(sys.argv[1]);s=(p/'random_ticks.calx').read_text();f=(p/'block_facts.calx').read_text();b=(p/'builtin.calx').read_text()
if sys.argv[2]=='--owners':
    def helper(name,txt):return re.search(r'^(?:pub )?fn '+name+r'\b.*?\n\}',txt,re.M|re.S).group()
    names=re.search(r'^        5 => (\[.*\]),$',b,re.M).group(1)
    source='module ore_fixture\n'+'\n'.join(helper(n,f) for n in ['class_names','random_tick_classes'])
    source+='\nfn blocks()->List<String>{return '+names+'}\n'
    source+='''
pub fn main(){
    let names=class_names()
    let entries=blocks()
    let classes=random_tick_classes()
    for i in 0..entries.len(){
        let a=names[usize(classes[i])].copy()
        if a=="RedStoneOreBlock"{println("minecraft:{entries[i]}")}
    }
}
'''
else:
    branch=re.search(r'^        \} else if kind == REDSTONE_ORE \{(.*?)\n        \} else if kind == NYLIUM',s,re.M|re.S).group(1)
    flag=re.search(r'^            if k == REDSTONE_ORE and facts.get_bool\(s, "lit"\) \{.*?\n            \}',s,re.M|re.S).group()
    source='''module ore_fixture
const REDSTONE_ORE:u8=22u8
const RT_LIT_REDSTONE:u8=16u8
const UPDATE_ALL:i32=3
pub struct Facts{ore:u8=REDSTONE_ORE}
impl Facts{
    pub fn get_bool(self,state:u32,name:str)->bool{return self.ore==REDSTONE_ORE and name=="lit" and state%2u32==1u32}
    pub fn with_bool(self,state:u32,name:String,value:bool)->u32 ! String{
        if self.ore!=REDSTONE_ORE or name!="lit" or value{panic("unexpected mutation")}
        return state-1u32
    }
}
pub struct Level{state:u32=0u32,flags:i32=0,edits:i32=0}
impl Level{
    pub fn set_block(mut self,x:i32,y:i32,z:i32,state:u32,flags:i32)->bool{
        if x!=0 or y!=0 or z!=0{panic("unexpected position")}
        self.state=state
        self.flags=flags
        self.edits+=1
        return true
    }
}
pub struct RandomTicks{fast_flags:List<u8>}
impl RandomTicks{
    pub fn tick(self,f:Facts,level:mut Level,state:u32,x:i32,y:i32,z:i32) ! String{
'''+branch+'''
    }
}
pub fn main() ! String{
    let facts=Facts{}
    var fast_flags:List<u8>=[]
    for s in 0u32..4u32{
        let k=REDSTONE_ORE
        var fl=0u8
'''+flag+'''
        fast_flags.push(fl)
    }
    let ticks=RandomTicks{fast_flags:fast_flags}
    for s in 0u32..4u32{
        var level=Level{state:s}
        try ticks.tick(facts,mut level,s,0,0,0)
        println("{s}|{level.state}|{level.flags}|{level.edits}")
    }
}
'''
(p/'src/ore_fixture.calx').write_text(source)
PY
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/ore_fixture.calx -o fixture >&2
if [[ ${3:-} == --owners ]]; then LC_ALL=C ./fixture | sort; else ./fixture; fi
