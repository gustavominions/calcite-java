"""Build the scoped Calx control/travel witness from the checked-out native sources.
Usage: python saved_slime_trace.py /path/to/upstream /path/to/calx /tmp/empty-work
The probe stores no represented entity or terrain outside the stated level plane."""
import pathlib, sys, subprocess
src=pathlib.Path(sys.argv[1]).resolve()/'src'
work=pathlib.Path(sys.argv[3]).resolve()
work.mkdir(parents=True,exist_ok=True)
(work/'src').mkdir(exist_ok=True)
for module in ['math','java','random']:
    if not (work/'src'/module).is_dir(): (work/'src'/module).symlink_to(src/module,target_is_directory=True)
(work/'calx.toml').write_text('[package]\nname="slime_witness"\nversion="0.1.0"\n')
def native(file, part):
    text=(src/(file+'.calx')).read_text()
    begin=text.index(part)
    opening=text.index('{',begin)
    depth=1
    for i in range(opening+1,len(text)):
        ch=text[i]
        if ch=='{': depth+=1
        elif ch=='}':
            depth-=1
            if not depth: return text[begin:i+1]
    raise ValueError(part)
c='''module probe
import random.legacy.{LegacyRandom}
import math.mth.{table_sin,table_cos,wrap_degrees}
const MOVE_TO: i32 = 1
const MOVE_WAIT: i32 = 0
struct EntitySound {}
struct Walker { pub movement_speed: f64, pub on_ground: bool }
struct Body {
 pub x: f64=8.5, pub y: f64=64.0, pub z: f64=8.5, pub vx: f64=0.0, pub vy: f64=0.0, pub vz: f64=0.0
 pub xo: f64=8.5, pub yo: f64=64.0, pub zo: f64=8.5, pub y_rot: f32=0.0f32
 pub random: LegacyRandom, pub on_ground: bool=true, pub still: bool=false, pub needs_sync: bool=false
 pub no_blocks: bool=false, pub horizontal_collision: bool=false, pub vertical_collision: bool=false
 pub vertical_below: bool=false, pub support: (i32,i32,i32)?=none, pub fall:f64=0.0, pub last_moves: List<Movement>=[]
}
struct Living {
 pub body: Body, pub xxa: f32=0.0f32, pub yya: f32=0.0f32, pub zza: f32=0.0f32
 pub speed:f32=0.0f32, pub jumping:bool=false, pub no_jump_delay:i32=0, pub y_head_rot:f32=0.0f32, pub y_body_rot:f32=0.0f32
 pub cached_jump_strength:f64=0.42, pub fall_hurt:i32?=none, pub step_heard:usize=0usize
 pub move_dist:f32=0.0f32, pub fly_dist:f32=0.0f32, pub emits_sounds:bool=true, pub emits_events:bool=true, pub last_climbable:i32?=none
}
struct Moves { pub operation:i32=0, pub cube_y_rot:f32, pub speed_modifier:f64=1.0, pub jump_delay:i32=0, pub aggressive:bool=false }
'''
c+=native('random/xoroshiro','pub fn mix_stafford13(')+'\n'+native('world/inside','pub struct Movement {')+'\n'+native('world/movement','pub fn cut_tiny(')+'\n'+native('world/navigation','pub fn rotlerp(')+'\n'+native('world/goals','pub fn reduced_tick_delay(')
c+='\nimpl Living {\nfn show_listener_moved(mut self, heard:usize){self.step_heard=heard}\n'
for function in ['pub fn ai_start_as(','pub fn move_relative(','fn move_relative_by(','pub fn fast_slime_travel(']:
    c+=native('world/living',function)+'\n'
c+='}\nimpl Moves {\n'+native('world/navigation','pub fn cube_tick(')+'\n}\n'
# Original goal selection with no target, golem, water or rider: both nearest-goal rolls on full ticks;
# lifted CubeDirection countdown and CubeJumping set_wanted_movement under exactly their radio guards.
c+='''
pub fn main(){
 for size in [1,2,4] {
  for base in [155i64,901i64] {
    let id=1
    var r=LegacyRandom.new(mix_stafford13(base^1i64))
    _=r.next_long()
    _=r.next_long()
    let born=r.next_float()*360.0f32
    var l=Living {body: Body { random:r }}
    var moves=Moves {cube_y_rot:180.0f32*born/3.1415927f32}
    var left=0
    var way=0.0f32
    var previous=true
    for t in 1..=48 {
        l.body.xo=l.body.x
        l.body.yo=l.body.y
        l.body.zo=l.body.z
        _=l.body.random.next_int_below(1000)
        _=l.ai_start_as(false,true)
        if t<=1 or (t+id)%2==0 {
            _=l.body.random.next_int_below(5)
            _=l.body.random.next_int_below(5)
            if l.body.on_ground {
                left-=1
                if left<=0 {
                    left=reduced_tick_delay(40+l.body.random.next_int_below(60))
                    way=f32.nearest(f64(l.body.random.next_int_below(360)))
                }
                moves.cube_y_rot=way
            }
            moves.operation=MOVE_TO
        }
        let speed=f64(0.2f32+0.1f32*f32.nearest(size))
        let w=Walker {movement_speed:speed,on_ground:l.body.on_ground}
        let (jump,sound)=moves.cube_tick(mut l,w,size,false)
        if sound { _=l.body.random.next_float();_=l.body.random.next_float() }
        l.jumping=jump
        _=l.fast_slime_travel(64,[])
        if l.body.on_ground and not previous {
            let across=(0.52f32*f32.nearest(size))*2.0f32
            var i=0
            while f32.nearest(i)<across*16.0f32 { _=l.body.random.next_float();_=l.body.random.next_float();i+=1 }
            _=l.body.random.next_float();_=l.body.random.next_float()
        }
        previous=l.body.on_ground
        println("{size} {base} {t} {l.body.x.to_bits()} {l.body.y.to_bits()} {l.body.z.to_bits()} {l.body.vx.to_bits()} {l.body.vy.to_bits()} {l.body.vz.to_bits()} {l.body.y_rot.to_bits()} {l.body.on_ground} {l.body.fall.to_bits()} {l.body.random.raw_seed()}")
    }
  }
 }
}
'''
(work/'src/probe.calx').write_text(c)
subprocess.run([sys.argv[2],'run','src/probe.calx'],cwd=work,check=True)
