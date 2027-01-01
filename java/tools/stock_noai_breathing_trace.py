"""Native CAL-3053 native NoAI ordinary living oxygen, current, hurt voice/ambient/splash RNG.
Usage: python stock_noai_breathing_trace.py UPSTREAM CALX WORK"""
import pathlib,subprocess,sys
src=pathlib.Path(sys.argv[1]).resolve()/'src'
work=pathlib.Path(sys.argv[3]).resolve();(work/'src/world').mkdir(parents=True,exist_ok=True)
for module in ['math','java','random']:
    if not (work/'src'/module).is_dir(): (work/'src'/module).symlink_to(src/module,target_is_directory=True)
(work/'calx.toml').write_text('[package]\nname="noai_breathing"\nversion="0.1.0"\n')
(work/'src/world/chunk_reads.calx').write_text((src/'world/chunk_reads.calx').read_text())
def native(file,part):
    s=(src/'world'/(file+'.calx')).read_text();a=s.index(part);b=s.index('{',a);d=1
    for j in range(b+1,len(s)):
        if s[j]=='{':d+=1
        elif s[j]=='}':
            d-=1
            if not d:return s[a:j+1]
    raise ValueError(part)
code='''module probe
import world.chunk_reads.{ChunkReads,READ_FULL}
import random.legacy.{LegacyRandom}
fn pack_chunk(x:i32,z:i32)->i64{return i64.wrap(u64(u32.wrap(x)) | (u64(u32.wrap(z)) << 32))}
fn floor(x:f64)->i32{return i32.saturate(x.floor())}
pub interface CollisionBlocks{
 fn now_at(self,x:i32,y:i32,z:i32)->bool
}
struct Level{pub cache:ChunkReads}
impl CollisionBlocks for Level{
 fn now_at(self,x:i32,y:i32,z:i32)->bool{
  _=y;self.cache.now(pack_chunk(x>>4,z>>4),true);return true
 }
}
pub struct Vibration{pub x:f64,pub y:f64,pub z:f64}
'''+native('body','pub fn insecure_uuid(')+'\n'+native('body','pub fn splash_draws(')+'\n'+native('body','pub fn splash_draws_by(')+'\n'+native('../random/xoroshiro','pub fn mix_stafford13(')+'\n'+native('currents','fn max(')+'\n'+native('currents','pub struct Current {')+'\n'+native('currents','fn add_flow(')+'\n'+native('currents','pub fn current_impulse(')+'\n'+native('currents','pub fn apply_impulses(')+'\n'+native('currents','pub fn normalize(')+'\n'+native('movement','pub fn cut_tiny(')+'\n'+native('vibrations','pub fn notification_radius(')+'\n'+native('vibrations','pub fn post_chunk_reads<')+'\n'+native('vibrations','pub fn redstone_strength(')+'\n'+native('game_events','pub fn received_power(')+'''
fn show(cache:ChunkReads,phase:i32){
 print("{phase}")
 for i in 0usize..4usize{if let (k,status)=cache.slot(i){print(" {k}:{status}")}}
 println("")
}
struct Body {pub random:LegacyRandom}
struct Attrs {}
impl Attrs {
 fn instance(self, key:i32)->i32{_=self;return key}
 fn value(self, key:i32)->f64{_=self;_=key;return 0.0}
}
struct LivingFacts {pub oxygen_bonus:i32=0}
struct Living {pub body:Body,pub attributes:Attrs=Attrs(),pub air_count:i32=-18,pub max_air:i32=300,pub air_whole:bool=false}
impl Living {
 fn air(self)->i32{return self.air_count}
''' +native('living','fn less_air(')+'\n'+native('living','fn more_air(')+'''
}
const HAPPY_GHAST:i32=4
const ZOMBIE_VILLAGER:i32=5
const BAT:i32=6
struct Mob {pub living:Living,pub species:i32=0}
impl Mob {
 fn baby(self)->bool{_=self;return false}
'''+native('mob','pub fn voice_pitch(')+'''
}
pub fn main(){
 // Wet feet with dry eyes refill as Living.breathe's out-of-water-air
 // branch, capped by more_air; only the ordinary ambient draws occur.
 var eyes_r=LegacyRandom.new(mix_stafford13(1785i64^1i64))
 _=insecure_uuid(mut eyes_r)
 _=eyes_r.next_float()
 var dry_eyes=Living{body:Body{random:eyes_r},air_count:298}
 for tick in 1..=2 {
  if dry_eyes.air()<300 {dry_eyes.air_count=dry_eyes.more_air()}
  _=dry_eyes.body.random.next_int_below(1000)
  println("e {tick} {dry_eyes.air()} {dry_eyes.body.random.raw_seed()}")
 }
 // Stationary NoAI loaded dry: the same living/body stream spends
 // every ambient draw, including across both later water entries.
 var dry_r=LegacyRandom.new(mix_stafford13(1785i64^1i64))
 _=insecure_uuid(mut dry_r)
 _=dry_r.next_float()
 var dry=Mob{living:Living{body:Body{random:dry_r},air_count:300}}
 var was_wet=false
 var dry_quiet=0
 for tick in 1..=140 {
  let wet=(tick>=32 and tick<=45) or tick>=54
  var splash:u32=0
  if wet and not was_wet {
   let (volume,pitch)=splash_draws(mut dry.living.body.random,0.9f32,0.0,0.0,0.0)
   assert(volume==0.0f32)
   splash=pitch.to_bits()
  }
  if wet {let prior=dry.living.air();dry.living.air_count=dry.living.less_air(LivingFacts(),prior)}
  else if dry.living.air()<300 {dry.living.air_count=dry.living.more_air()}
  let drawn=dry.living.body.random.next_int_below(1000)
  let due=drawn<dry_quiet
  dry_quiet+=1
  var voice:u32=0
  if due {dry_quiet=-120;voice=dry.voice_pitch().to_bits()}
  println("w {tick} {dry.living.air()} {dry.living.body.random.raw_seed()} {splash} {voice} {dry_quiet}")
  was_wet=wet
 }
 var recold=LegacyRandom.new(mix_stafford13(1785i64^2i64))
 _=insecure_uuid(mut recold)
 _=recold.next_float()
 _=recold.next_int_below(1000)
 println("wc {recold.raw_seed()}")
 for current in [0,1] {
  let level=Level{cache:ChunkReads.new()}
  var r=LegacyRandom.new(mix_stafford13(1785i64^1i64))
  _=insecure_uuid(mut r)
  _=r.next_float() // Living.made_drawing yaw
  var mob=Mob{living:Living{body:Body{random:r}}}
  var vx=0.0
  var quiet=0
  var damage=0
  for tick in 1..=5 {
    let wet=tick<=2 or tick==5
    let splash=tick==5
    if splash {
      let (volume,pitch)=splash_draws(mut mob.living.body.random,0.9f32,vx,0.0,0.0)
      _=level.cache.get(0,READ_FULL,true,true)
      post_chunk_reads(level,String("minecraft:splash"),8.5,8.5)
      _=level.cache.get(0,READ_FULL,true,true)
      show(level.cache,tick)
      let v=Vibration{x:8.5,y:64.1,z:8.5}
      let dy=64.1-65.5
      let dist=f32.nearest((3.0*3.0+dy*dy).sqrt())
      println("s {current} {volume.to_bits()} {pitch.to_bits()} {dist.to_bits()} {received_power(v,11,65,8,false)}")
    }
    if wet and current==1 {
      let (fx,fy,fz)=normalize(f64(8.0f32/9.0f32-(8.0f32/9.0f32-0.8888889f32)),0.0,0.0)
      var accum=Current()
      add_flow(mut accum,65.0-64.1,fx,fy,fz)
      let (ix,iy,iz)=current_impulse(accum,0.014,false)
      let (new_x,_,_)=apply_impulses(ix,iy,iz,vx,0.0,0.0)
      vx=new_x
    }
    if wet {
      let old_air=mob.living.air()
      let breath=mob.living.less_air(LivingFacts(),old_air)
      mob.living.air_count=breath
      if breath<=-20 {
        mob.living.air_count=0
        damage+=2
        quiet=-120
        let hurt=mob.voice_pitch()
        println("h {current} {hurt.to_bits()}")
      }
    } else if mob.living.air()<300 {
      mob.living.air_count=mob.living.more_air()
    }
    // Mob.base_tick_end after the air hit resets its ambient clock.
    let drawn=mob.living.body.random.next_int_below(1000)
    let due=drawn<quiet
    quiet+=1
    if due {quiet=-120;_=mob.voice_pitch()}
    vx=cut_tiny(vx)+0.0
    println("t {current} {tick} {mob.living.air()} {damage} {vx.to_bits()} {mob.living.body.random.raw_seed()}")
  }
  // Actual cold entity re-admission acquires its next constructor ID;
  // first_tick suppresses a splash although the saved body is under water.
  var cold=LegacyRandom.new(mix_stafford13(1785i64^2i64))
  _=insecure_uuid(mut cold)
  _=cold.next_float()
  _=cold.next_int_below(1000)
  if current==1 {vx=vx+0.014}
  vx=cut_tiny(vx)+0.0
  println("c {current} 6 {vx.to_bits()} {cold.raw_seed()}")

 }
}

'''
(work/'src/probe.calx').write_text(code)
subprocess.run([sys.argv[2],'run','src/probe.calx'],cwd=work,check=True)
