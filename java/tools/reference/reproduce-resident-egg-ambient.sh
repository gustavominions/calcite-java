#!/usr/bin/env bash
# usage: bash reproduce-resident-egg-ambient.sh <calcite checkout> <calx executable>
set -euo pipefail
source_repo=$(realpath "$1"); compiler=$(realpath "$2")
revision=0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0
work=$(mktemp -d); trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work"/{cache,tmp,src}
git -C "$source_repo" archive "$revision" src/random/{legacy,source}.calx src/java/text.calx | tar -x -C "$work"
extract(){ git -C "$source_repo" show "$revision:src/$1.calx" | sed -n "$2"; }
{
cat <<'CALX'
module egg_fixture
import random.legacy.{LegacyRandom}
const ARMADILLO:i32 = 99
const CHICKEN:i32 = 5
const HAPPY_GHAST:i32 = 100
const ZOMBIE_VILLAGER:i32 = 101
const BAT:i32 = 102
const MANNEQUIN:i32 = 103
struct Body { random:LegacyRandom, x:f64=8.5,y:f64=64.0,z:f64=8.5,sound_source:i32,on_ground:bool=false,vy:f64=0.0,passengers:List<i32>=List<i32>() }
struct EntitySound { sound:String,x:f64,y:f64,z:f64,volume:f32,pitch:f32,source:i32 }
enum Shown { Laid(Laid) }
struct Living { body:Body,quiet:bool,flap_speed:f32=0.0,laid:Laid?=none }
impl Living {
    fn alive(self)->bool{return self.body.x==8.5}
    fn silent(self)->bool{return self.quiet}
    fn show(mut self,what:Shown,_heard:usize){
        match what { Shown.Laid(l)=> {self.laid=some(l.copy())} }
    }
CALX
extract world/living '/^    pub fn play(self, sounds: mut List<EntitySound>/,/^    }$/p'
echo '}'
extract world/living '/^pub struct Laid {$/,/^}$/p'
cat <<'CALX'
struct Mob { species:i32,living:Living,ambient_sound_time:i32=0,ambient_interval:i32,sound_volume:f32,ambient:String,egg_time:i32,variant:i32,scute_time:i32=0,jockey:bool=false }
impl Mob {
    fn baby(self)->bool{return self.species<0}
    fn pick_scute_time(mut self)->i32{if self.species != ARMADILLO {panic("not an armadillo")};self.scute_time=0;return self.scute_time}
    fn variant_name_at(self,idx:i32)->String?{
        if self.species != CHICKEN {return none}
        if idx==0{return some(String("minecraft:temperate"))}
        if idx==1{return some(String("minecraft:warm"))}
        if idx==2{return some(String("minecraft:cold"))}
        return none
    }
    fn play_ambient_in(mut self,blocks:i32,sounds:mut List<EntitySound>){
        if blocks!=0 { panic("unexpected level") }
        // All fixture species select their static adult sound set.
        let held=some(self.ambient.copy())
        let loud=false
CALX
extract world/mob '/^        if let sound = held {$/,/^        }$/p' | head -7
echo '    }'
extract world/mob '/^    fn ambient_wait(self)/,/^    }$/p'
extract world/mob '/^    pub fn voice_pitch(mut self)/,/^    }$/p'
extract world/mob '/^    fn chicken_step(mut self, heard: usize)/,/^    }$/p'
extract world/mob '/^    pub fn laid_after(mut self, dropped: bool,/,/^    }$/p'
extract world/mob '/^    pub fn egg(self)/,/^    }$/p'
cat <<'CALX'
    fn ambient_tick(mut self,sounds:mut List<EntitySound>){
        let blocks=0
CALX
extract world/mob '/^    fn base_tick_end<C/,/^    }$/p' | sed -n '/^        if self.living.alive() and self.species != MANNEQUIN {$/,/^        }$/p'
cat <<'CALX'
    }
}
CALX
extract world/body '/^pub fn insecure_uuid(/,/^}$/p'
extract random/xoroshiro '/^pub fn mix_stafford13(/,/^}$/p'
cat <<'CALX'
pub fn main(){
    let bases=[5i64,6i64,5i64,6i64,5i64,6i64]
    let delays=[26,51,1,2,26,51]
    let variants=[0,1,2,0,1,2]
    for i in 0..bases.len() {
        let base=bases[i]*198719i64+38801i64
        var r=LegacyRandom.new(mix_stafford13(base^1i64))
        _=insecure_uuid(mut r)
        _=r.next_float() // LivingEntity constructor head turn
        _=r.next_int_below(6000) // overwritten by saved EggLayTime
        var mob=Mob {species:CHICKEN,living:Living {body:Body {random:r,sound_source:6},quiet:i>=4},
            ambient_interval:120,sound_volume:1.0f32,ambient:if bases[i]==5i64 {String("entity.chicken.ambient")} else {String("entity.chicken_picky.ambient")},
            egg_time:delays[i],variant:variants[i]}
        var seeds=0i64
        for tick in 1..=240 {
            var sounds=List<EntitySound>()
            mob.ambient_tick(mut sounds)
            mob.chicken_step(sounds.len())
            var item=String("-")
            var drop=String("-")
            if let laid=mob.living.laid.take(){
                if laid.table!="minecraft:gameplay/chicken_lay" or not laid.lays {panic("unexpected lay")}
                item=laid.item.copy()
                // Fixture pins the unmodified 26.4.1 vanilla gift table:
                // exactly one of its three mutually exclusive stock item alternatives.
                if item.is_empty(){panic("unsupported variant")}
                // ItemEntity.made/new, body ID 2, independent from layer.
                var item_random=LegacyRandom.new(mix_stafford13(base^2i64))
                let (most,least)=insecure_uuid(mut item_random)
                _=item_random.next_float()*3.1415927f32*2.0f32
                let yaw=item_random.next_float()*360.0f32
                let vx=item_random.next_double()*0.2-0.1
                let vy=0.2
                let vz=item_random.next_double()*0.2-0.1
                drop="{most},{least},{yaw.to_bits()},{vx.to_bits()},{vy.to_bits()},{vz.to_bits()},{item_random.raw_seed()}"
                if let s=mob.laid_after(true,(laid.x,laid.y,laid.z)){sounds.push(s)}
            }
            var heard=String("-")
            for s in sounds {
                seeds += -7046029254386353131
                let seed=mix_stafford13(seeds)
                let part="{s.sound},{s.source},{s.volume.to_bits()},{s.pitch.to_bits()},{seed}"
                heard=if heard=="-" {part} else {"{heard};{part}"}
            }
            println("{i}|{tick}|{mob.living.body.random.raw_seed()}|{mob.egg_time}|{item}|{heard}|{drop}")
        }
    }
}
CALX
} > "$work/src/egg_fixture.calx"
cd "$work"
export CALX_HOME="$(dirname "$(dirname "$compiler")")" CALX_CACHE="$work/cache" CALX_CACHE_MB=8 TMPDIR="$work/tmp"
"$compiler" build --jobs 1 src/egg_fixture.calx -o fixture
./fixture
