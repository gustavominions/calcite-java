"""Native Body.fire_tick/fire_shown/after_inside, exact stock RNG.
Usage: python stock-resident-rain-extinguish.py UPSTREAM CALX WORK
The fixture's physical bodies cannot reach an on_fire damage pulse.
"""
import hashlib
import pathlib
import subprocess
import sys
src=pathlib.Path(sys.argv[1]).resolve()/'src'
work=pathlib.Path(sys.argv[3]).resolve()
pins={
 'world/body.calx':'c8fa131fb9706a16ba07f4daa59a598940a16659c60b8d9724f4fa6f64106be2',
 'world/mob.calx':'0831628a5cc15f168f4812786a2e44f84d8f9f39002ff863c2828a7a705d9cef',
 'world/living.calx':'711d7867c02c98924916701298ce252a44eaf255e5c747164d1ff368a049bdd2',
 'random/legacy.calx':'41ba8048ed5e006bf81adfb5d9c9333f40feeeffd03c68ac713815f8bfa1cb9e',
 'random/source.calx':'184cf4b55d0f33189beab9a91859e354a649728ca475825ccbf6c8e60c070b03',
 'random/xoroshiro.calx':'502ac5286c79f83d4313852d210310aaadff1b1856cc8908c46528800c79e1b3',
 'java/text.calx':'2658f72f7e15ffc13567651ec88877a71f436d7e25d94023b9410a213c2fa004',
}
for name,digest in pins.items():
 if hashlib.sha256((src/name).read_bytes()).hexdigest()!=digest:
  raise ValueError('unexpected pinned native source: '+name)
for name in ['random/legacy.calx','random/source.calx','java/text.calx']:
 target=work/'src'/name
 target.parent.mkdir(parents=True,exist_ok=True)
 target.write_bytes((src/name).read_bytes())
(work/'calx.toml').write_text('[package]\nname="resident_rain_extinguish"\nversion="0.1.0"\n')
def cut(name,start,end):
 s=(src/name).read_text();i=s.index(start);j=s.index(end,i)
 return s[i:j+len(end)]
body_functions='\n'.join(cut('world/body.calx','    pub fn '+name,'\n    }') for name in
 ['burning(','fire_shown(','fire_tick(','in_lava(','put_out(','after_inside('])
# Native ordinary Mob.base_tick_end ambient clock prefix. No ambient sounds
# come due in this 22-turn fixture, rather than omitting any native draws.
mob_prefix=cut('world/mob.calx','        if self.living.alive() and self.species != MANNEQUIN {','\n        }')
code='''module fixture
import random.legacy.{LegacyRandom}
struct EntitySound { sound:String,x:f64,y:f64,z:f64,volume:f32,pitch:f32,source:i32 }
struct Body{
 random:LegacyRandom,fire:i32,extinguish_cooldown:i32=0,never_on_fire:bool=false,quiet_fire:bool=false,
 player:bool=false,lava:f64=0.0,extras:Map<String,i32>=Map<String,i32>(),
 x:f64=8.5,y:f64=75.0,z:f64=8.5,sound_source:i32=6
}
impl Body{
'''+body_functions+'''
}
struct Living{body:Body}
impl Living{fn alive(self)->bool{return self.body.x==8.5}}
const MANNEQUIN:i32=-1
struct Mob{species:i32=1,living:Living,ambient_sound_time:i32=0}
impl Mob{
 fn ambient_wait(self)->i32{return self.species+119}
 fn play_ambient_in(mut self,_blocks:i32,sounds:mut List<EntitySound>){self.ambient_sound_time-=1; sounds.clear();panic("fixture needs an ambient voice")}
 fn tick_ambient(mut self,sounds:mut List<EntitySound>){
 let blocks=0
'''+mob_prefix+'''
 }
}
'''+cut('world/body.calx','pub fn insecure_uuid(','\n}')+'\n'+cut('random/xoroshiro.calx','pub fn mix_stafford13(','\n}')+'''
pub fn main(){
 for mode in 0..3{
  for initial in [1,2,19]{
   for silent in [false,true]{
    var r=LegacyRandom.new(mix_stafford13(155i64^1i64))
    _=insecure_uuid(mut r);_=r.next_float()
    var mob=Mob{living:Living{body:Body{fire:initial,random:r}}}
    if silent{mob.living.body.extras.insert(String("Silent"),1)}
    for t in 1..=22{
     var sounds=List<EntitySound>()
     if mob.living.body.fire_tick(false){panic("unexpected on_fire pulse")}
     if mob.living.body.extinguish_cooldown>0{mob.living.body.extinguish_cooldown-=1}
     let shown=mob.living.body.fire_shown()
     mob.tick_ambient(mut sounds)
     let was=(mob.living.body.burning(false),false,mob.living.body.fire)
     let rain=mode==0 or (mode==1 and t>=3)
     mob.living.body.after_inside(false,was,false,rain,mut sounds)
     print("{mode}:{initial}:{silent}:{t}:{mob.living.body.fire}:{shown}:{mob.living.body.extinguish_cooldown}:{mob.living.body.random.raw_seed()}:")
     if let s=sounds.pop(){println("{s.sound}:{s.source}:{s.volume.to_bits()}:{s.pitch.to_bits()}")}
     else{println("-")}
    }
   }
  }
 }
}
'''
(work/'src/fixture.calx').write_text(code)
subprocess.run([sys.argv[2],'run','src/fixture.calx'],cwd=work,check=True)
