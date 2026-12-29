"""Native stock FloatGoal, selector phase and zero-input still source-water travel.
Usage: python stock-float-goal-trace.py UPSTREAM CALX WORK
The physical fixture proves adult, player-free, no peer, no damage, dry
eyes and no collision. RandomLookAround runs with the real native controls;
a positive random stroll still refuses an unproved destination.
"""
import hashlib
import pathlib
import subprocess
import sys
src=pathlib.Path(sys.argv[1]).resolve()/'src';work=pathlib.Path(sys.argv[3]).resolve()
pins={
 'world/body.calx':'c8fa131fb9706a16ba07f4daa59a598940a16659c60b8d9724f4fa6f64106be2',
 'world/navigation.calx':'7dc0ecabc381ac0c6cb25e4f4930d71d10e14071c965558d6d35e0fb38c618c0',
 'math/mth.calx':'a43d8fb6d9e741f481cb120629aab6a991e41d4212a0a8f82dbc9ed71b1fec6e',
 'world/mob.calx':'0831628a5cc15f168f4812786a2e44f84d8f9f39002ff863c2828a7a705d9cef',
 'world/living.calx':'711d7867c02c98924916701298ce252a44eaf255e5c747164d1ff368a049bdd2',
 'world/goals.calx':'76daba77405a97a3520c32d9f6e2b0b72eda4bfc1c0155325d58aa4b2e546440',
 'world/movement.calx':'186b06a3e054686b63809be8499a80bbd77b85b6edd71f82ac80f842ad7fb6de',
 'random/legacy.calx':'41ba8048ed5e006bf81adfb5d9c9333f40feeeffd03c68ac713815f8bfa1cb9e',
 'random/source.calx':'184cf4b55d0f33189beab9a91859e354a649728ca475825ccbf6c8e60c070b03',
 'random/xoroshiro.calx':'502ac5286c79f83d4313852d210310aaadff1b1856cc8908c46528800c79e1b3',
 'java/text.calx':'2658f72f7e15ffc13567651ec88877a71f436d7e25d94023b9410a213c2fa004',
}
for name,digest in pins.items():
 if hashlib.sha256((src/name).read_bytes()).hexdigest()!=digest:raise ValueError('unexpected native source: '+name)
for name in ['random/legacy.calx','random/source.calx','java/text.calx','math/mth.calx']:
 target=work/'src'/name;target.parent.mkdir(parents=True,exist_ok=True);target.write_bytes((src/name).read_bytes())
(work/'calx.toml').write_text('[package]\nname="stock_float_goal"\nversion="0.1.0"\n')
def native(name,part):
 s=(src/name).read_text();a=s.index(part);b=s.index('{',a);d=1
 for j in range(b+1,len(s)):
  if s[j]=='{':d+=1
  elif s[j]=='}':
   d-=1
   if not d:return s[a:j+1]
 raise ValueError(part)
mob=(src/'world/mob.calx').read_text()
# Native StrollGoal chance prefix, excluding its physical destination search.
stroll=native('world/mob.calx','fn stroll_goal<C, B:');start=stroll.index('            if not g.force {')
end=stroll.index('            let at = self.stroll_position',start)
stroll=stroll[start:end]
actual_look=native('world/mob.calx','fn look_around_goal(')
look=actual_look[actual_look.index('        if call == GOAL_CAN_USE {'):actual_look.index('        if call == GOAL_CONTINUE {')]
at=native('world/mob.calx','fn look_at_goal<C, B:')
at=at[at.index('            if self.living.body.random.next_float() >= g.probability'):at.index('            let who = self.looker()')]
ambient=native('world/mob.calx','fn base_tick_end<C, B:')
start=ambient.index('        if self.living.alive() and self.species != MANNEQUIN {')
end=ambient.index('        // A water animal',start)
ambient=ambient[start:end]
code='''module fixture
import random.legacy.{LegacyRandom}
import math.mth.{RAD_TO_DEG,table_atan2,wrap_degrees}
import std.java.math.{cos,sin}
struct Facts{water:bool=true}
const HAPPY_GHAST:i32=100
const FOX:i32=101
const MANNEQUIN:i32=102
const GOAL_CAN_USE:i32=0
const GOAL_CONTINUE:i32=1
const GOAL_START:i32=2
const GOAL_TICK:i32=4
pub struct Body{id:i32=1,random:LegacyRandom,eyes:f32=0.78f32,height:f32=1.4f32,
 tick_count:i32=0,x:f64=8.5,y:f64=64.7,z:f64=8.5,xo:f64=8.5,zo:f64=8.5,
 y_rot:f32=0.0f32,x_rot:f32=0.0f32,vx:f64=0.0,vy:f64=0.0,vz:f64=0.0,water:f64=0.0,lava:f64=0.0,needs_sync:bool=false}
impl Body{
 fn in_lava(self)->bool{return self.lava>0.0}
}
pub struct Living{body:Body,y_head_rot:f32=0.0f32,y_body_rot:f32=0.0f32,jumps_at_eyes:bool=false,jump_share:f64=0.0,magma_size:i32?=none,
 liquid_rise:f64?=none,sinks:bool=false}
impl Living{
 fn alive(self)->bool{return self.body.id>0}
'''+native('world/living.calx','pub fn jump_threshold(')+'\n'+native('world/living.calx','fn jump_in_liquid(')+'''
}
struct Stroll{force:bool=false,check_no_action:bool=true,interval:i32=120}
struct LookAtPlayer{probability:f32=0.02f32}
'''+native('world/goals.calx','pub struct LookAround')+'\n'+native('world/navigation.calx','pub struct LookControl')+'\n'+native('world/navigation.calx','impl LookControl')+'\n'+native('world/navigation.calx','pub struct BodyRotation')+'\n'+native('world/navigation.calx','impl BodyRotation')+'\n'+native('world/navigation.calx','pub fn clamp(')+'\n'+native('world/navigation.calx','pub fn rotate_towards(')+'\n'+native('world/navigation.calx','fn rotate_if_necessary(')+'''
struct Mob{species:i32=1,living:Living,look:LookControl=LookControl{},rotation:BodyRotation=BodyRotation{},jump:bool=false,ambient_sound_time:i32=0,no_action_time:i32=0}
impl Mob{
 fn head_rot_speed(self)->f32{return if self.species==1{10.0f32}else{0.0f32}}
 fn max_head_x_rot(self)->f32{return if self.species==1{40.0f32}else{0.0f32}}
 fn on_still_timeout(self)->bool{return self.living.body.tick_count<0}
 fn fox_clear_states(mut self){self.jump=false}
 fn floatable_deeper(self,f:Facts,depth:f64)->bool{return f.water and self.living.body.water>depth}
 fn ambient_wait(self)->i32{return self.species+119}
 fn play_ambient_in(mut self,_blocks:i32,sounds:mut List<i32>){self.ambient_sound_time-=1;sounds.clear();panic("unexpected ambient")}
 fn ambient_tick(mut self){let blocks=0;var sounds=List<i32>()
'''+ambient+'''
 }
 fn stroll_can(mut self,g:Stroll)->bool{
'''+stroll+'''
 return true
 }
 fn look_at_can(mut self,g:LookAtPlayer)->bool{
'''+at+'''
 return false // the actual scope has no players
 }
 fn look_around_can(mut self,call:i32)->bool{
'''+look+'''
 return false
 }
'''+actual_look+'\n'+native('world/mob.calx','fn goals_start_at(')+'\n'+native('world/mob.calx','fn float_goal(')+'''
}
'''+native('world/goals.calx','pub fn reduced_tick_delay(')+'\n'+native('world/body.calx','pub fn insecure_uuid(')+'\n'+native('random/xoroshiro.calx','pub fn mix_stafford13(')+'\n'+native('world/living.calx','fn fluid_falling(')+'\n'+native('world/movement.calx','pub fn cut_tiny(')+'''
fn create(base:i64,vy:f64)->Mob{
 var random=LegacyRandom.new(mix_stafford13(base^1i64))
 _=insecure_uuid(mut random);_=random.next_float()
 return Mob{living:Living{body:Body{random:random,vy:vy}}}
}
pub fn main(){
 for scenario in 0..4{
  for no_gravity in [false,true]{
   var y=if scenario==0{64.4}else if scenario==1{64.3}else if scenario==2{64.55}else{64.41}
   var vy=if scenario==0{0.06}else if scenario==1{0.0}else if scenario==2{-0.025}else{0.04}
   for segment in 0..2{
    var mob=create(if scenario==3{150}else{155},vy);var running=false
    let n=if segment==0{4}else{2}
    for tick in 1..=n{
     let depth=64.0+f64(8.0f32/9.0f32)-y
     mob.living.body.tick_count=tick;mob.living.body.water=depth;mob.ambient_tick();mob.no_action_time+=1
     mob.living.body.vy=cut_tiny(mob.living.body.vy)
     let full=mob.goals_start_at(tick)
     if full{
      if running and not mob.float_goal(GOAL_CONTINUE,Facts{}){running=false}
      if not running and mob.float_goal(GOAL_CAN_USE,Facts{}){running=true;_=mob.float_goal(GOAL_START,Facts{})}
      if mob.stroll_can(Stroll{}) or mob.look_at_can(LookAtPlayer{}) or mob.look_around_can(GOAL_CAN_USE){panic("unexpected secondary goal")}
     }
     if running{_=mob.float_goal(GOAL_TICK,Facts{})}
     let jumping=mob.jump;mob.jump=false
     if jumping{mob.living.jump_in_liquid(false)}
     let sy=mob.living.body.vy+0.0
     y=y+sy
     mob.living.body.vy=fluid_falling(if no_gravity {0.0}else{0.08},sy<=0.0,sy*f64(0.8f32))
     vy=mob.living.body.vy
     println("{scenario}:{no_gravity}:{segment}:{tick}:{depth.to_bits()}:{full}:{running}:{jumping}:{y.to_bits()}:{vy.to_bits()}:{mob.living.body.random.raw_seed()}")
    }
   }
  }
 }
 // Dedicated native positive look routes. The second segment is
 // reconstructed from the saved pose, using a fresh private body stream.
 for case_at in 0..3{
  let seed=if case_at==1{372i64}else{312i64}
  var y=if case_at==2{64.48}else{64.7}
  var vy=0.0
  for segment in 0..2{
   var mob=create(seed,vy);mob.living.body.y=y
   var running=false;var looking=false;var look=LookAround{}
   let n=if segment==1{2}else if case_at==2{4}else{46}
   for tick in 1..=n{
    let depth=64.0+f64(8.0f32/9.0f32)-y
    mob.living.body.tick_count=tick;mob.living.body.water=depth;mob.ambient_tick();mob.no_action_time+=1
    mob.living.body.vy=cut_tiny(mob.living.body.vy)
    let full=mob.goals_start_at(tick)
    if full{
     if running and not mob.float_goal(GOAL_CONTINUE,Facts{}){running=false}
     if looking and not mob.look_around_goal(mut look,GOAL_CONTINUE){looking=false}
     if not running and mob.float_goal(GOAL_CAN_USE,Facts{}){running=true;_=mob.float_goal(GOAL_START,Facts{})}
     if mob.stroll_can(Stroll{}) or mob.look_at_can(LookAtPlayer{}){panic("unexpected higher priority goal")}
     if not looking and mob.look_around_goal(mut look,GOAL_CAN_USE){looking=true;_=mob.look_around_goal(mut look,GOAL_START)}
    }
    if running{_=mob.float_goal(GOAL_TICK,Facts{})}
    if looking{_=mob.look_around_goal(mut look,GOAL_TICK)}
    mob.look.tick(mut mob.living,false,75.0f32,true)
    let jumping=mob.jump;mob.jump=false
    if jumping{mob.living.jump_in_liquid(false)}
    let sy=mob.living.body.vy+0.0;y=y+sy;mob.living.body.y=y
    mob.living.body.vy=fluid_falling(0.0,sy<=0.0,sy*f64(0.8f32));vy=mob.living.body.vy
    mob.rotation.tick(mut mob.living,75.0f32,false)
    let head=mob.living.y_head_rot.to_bits();let body=mob.living.y_body_rot.to_bits();let pitch=mob.living.body.x_rot.to_bits()
    let rx=if looking{look.rel_x.to_bits()}else{0u64}
    let rz=if looking{look.rel_z.to_bits()}else{0u64}
    let time=if looking{look.look_time}else{-999}
    println("look:{case_at}:{segment}:{tick}:{full}:{running}:{jumping}:{looking}:{time}:{rx}:{rz}:{head}:{body}:{pitch}:{y.to_bits()}:{vy.to_bits()}:{mob.living.body.random.raw_seed()}")
   }
  }
 }
 var rejected=create(13,0.0);rejected.living.body.tick_count=1;rejected.living.body.water=0.5
 rejected.ambient_tick();rejected.no_action_time=1
 println("refused:13:{rejected.stroll_can(Stroll{})}")
}
'''
(work/'src/fixture.calx').write_text(code)
subprocess.run([sys.argv[2],'run','src/fixture.calx'],cwd=work,check=True)
