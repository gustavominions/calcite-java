"""Native CAL-3053 ordinary adult grounded Living.emit threshold, step pre-read and speed read.
Usage: python stock_animal_step_trace.py UPSTREAM CALX WORK"""
import pathlib,subprocess,sys
src=pathlib.Path(sys.argv[1]).resolve()/'src'
work=pathlib.Path(sys.argv[3]).resolve();(work/'src/world').mkdir(parents=True,exist_ok=True)
(work/'calx.toml').write_text('[package]\nname="animal_step"\nversion="0.1.0"\n')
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
'''+native('living','pub fn modified_friction(')+'\n'+native('movement','pub fn cut_tiny(')+'''
struct Living { pub move_dist:f32=0.0f32, pub short_steps:bool=false,pub strider_steps:bool=false,pub warden_steps:bool=false }
impl Living {
'''+native('living','fn step_on_from(')+'''
}
fn show(cache:ChunkReads,phase:i32){
 print("{phase}")
 for i in 0usize..4usize{if let (k,status)=cache.slot(i){print(" {k}:{status}")}}
 println("")
}
pub fn main(){
 let cache=ChunkReads.new()
 let level=Level{cache:cache}
 var x=5.5
 var vx=2.4
 var living=Living{}
 var next=1.0f32
 let friction=modified_friction(0.6f32,1.0f32)*modified_friction(0.91f32,1.0f32)
 let v_y=(0.0-0.08)*f64(modified_friction(0.98f32,1.0f32))
 for tick in 1..=8{
   // Living.ai_start_as: cut_tiny, then zero-input native move.
   let mx=cut_tiny(vx)+0.0
   x=x+mx
   vx=mx*f64(friction)
   let across=(mx*mx+0.0*0.0).sqrt()
   let gone_across=f32.nearest(across*f64(0.6f32))
   living.move_dist=living.move_dist+gone_across
   let step=living.move_dist>next
   if step {next=living.step_on_from()}
   println("t {tick} {x.to_bits()} {vx.to_bits()} {v_y.to_bits()} {step}")
   if step{
     level.cache.clear()
     _=level.cache.get(0,READ_FULL,true,true)
     post_chunk_reads(level,String("minecraft:step"),x,8.5)
     _=level.cache.get(0,READ_FULL,true,true)
     show(level.cache,tick)
     let v=Vibration{x:x,y:64.0,z:8.5}
     let (dx,dy,dz)=(v.x-10.5,v.y-64.5,v.z-15.5)
     let distance=f32.nearest((dx*dx+dy*dy+dz*dz).sqrt())
     println("v {tick} {distance.to_bits()} {received_power(v,10,64,15,false)}")
   }
 }
}

'''
(work/'src/probe.calx').write_text(code)
subprocess.run([sys.argv[2],'run','src/probe.calx'],cwd=work,check=True)
