"""Native CAL-3053 HIT_GROUND post cache, then actual friction read.
Usage: python stock_projectile_shoot_event_trace.py UPSTREAM CALX WORK"""
import pathlib,subprocess,sys
src=pathlib.Path(sys.argv[1]).resolve()/'src'
work=pathlib.Path(sys.argv[3]).resolve();(work/'src/world').mkdir(parents=True,exist_ok=True)
(work/'calx.toml').write_text('[package]\nname="projectile_shoot_event"\nversion="0.1.0"\n')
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
'''+native('vibrations','pub fn notification_radius(')+'\n'+native('vibrations','pub fn post_chunk_reads<')+'\n'+native('vibrations','pub fn redstone_strength(')+'\n'+native('game_events','pub fn received_power(')+'''
fn show(cache:ChunkReads,phase:i32){
 print("{phase}")
 for i in 0usize..4usize{if let (k,status)=cache.slot(i){print(" {k}:{status}")}}
 println("")
}
pub fn main(){
 let level=Level{cache:ChunkReads.new()}
 post_chunk_reads(level,String("minecraft:projectile_shoot"),8.5,8.5)
 show(level.cache,0)
 // Native following base fluids_seen_in, dry interior single column.
 _=level.cache.get(0,READ_FULL,true,false)
 show(level.cache,1)
 let v=0.2
 let y=65.02
 let rocket=Vibration{x:8.5,y:y,z:8.5}
 let snowball=Vibration{x:8.5+v*f64(0.99f32),y:y-0.03*f64(0.99f32),z:8.5}
 let fireball=Vibration{x:8.5+(v+0.1)*f64(0.95f32),y:y,z:8.5}
 for (k,q) in [(0,rocket),(1,snowball),(2,fireball)]{
  let (dx,dy,dz)=(q.x-11.5,q.y-65.5,q.z-8.5)
  let distance=f32.nearest((dx*dx+dy*dy+dz*dz).sqrt())
  println("{k} {q.x.to_bits()} {q.y.to_bits()} {q.z.to_bits()} {distance.to_bits()} {received_power(q,11,65,8,false)}")
 }
}

'''
(work/'src/probe.calx').write_text(code)
subprocess.run([sys.argv[2],'run','src/probe.calx'],cwd=work,check=True)
