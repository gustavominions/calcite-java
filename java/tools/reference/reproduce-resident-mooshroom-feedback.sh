#!/usr/bin/env bash
# usage: bash reproduce-resident-mooshroom-feedback.sh <calcite checkout> <calx executable>
set -euo pipefail
repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{src,cache,tmp}
extract(){ git -C "$repo" show "$revision:src/$1.calx" | sed -n "$2"; }
# Verify stock default source and the level's volume-dependent receipt radius.
extract world/body '/pub sound_source: i32 = 6/p' | grep -F 'pub sound_source: i32 = 6' >/dev/null
extract server/network '/^    fn heard_packet(mut self, h: Heard)/,/^    }$/p' |
    grep -F 'else if s.volume > 1.0f32 { 16.0 * f64(s.volume) } else { 16.0 }' >/dev/null
{
cat <<'CALX'
module mooshroom_feedback_fixture
const MOOSHROOM:i32=1
const INTERACT_SUCCESS:i32=1
struct Stew {effect:String,ticks:i32}
struct Kept {stew:Stew?=none}
impl Kept {
    fn contains(self,key:str)->bool{return key=="stew_effects" and self.stew!=none}
    fn insert(mut self,key:String,effects:Stew){if key!="stew_effects"{panic("unexpected kept key")};self.stew=some(effects.copy())}
    fn remove(mut self,key:str)->Stew?{if key!="stew_effects"{panic("unexpected kept key")};return self.stew.take()}
}
struct Body {x:f64=8.25,y:f64=64.125,z:f64=8.75,height:f32=1.4f32,sound_source:i32=6}
struct EntitySound {sound:String,x:f64,y:f64,z:f64,volume:f32,pitch:f32,source:i32}
struct Living {body:Body,alive_flag:bool,silent_flag:bool}
impl Living {
    fn alive(self)->bool{return self.alive_flag}
    fn silent(self)->bool{return self.silent_flag}
CALX
extract world/living '/^    pub fn play(self, sounds: mut List<EntitySound>,/,/^    }$/p'
cat <<'CALX'
}
struct Interaction {result:i32=0,used:bool=false,consumed_only:bool=false,
    burst:(String,i32,List<u8>)?=none,burst_at:(f64,f64,f64)=(0.0,0.0,0.0),
    sounds:List<EntitySound>=[],filled:String=String(),filled_effect:Stew?=none}
struct Mob {species:i32=MOOSHROOM,living:Living,young:bool,brown:bool,kept:Kept=Kept{}}
impl Mob {
    fn baby(self)->bool{return self.young}
    fn breed_variant(self)->i32{return if self.brown {1} else {0}}
    fn interact(mut self,item:String)->Interaction{
CALX
# Extract native ordinary MushroomCow interaction; the bowl map writes
# are represented by fixture result fields while native selection/clear
# and feedback code are retained. Do not activate the shearing route.
extract world/mob '/^        if self.species == MOOSHROOM and self.living.alive() and not self.baby() {$/,/^        }$/p' |
sed -e '/var stew = JavaHashMap<String, Tag>()/d' \
    -e '/stew.insert(String("count"), Tag.Int(1))/d' \
    -e 's/stew.insert(String("id"), Tag.Str(String("minecraft:suspicious_stew")))/out.filled=String("minecraft:suspicious_stew");out.filled_effect=some(effects)/' \
    -e '/var parts = JavaHashMap<String, Tag>()/d' \
    -e '/parts.insert(String("minecraft:suspicious_stew_effects"), effects)/d' \
    -e '/stew.insert(String("components"), Tag.Compound(parts))/d' \
    -e 's/stew.insert(String("id"), Tag.Str(String("minecraft:mushroom_stew")))/out.filled=String("minecraft:mushroom_stew")/' \
    -e '/out.filled = some((Tag.Compound(stew), false))/d' \
    -e '/if item == "minecraft:shears" {/,/^            }$/d'
cat <<'CALX'
        return Interaction{}
    }
}
CALX
# Pinned actual stock table; represent each native one-entry Tag.List
# as its exact id/duration pair for this fixture.
extract world/mob '/^fn stew_effects_of(item: String) -> Tag? {$/,/^    ]$/p' |
    sed '1c\fn stew_effects_of(item:String)->Stew?{'
cat <<'CALX'
    for (flower,effect,ticks) in flowers {
        if item==flower{return some(Stew{effect:String(effect),ticks:ticks})}
    }
    return none
}
struct LevelParticles {particle:String,x:f64,y:f64,z:f64,count:i32,dx:f32,dy:f32,dz:f32,speed:f32,speeds:(f32,f32,f32)?=none,randomization:i32,option:List<u8>?=none}
fn burst_packet(done:mut Interaction)->LevelParticles?{
    if let (particle,count,option)=done.burst.take(){
        let (px,py,pz)=done.burst_at
        let options:List<u8>?=if option.is_empty(){none}else{some(option)}
CALX
# Native interaction -> level particle receipt, unmodified parameters.
extract server/network '/self.levels\[d\].send_level_particles(LevelParticles { particle: particle, x: px, y: py, z: pz, count: count, dx: 0.5f32, dy: 0.0f32, dz: 0.5f32,/p' |
    sed -e 's/self.levels\[d\].send_level_particles(/return some(/'
cat <<'CALX'
    }
    return none
}
struct Viewer {x:f64,y:f64,z:f64,removed:bool=false}
fn reaches(viewer:Viewer,x:f64,y:f64,z:f64,range:f64,centered:bool)->bool{
    if centered and viewer.removed{return false}
CALX
extract server/network '/^    fn hear(mut self, con: mut Connection,/,/^    }$/p' |
    sed -n '/let (px, py, pz) = if centered/,/if dx \* dx + dy \* dy + dz \* dz < range \* range {/p' |
    sed -e 's/con.player/viewer/g' -e 's/if dx \* dx + dy \* dy + dz \* dz < range \* range {/return dx * dx + dy * dy + dz * dz < range * range/'
cat <<'CALX'
}
pub fn main(){
    let flowers:List<str>=["dandelion","golden_dandelion","torchflower","poppy","blue_orchid","allium","azure_bluet",
        "red_tulip","orange_tulip","white_tulip","pink_tulip","oxeye_daisy","cornflower","wither_rose","lily_of_the_valley",
        "open_eyeblossom","closed_eyeblossom","dandelion","dandelion","dandelion","dandelion","stone"]
    for scene in 0..flowers.len(){
        var mob=Mob{living:Living{body:Body{},alive_flag:scene!=20,silent_flag:scene==17},young:scene==19,brown:scene!=18}
        for phase in 0..4{
            let item=if phase<2 {"minecraft:{flowers[scene]}"}else{String("minecraft:bowl")}
            var got=mob.interact(item)
            var effect=String("-")
            var duration=0
            if let kept=mob.kept.stew{effect=kept.effect.copy();duration=kept.ticks}
            var filled_effect=String("-")
            var filled_duration=0
            if let eaten=got.filled_effect{filled_effect=eaten.effect.copy();filled_duration=eaten.ticks}
            println("action|{scene}|{phase}|{got.result}|{if got.used {1}else{0}}|{effect}|{duration}|{if got.filled.is_empty(){String("-")}else{got.filled.copy()}}|{filled_effect}|{filled_duration}")
            if let p=burst_packet(mut got){
                let (sx,sy,sz)=p.speeds ?? (p.speed,p.speed,p.speed)
                let option:List<u8>=p.option ?? List<u8>()
                let color=if option.len()==8{1}else{0}
                // Source exactly defines the white/full Effect options.
                if color==1 and option!=[255u8,255u8,255u8,255u8,63u8,128u8,0u8,0u8]{panic("unexpected spell option")}
                println("particle|{scene}|{phase}|{p.particle}|{p.count}|{color}|{p.x.to_bits()}|{p.y.to_bits()}|{p.z.to_bits()}|{p.dx.to_bits()}|{p.dy.to_bits()}|{p.dz.to_bits()}|{sx.to_bits()}|{sy.to_bits()}|{sz.to_bits()}|{p.randomization}")
            }
            for s in got.sounds{
                let range=if s.volume>1.0f32{16.0*f64(s.volume)}else{16.0}
                println("sound|{scene}|{phase}|{s.sound}|{s.source}|{s.x.to_bits()}|{s.y.to_bits()}|{s.z.to_bits()}|{s.volume.to_bits()}|{s.pitch.to_bits()}|{range.to_bits()}")
            }
        }
    }
    for case in 0..8{
        let body=Body{}
        let point=if case==0{Viewer{x:8.25,y:64.125,z:8.75}}else if case==1{Viewer{x:39.99,y:64.125,z:8.75}}
            else if case==2{Viewer{x:40.0,y:64.125,z:8.75}}else if case==3{Viewer{x:40.24,y:64.125,z:8.75}}
            else if case==4{Viewer{x:40.25,y:64.125,z:8.75}}else if case==5{Viewer{x:24.24,y:64.125,z:8.75}}
            else if case==6{Viewer{x:24.25,y:64.125,z:8.75}}else{Viewer{x:8.25,y:64.125,z:8.75,removed:true}}
        let particle=reaches(point,body.x,body.y+f64(body.height)*0.5,body.z,32.0,true)
        let eat=reaches(point,body.x,body.y,body.z,32.0,false)
        let milk=reaches(point,body.x,body.y,body.z,16.0,false)
        println("viewer|{case}|{point.x.to_bits()}|{point.y.to_bits()}|{point.z.to_bits()}|{if point.removed{1}else{0}}|{if particle{1}else{0}}|{if eat{1}else{0}}|{if milk{1}else{0}}")
    }
}
CALX
} > "$work/src/mooshroom_feedback_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/mooshroom_feedback_fixture.calx -o fixture
./fixture
