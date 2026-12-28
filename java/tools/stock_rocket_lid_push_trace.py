"""Native CAL-3046 lid strip and deferred fall witness.
Usage: python stock_rocket_lid_push_trace.py UPSTREAM CALX WORK"""
import pathlib,subprocess,sys
src=pathlib.Path(sys.argv[1]).resolve()/'src/world'
work=pathlib.Path(sys.argv[3]).resolve();(work/'src').mkdir(parents=True,exist_ok=True)
(work/'calx.toml').write_text('[package]\nname="rocket_lid_push"\nversion="0.1.0"\n')
def native(file,part):
    s=(src/(file+'.calx')).read_text();a=s.index(part);b=s.index('{',a);d=1
    for j in range(b+1,len(s)):
        if s[j]=='{':d+=1
        elif s[j]=='}':
            d-=1
            if not d:return s[a:j+1]
    raise ValueError(part)
code='''module probe
struct Aabb {pub min_x:f64,pub min_y:f64,pub min_z:f64,pub max_x:f64,pub max_y:f64,pub max_z:f64}
fn step_x(_f:i32)->i32{return 0}
fn step_y(_f:i32)->i32{return -1}
fn step_z(_f:i32)->i32{return 0}
pub struct Movement {pub from:(f64,f64,f64),pub to:(f64,f64,f64),pub asked:(f64,f64,f64)?=none}
struct Body {pub fall:f64,pub on_ground:bool=true}
impl Body {
 fn accumulate_fall(mut self,dy:f64){if dy<0.0{self.fall-=dy}}
 fn reset_fall(mut self){self.fall=0.0}
'''+native('body','pub fn fall_check(mut self, my: f64)')+'''
}
'''+native('containers','fn lid_sweep(')+'\n'+native('inside','pub fn risen(')+'''
pub fn main(){
 var p=0.0f32
 var before=(8.6,66.12,8.5)
 let initial=before
 var moves=List<Movement>()
 for _tick in 1..=8{
  let from=p;p=(p+0.1f32).min(1.0f32)
  let strip=lid_sweep(0,8,67,8,from,p)
  if before.1<strip.max_y and before.1+0.25>strip.min_y{
   let at=(before.0,(before.1-(strip.max_y-strip.min_y+0.01)).max(65.9375),before.2)
   moves.push(Movement{from:before,to:at})
   before=at
  }
 }
 // Native Thrown.rocket_move uses final_moves; its restored upward
 // requested velocity is 0.04 after the prior neutral restitution.
 let after=(before.0,before.1+0.04,before.2)
 moves.push(Movement{from:before,to:after})
 var body=Body{fall:4.0,on_ground:false}
 let dy=risen(moves)
 let fell=body.fall_check(dy)
 println("{initial.1.to_bits()} {before.1.to_bits()} {after.1.to_bits()} {dy.to_bits()} {body.fall.to_bits()} {fell==none}")
}

'''
(work/'src/probe.calx').write_text(code)
subprocess.run([sys.argv[2],'run','src/probe.calx'],cwd=work,check=True)
