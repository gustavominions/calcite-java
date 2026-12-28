"""Native CAL-3053 first-wet snowball splash draws and dispatcher reads.
Usage: python stock_snowball_splash_trace.py UPSTREAM CALX WORK"""
import pathlib,subprocess,sys
src=pathlib.Path(sys.argv[1]).resolve()/'src'
work=pathlib.Path(sys.argv[3]).resolve();(work/'src/world').mkdir(parents=True,exist_ok=True)
for module in ['math','java','random']:
    if not (work/'src'/module).is_dir(): (work/'src'/module).symlink_to(src/module,target_is_directory=True)
(work/'calx.toml').write_text('[package]\nname="snowball_splash"\nversion="0.1.0"\n')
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
'''+native('body','pub fn insecure_uuid(')+'\n'+native('body','pub fn splash_draws(')+'\n'+native('body','pub fn splash_draws_by(')+'\n'+native('../random/xoroshiro','pub fn mix_stafford13(')+'\n'+native('currents','fn max(')+'\n'+native('currents','pub struct Current {')+'\n'+native('currents','fn add_flow(')+'\n'+native('currents','pub fn current_impulse(')+'\n'+native('currents','pub fn apply_impulses(')+'\n'+native('currents','pub fn normalize(')+'\n'+native('vibrations','pub fn notification_radius(')+'\n'+native('vibrations','pub fn post_chunk_reads<')+'\n'+native('vibrations','pub fn redstone_strength(')+'\n'+native('game_events','pub fn received_power(')+'''
fn show(cache:ChunkReads,phase:i32){
 print("{phase}")
 for i in 0usize..4usize{if let (k,status)=cache.slot(i){print(" {k}:{status}")}}
 println("")
}
pub fn main(){
 for mode in [0,1,2] {
  let level=Level{cache:ChunkReads.new()}
  var r=LegacyRandom.new(mix_stafford13(1785i64^1i64))
  _=insecure_uuid(mut r)
  var y=if mode==1 {64.95} else {65.56}
  var vy=if mode==1 {-0.08} else {-0.3}
  var x=8.5
  var vx=0.0
  var wet=false
  for tick in 1..=4{
    let drag=if wet {0.8f32} else {0.99f32}
    vy=(vy-0.03)*f64(drag)
    y=y+vy
    vx=vx*f64(drag)
    x=x+vx
    // A still water source has the native amount8/9 float surface.
    let next_wet=64.0+f64(8.0f32/9.0f32)>y+0.001
    let splash=next_wet and not wet and tick>1
    if splash{
      let (volume,pitch)=splash_draws(mut r,0.25f32,0.0,vy,0.0)
      _=level.cache.get(0,READ_FULL,true,false)
      _=level.cache.get(0,READ_FULL,true,true)
      post_chunk_reads(level,String("minecraft:splash"),8.5,8.5)
      show(level.cache,0)
      show(level.cache,1)
      let v=Vibration{x:8.5,y:y,z:8.5}
      let dy=y-65.5
      let distance=f32.nearest((3.0*3.0+dy*dy).sqrt())
      println("v {mode} {tick} {volume.to_bits()} {pitch.to_bits()} {distance.to_bits()} {received_power(v,11,65,8,false)}")
    }
    if next_wet and mode==2 {
      // Source water at (8,64,8), its east adjacent air over source
      // water, the other three horizontal neighbors equal source water.
      // Native flow normalizes that sole positive east contribution.
      let (fx,fy,fz)=normalize(f64(8.0f32/9.0f32-(8.0f32/9.0f32-0.8888889f32)),0.0,0.0)
      var current=Current()
      add_flow(mut current,64.0+f64(8.0f32/9.0f32)-y,fx,fy,fz)
      let (ix,iy,iz)=current_impulse(current,0.014,false)
      let (pushed,_,_)=apply_impulses(ix,iy,iz,vx,vy,0.0)
      vx=pushed
    }
    wet=next_wet
    println("t {mode} {tick} {y.to_bits()} {vy.to_bits()} {r.raw_seed()} {wet} {splash} {x.to_bits()} {vx.to_bits()}")
  }
 }
}

'''
(work/'src/probe.calx').write_text(code)
subprocess.run([sys.argv[2],'run','src/probe.calx'],cwd=work,check=True)
