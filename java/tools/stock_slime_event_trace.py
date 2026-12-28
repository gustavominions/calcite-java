"""Native CAL-3053 living STEP pre-read, actual speed and later HIT_GROUND cache.
Usage: python stock_slime_event_trace.py UPSTREAM CALX WORK"""
import pathlib,subprocess,sys
src=pathlib.Path(sys.argv[1]).resolve()/'src'
work=pathlib.Path(sys.argv[3]).resolve();(work/'src/world').mkdir(parents=True,exist_ok=True)
(work/'calx.toml').write_text('[package]\nname="slime_event"\nversion="0.1.0"\n')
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
 let cache=ChunkReads.new()
 let level=Level{cache:cache}
 // The independently pinned native size4/seed155 turn12 endpoint.
 let v=Vibration{x:10.327139263712198,y:64.0,z:8.231518954199808}
 // Living.emit's standing/effect read, step, then slow_by_block
 // before inside_walk's final landing support and Living.post_now.
 _=level.cache.get(0,READ_FULL,true,true)
 post_chunk_reads(level,String("minecraft:step"),v.x,v.z)
 show(level.cache,0)
 _=level.cache.get(0,READ_FULL,true,true)
 show(level.cache,1)
 _=level.cache.get(0,READ_FULL,true,true)
 post_chunk_reads(level,String("minecraft:hit_ground"),v.x,v.z)
 show(level.cache,2)
 // Network's later post_asked does not make these reads again.
 show(level.cache,3)
 let (dx,dy,dz)=(v.x-10.5,v.y-64.5,v.z-15.5)
 let distance=f32.nearest((dx*dx+dy*dy+dz*dz).sqrt())
 println("{distance.to_bits()} {received_power(v,10,64,15,false)}")
}

'''
(work/'src/probe.calx').write_text(code)
subprocess.run([sys.argv[2],'run','src/probe.calx'],cwd=work,check=True)
