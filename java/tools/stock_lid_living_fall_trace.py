"""Native CAL-3046 lid strip and deferred fall witness.
Usage: python stock_lid_living_fall_trace.py UPSTREAM CALX WORK"""
import pathlib,subprocess,sys
src=pathlib.Path(sys.argv[1]).resolve()/'src/world'
work=pathlib.Path(sys.argv[3]).resolve();(work/'src').mkdir(parents=True,exist_ok=True)
(work/'calx.toml').write_text('[package]\nname="lid_living_fall"\nversion="0.1.0"\n')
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
 var progress=0.0f32
 for tick in 1..=6{
  let from=progress;progress=(progress+0.1f32).min(1.0f32)
  let b=lid_sweep(0,8,67,8,from,progress)
  let dy=-(b.max_y-b.min_y+0.01)
  println("lid {tick} {from.to_bits()} {progress.to_bits()} {b.min_y.to_bits()} {b.max_y.to_bits()} {dy.to_bits()}")
 }
 // Native move_by_no_fall clips the requested push at the physical
 // farmland top; no call of fall_check yet. A next own movement clips
 // to the same support. The source risen sums both actual movements.
 let from=(8.5,65.12,8.5)
 // Native lid_sweep uses f32 progress deltas promoted to f64.
 let p4=0.4f32
 let p5=p4+0.1f32
 let strip=lid_sweep(0,8,67,8,p4,p5)
 let first=(8.5,from.1-(strip.max_y-strip.min_y+0.01),8.5)
 let to=(8.5,64.9375,8.5)
 var body=Body{fall:4.0}
 println("before {body.fall.to_bits()}")
 println("positions {first.1.to_bits()} {to.1.to_bits()}")
 let moves:List<Movement>=[Movement{from:from,to:first},Movement{from:first,to:to}]
 let fell=body.fall_check(risen(moves))!
 println("land {fell.to_bits()} {body.fall.to_bits()}")
}
'''
(work/'src/probe.calx').write_text(code)
subprocess.run([sys.argv[2],'run','src/probe.calx'],cwd=work,check=True)
