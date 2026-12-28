"""Native CAL-3046 piston push distance, per-turn limit and immediate fall witness.
Usage: python stock_mixed_piston_push_trace.py UPSTREAM CALX WORK"""
import pathlib,subprocess,sys
src=pathlib.Path(sys.argv[1]).resolve()/'src/world'
work=pathlib.Path(sys.argv[3]).resolve();(work/'src').mkdir(parents=True,exist_ok=True)
(work/'calx.toml').write_text('[package]\nname="mixed_piston_push"\nversion="0.1.0"\n')
def native(file,part):
    s=(src/(file+'.calx')).read_text();a=s.index(part);b=s.index('{',a);d=1
    for j in range(b+1,len(s)):
        if s[j]=='{':d+=1
        elif s[j]=='}':
            d-=1
            if not d:return s[a:j+1]
    raise ValueError(part)
code='''module probe
pub struct Aabb {pub min_x:f64,pub min_y:f64,pub min_z:f64,pub max_x:f64,pub max_y:f64,pub max_z:f64}
impl Aabb {
 pub fn intersects(self,x0:f64,y0:f64,z0:f64,x1:f64,y1:f64,z1:f64)->bool{
  return self.min_x<x1 and self.max_x>x0 and self.min_y<y1 and self.max_y>y0 and self.min_z<z1 and self.max_z>z0
 }
}
const DOWN:i32=0
const UP:i32=1
const NORTH:i32=2
const SOUTH:i32=3
const WEST:i32=4
const EAST:i32=5
fn step_x(_f:i32)->i32{return 0}
fn step_y(_f:i32)->i32{return -1}
fn step_z(_f:i32)->i32{return 0}
pub struct PistonPush{pub x:i32,pub y:i32,pub z:i32,pub current:f64,pub facing:i32,pub movement:i32,pub delta:f64}
struct Body {pub fall:f64,pub on_ground:bool=true,pub piston_time:i64=-1,pub piston_deltas:(f64,f64,f64)=(0.0,0.0,0.0)}
impl Body{
 fn accumulate_fall(mut self,dy:f64){if dy<0.0{self.fall-=dy}}
 fn reset_fall(mut self){self.fall=0.0}
'''+native('body','pub fn fall_check(mut self, my: f64)')+'\n'+native('body','pub fn piston_limit(')+'''
}
'''+native('body','fn clamp_piston(')+'\n'+native('pistons','fn placed_at(')+'\n'+native('pistons','fn movement_area(')+'\n'+native('pistons','fn movement_out(')+'\n'+native('pistons','pub fn push_by(')+'''
pub fn main(){
 let p=PistonPush{x:8,y:66,z:8,current:-0.5,facing:DOWN,movement:DOWN,delta:0.5}
 let shape:List<Aabb>=[Aabb{min_x:0.0,min_y:0.0,min_z:0.0,max_x:1.0,max_y:1.0,max_z:1.0}]
 for living in [false,true,false]{
  let feet=if living{64.96}else{65.96}
  let x=if living{8.6}else{7.95}
  let w=if living{f64(0.9f32)}else{0.25}
  let h=if living{f64(1.4f32)}else{0.25}
  let eb=Aabb{min_x:x-w/2.0,min_y:feet,min_z:8.5-w/2.0,max_x:x+w/2.0,max_y:feet+h,max_z:8.5+w/2.0}
  let delta=push_by(shape,p,eb)!
  var body=Body{fall:if living{4.0}else{2.0}}
  let (_,dy,_)=body.piston_limit(0.0,-delta,0.0,0)!
  let actual=if living{64.9375-feet}else{65.9375-feet}
  let fell=body.fall_check(actual)!
  println("{delta.to_bits()} {dy.to_bits()} {actual.to_bits()} {fell.to_bits()} {body.fall.to_bits()}")
 }
}

'''
(work/'src/probe.calx').write_text(code)
subprocess.run([sys.argv[2],'run','src/probe.calx'],cwd=work,check=True)
