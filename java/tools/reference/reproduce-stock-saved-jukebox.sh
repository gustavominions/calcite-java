#!/usr/bin/env bash
# usage: bash reproduce-stock-saved-jukebox.sh <native checkout> <calx compiler> <verified local stock bundle>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2"); bundle=$(realpath "$3")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
extract(){ git -C "$repo" show "$revision:$1" | sed -n "$2"; }
{
echo 'module jukebox_clock_fixture'
extract src/registry/songs.calx '/^pub struct JukeboxSong {/,/^}$/p'
echo 'impl JukeboxSong {'
extract src/registry/songs.calx '/^    pub fn ticks(/,/^    }$/p; /^    pub fn finished(/,/^    }$/p; /^    pub fn playing(/,/^    }$/p'
echo '}'
extract src/world/block_entity_ticks.calx '/^const JUKEBOX_TICKER:/p'
cat <<'CALX'
pub struct Facts{}
pub struct EventSource{}
pub enum Tag{ Long(i64) }
pub struct Level{
    song:JukeboxSong
    elapsed:i64
    draws:i32=0
    trace:List<String>=List<String>()
}
impl Level{
    pub fn next_int_below(mut self,bound:i32)->i32{
        if bound!=4{panic("unexpected native color bound")}
        self.draws+=1
        return 3
    }
    pub fn send_particles(mut self,particle:str,x:f64,y:f64,z:f64,count:i32,dx:f64,dy:f64,dz:f64,speed:f64){
        if particle!="note" or count!=0 or x!=0.5 or y!=f64(1.2f32) or z!=0.5 or dx!=0.125 or dy!=0.0 or dz!=0.0 or speed!=1.0{panic("unexpected note particle")}
        self.trace.push(String("note"))
    }
    pub fn keep_block_entity_value(mut self,_x:i32,_y:i32,_z:i32,key:str,value:Tag){
        if key!="ticks_since_song_started"{panic("not jukebox clock")}
        let Tag.Long(elapsed)=value
        self.elapsed=elapsed
        self.trace.push(String("advance"))
    }
}
fn tags_at(l:Level,_x:i32,_y:i32,_z:i32)->i64{return l.elapsed}
fn playing_song(l:Level,elapsed:i64)->(JukeboxSong,i64)?{
    return if l.song.playing(elapsed){some((l.song,elapsed))}else{none}
}
fn stop_song(_f:Facts,l:mut Level,_state:u32,_x:i32,_y:i32,_z:i32) ! String{
    l.trace.push(String("stop"))
    l.elapsed=-1
}
fn post(_f:Facts,l:mut Level,event:String,x:f64,y:f64,z:f64,_source:EventSource,state:u32?) ! String{
    if event!="minecraft:jukebox_play" or x!=0.5 or y!=0.5 or z!=0.5 or state!=some(1u32){panic("unexpected metadata event")}
    l.trace.push(String("post"))
}
fn jukebox_should_loop(_f:Facts,_l:Level,_tags:i64,_x:i32,_y:i32,_z:i32)->bool ! String{return false}
fn try_advance_playlist(_f:Facts,_l:mut Level,_state:u32,_x:i32,_y:i32,_z:i32,_loop:bool) ! String{_l.trace.push(String("unsupported"));panic("playlist outside fixture")}
fn tick(f:Facts,level:mut Level,state:u32,x:i32,y:i32,z:i32,ticker:i32) ! String{
CALX
# Actual native ticker branch, with a named metadata/trace-only seam.
extract src/world/block_entity_ticks.calx '/^    if ticker == JUKEBOX_TICKER {/,/^    }$/p'
cat <<'CALX'
}
pub fn main() ! String{
    let facts=Facts{}
CALX
# Read only verified local registry JSON metadata. No recording or audio files.
python - "$bundle" <<'PY'
import hashlib,io,json,sys,zipfile
with open(sys.argv[1],"rb") as f:
    assert hashlib.file_digest(f,"sha256").hexdigest()=="ca9ff6a1b27e603d4abb3660eb00884019675471f8cfe99a4f4659d2c79ffa96"
    f.seek(0)
    with zipfile.ZipFile(f) as outer:
        data=outer.read("META-INF/versions/26.4.1/server-26.4.1.jar")
assert hashlib.sha256(data).hexdigest()=="806f583879ef42ce53b9f2bc27d4af5334168e1d1a6ce39112cfa5c9421aca5f"
rows=[]
with zipfile.ZipFile(io.BytesIO(data)) as inner:
    for entry in sorted(inner.namelist()):
        if entry.startswith("data/minecraft/jukebox_song/") and entry.endswith(".json"):
            name="minecraft:"+entry.rsplit("/",1)[-1][:-5]
            metadata=json.loads(inner.read(entry))
            rows.append('("%s",%sf32,%s)'%(name,repr(float(metadata["length_in_seconds"])),metadata["comparator_output"]))
assert len(rows)==23
print("    let songs=["+",".join(rows)+"]")
PY
cat <<'CALX'
    for (name,length,out) in songs{
        let song=JukeboxSong{id:0,length:length,output:out}
        let end=i64(song.ticks())+20
        println("M|{name}|{song.ticks()}|{song.output}")
        for elapsed in [0i64,19,20,end-1,end,end+1]{
            var l=Level{song:song,elapsed:elapsed}
            try tick(facts,mut l,1u32,0,0,0,JUKEBOX_TICKER)
            let trace=l.trace.join(",")
            let action=match trace{
                ""=>String("IDLE"),
                "stop"=>String("STOP"),
                "post,note,advance"=>String("NOTE"),
                "advance"=>String("ADVANCE"),
                _=>panic("unexpected native control trace"),
            }
            if action=="NOTE"{
                if l.draws!=1 or l.elapsed!=elapsed+1{panic("unexpected color/clock")}
            }else if l.draws!=0{panic("unexpected native draw")}
            println("T|{name}|{elapsed}|{if song.playing(elapsed){1}else{0}}|{if song.finished(elapsed){1}else{0}}|{action}")
        }
    }
}
CALX
} > "$work/src/jukebox_clock_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/jukebox_clock_fixture.calx -o fixture
./fixture
