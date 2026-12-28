"""Native CAL-3053 shallow living travel, exact current and fluid-falling drag.
Usage: python stock_shallow_living_water_trace.py UPSTREAM CALX WORK"""
import pathlib,subprocess,sys
src=pathlib.Path(sys.argv[1]).resolve()/'src'
work=pathlib.Path(sys.argv[3]).resolve();(work/'src/world').mkdir(parents=True,exist_ok=True)
for module in ['math','java','random']:
    if not (work/'src'/module).is_dir(): (work/'src'/module).symlink_to(src/module,target_is_directory=True)
(work/'calx.toml').write_text('[package]\nname="shallow_living_water"\nversion="0.1.0"\n')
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
struct Level{pub cache:ChunkReads}
'''+native('currents','fn max(')+'\n'+native('currents','pub struct Current {')+'\n'+native('currents','fn add_flow(')+'\n'+native('currents','pub fn current_impulse(')+'\n'+native('currents','pub fn apply_impulses(')+'\n'+native('currents','pub fn normalize(')+'\n'+native('living','fn fluid_falling(')+'\n'+native('movement','pub fn cut_tiny(')+'''
fn show(cache:ChunkReads,phase:i32){
 print("{phase}")
 for i in 0usize..4usize{if let (k,status)=cache.slot(i){print(" {k}:{status}")}}
 println("")
}
pub fn main(){
 for current in [0,1]{
  for no_gravity in [false,true] {
   let level=Level{cache:ChunkReads.new()}
   var x=8.5
   var y=64.70
   var z=8.5
   var vx=0.012
   var vy=-0.022
   var vz=0.006
   var distance=0.0f32
   for tick in 1..=4{
    let depth=64.0+f64(8.0f32/9.0f32)-y
    if not (depth>0.0 and depth<=0.4) {println("bad depth {depth}")}
    if current==1{
      let (fx,fy,fz)=normalize(f64(8.0f32/9.0f32-(8.0f32/9.0f32-0.8888889f32)),0.0,0.0)
      var accum=Current()
      add_flow(mut accum,depth,fx,fy,fz)
      let (ix,iy,iz)=current_impulse(accum,0.014,false)
      let (px,py,pz)=apply_impulses(ix,iy,iz,vx,vy,vz)
      vx=px
      vy=py
      vz=pz
    }
    // Body.update_fluids precedes ai_start_as. The actual shallow
    // FloatGoal gate is false, there is no input or jump.
    let sx=cut_tiny(vx)+0.0
    let sy=cut_tiny(vy)+0.0
    let sz=cut_tiny(vz)+0.0
    x=x+sx
    y=y+sy
    z=z+sz
    distance=distance+f32.nearest((sx*sx+sz*sz).sqrt()*f64(0.6f32))
    vx=sx*f64(0.8f32)
    vy=fluid_falling(if no_gravity {0.0} else {0.08},sy<=0.0,sy*f64(0.8f32))
    vz=sz*f64(0.8f32)
    level.cache.clear()
    _=level.cache.get(0,READ_FULL,true,false)
    _=level.cache.get(0,READ_FULL,true,true)
    println("t {current} {no_gravity} {tick} {x.to_bits()} {y.to_bits()} {z.to_bits()} {vx.to_bits()} {vy.to_bits()} {vz.to_bits()} {distance.to_bits()}")
    show(level.cache,tick)
   }
  }
 }
}

'''
(work/'src/probe.calx').write_text(code)
subprocess.run([sys.argv[2],'run','src/probe.calx'],cwd=work,check=True)
