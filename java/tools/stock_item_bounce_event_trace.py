"""Native CAL-3053 HIT_GROUND post cache, then actual friction read.
Usage: python stock_item_bounce_event_trace.py UPSTREAM CALX WORK"""
import pathlib,subprocess,sys
src=pathlib.Path(sys.argv[1]).resolve()/'src'
work=pathlib.Path(sys.argv[3]).resolve();(work/'src/world').mkdir(parents=True,exist_ok=True)
(work/'calx.toml').write_text('[package]\nname="item_bounce_event"\nversion="0.1.0"\n')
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
struct Facts{}
impl Facts{
 fn block(self,s:u32)->u32{_=self;return s}
 fn in_set(self,s:u32,list:i32)->bool{_=self;_=s;_=list;return false}
}
struct MovementStates{}
impl MovementStates{
 fn bounce(self,s:u32)->f32{_=self;_=s;return 1.0f32}
}
struct BodyFacts{pub no_bounce:i32=0}
struct Body{
 pub fall:f64,pub on_ground:bool=true,pub shift:bool=false,pub bounciness:f64=0.0,
 pub vx:f64=0.0,pub vy:f64,pub vz:f64=0.0,pub vertical_collision:bool=true,
 pub vertical_below:bool=true,pub alive:bool=false,pub air_drag:f32=0.98f32,
 pub bounced_on:u32?=none,pub sync_position:bool=false
}
impl Body{
 fn effective_gravity(self)->f64{_=self.fall;return 0.04}
 fn hold_still(self){_=self.vx}
 fn accumulate_fall(mut self,dy:f64){if dy<0.0{self.fall-=dy}}
 fn reset_fall(mut self){self.fall=0.0}
'''+native('body','fn restitute(')+'\n'+native('body','pub fn fall_check(mut self, my: f64)')+'''\n}\n'''+native('vibrations','pub fn notification_radius(')+'\n'+native('vibrations','pub fn post_chunk_reads<')+'\n'+native('vibrations','pub fn redstone_strength(')+'\n'+native('game_events','pub fn received_power(')+'''
fn show(cache:ChunkReads,phase:i32){
 print("{phase}")
 for i in 0usize..4usize{if let (k,status)=cache.slot(i){print(" {k}:{status}")}}
 println("")
}
pub fn main(){
 let level=Level{cache:ChunkReads.new()}
 // Native collision effect before restitution emission.
 _=level.cache.get(0,READ_FULL,true,true)
 post_chunk_reads(level,String("minecraft:bounce"),8.5,8.5)
 show(level.cache,0)
 // Native speed and inside reads return own support to the cache.
 _=level.cache.get(0,READ_FULL,true,true)
 show(level.cache,1)
 // Actual Body.land independently asks for HIT_GROUND after fallOn.
 post_chunk_reads(level,String("minecraft:hit_ground"),8.5,8.5)
 show(level.cache,2)
 _=level.cache.get(0,READ_FULL,true,true)
 show(level.cache,3)
 show(level.cache,4) // later post_asked events are not new cache walks
 let dy=65.0-65.02
 var body=Body{fall:4.0,vy:-0.2-0.04}
 body.restitute(Facts{},MovementStates{},BodyFacts{},1u32,false,false,dy)
 let y=body.vy*f64(0.98f32)
 let fell=body.fall_check(dy)!
 println("{body.vy.to_bits()} {y.to_bits()} {fell.to_bits()} {body.fall.to_bits()} {body.bounced_on!=none}")
 let v=Vibration{x:8.5,y:65.0,z:8.5}
 let (dx,dy2,dz)=(v.x-11.5,v.y-65.5,v.z-8.5)
 let distance=f32.nearest((dx*dx+dy2*dy2+dz*dz).sqrt())
 println("{distance.to_bits()} {received_power(v,11,65,8,false)}")
}

'''
(work/'src/probe.calx').write_text(code)
subprocess.run([sys.argv[2],'run','src/probe.calx'],cwd=work,check=True)
