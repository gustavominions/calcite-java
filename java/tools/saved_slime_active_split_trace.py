"""Build native active split, immobile travel and pair-push kernel from source.
Usage: python saved_slime_active_split_trace.py /path/to/upstream /path/to/calx /tmp/empty-work
The probe stores no represented entity or terrain outside the stated level plane.
Pass --group-seams for ordered active groups across held flat chunk corners;
--group-seams-high repeats at surface 288 to cross the native cold top guard."""
import pathlib, sys, subprocess
src=pathlib.Path(sys.argv[1]).resolve()/'src'
work=pathlib.Path(sys.argv[3]).resolve()
group_high='--group-seams-high' in sys.argv[4:]
group_seams=group_high or '--group-seams' in sys.argv[4:]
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
c+='\n'+native('world/body','pub fn insecure_uuid(')+'\n'+native('world/body','pub fn push_between(')+'\n'
c+="""
struct Actor {
    l: Living
    moves: Moves
    id: i32
    dir: i32=0
    way: f32=0.0f32
    previous: bool=false
}
fn landed(l: mut Living, previous: bool, size: i32){
    if l.body.on_ground and not previous {
        let across=(0.52f32*f32.nearest(size))*2.0f32
        var i=0
        while f32.nearest(i)<across*16.0f32 { _=l.body.random.next_float();_=l.body.random.next_float();i+=1 }
        _=l.body.random.next_float();_=l.body.random.next_float()
    }
}
fn step(a: mut Actor, t: i32,size:i32){
    a.l.body.xo=a.l.body.x;a.l.body.yo=a.l.body.y;a.l.body.zo=a.l.body.z
    _=a.l.body.random.next_int_below(1000)
    _=a.l.ai_start_as(false,true)
    if t<=1 or (t+a.id)%2==0 {
        _=a.l.body.random.next_int_below(5)
        _=a.l.body.random.next_int_below(5)
        if a.l.body.on_ground {
            a.dir-=1
            if a.dir<=0 {
                a.dir=reduced_tick_delay(40+a.l.body.random.next_int_below(60))
                a.way=f32.nearest(f64(a.l.body.random.next_int_below(360)))
            }
            a.moves.cube_y_rot=a.way
        }
        a.moves.operation=MOVE_TO
    }
    let w=Walker {movement_speed:f64(0.2f32+0.1f32*f32.nearest(size)),on_ground:a.l.body.on_ground}
    let (jump,sound)=a.moves.cube_tick(mut a.l,w,size,false)
    if sound { _=a.l.body.random.next_float();_=a.l.body.random.next_float() }
    a.l.jumping=jump
    _=a.l.fast_slime_travel(64,[])
    landed(mut a.l,a.previous,size)
    a.previous=a.l.body.on_ground
}
fn overlaps(a:Actor,b:Actor,width:f64)->bool{
    let h=width/2.0
    return a.l.body.x-h<b.l.body.x+h and a.l.body.x+h>b.l.body.x-h and a.l.body.z-h<b.l.body.z+h and a.l.body.z+h>b.l.body.z-h and a.l.body.y<b.l.body.y+width and a.l.body.y+width>b.l.body.y
}
pub fn main(){
 for size in [2,4] {
  for base in [155i64,901i64,1098i64] {
    var r=LegacyRandom.new(mix_stafford13(base^1i64))
    _=insecure_uuid(mut r);_=r.next_float()
    let pitch=(r.next_float()-r.next_float())*0.2f32+1.0f32
    var p=Living {body: Body { random:r,vx:-f64(0.4f32),vy:0.4 }}
    var previous=true
    for t in 1..=19 {
        p.body.xo=p.body.x;p.body.yo=p.body.y;p.body.zo=p.body.z
        _=p.ai_start_as(true,true)
        _=p.fast_slime_travel(64,[])
        landed(mut p,previous,size);previous=p.body.on_ground
        println("p {size} {base} {t} {p.body.x.to_bits()} {p.body.y.to_bits()} {p.body.z.to_bits()} {p.body.vx.to_bits()} {p.body.vy.to_bits()} {p.body.vz.to_bits()} {p.body.on_ground} {p.body.fall.to_bits()} {p.body.random.raw_seed()} {pitch.to_bits()}")
    }
    let spacing=0.52f32*f32.nearest(size)/2.0f32
    let count=2+p.body.random.next_int_below(3)
    let child_size=size/2
    var actors=List<Actor>()
    for n in 0..count {
        let i=n+2
        let xd=(f32.nearest(n%2)-0.5f32)*spacing
        let zd=(f32.nearest(n/2)-0.5f32)*spacing
        let yaw=p.body.random.next_float()*360.0f32
        var child=LegacyRandom.new(mix_stafford13(base^i64(i)))
        let (hi,lo)=insecure_uuid(mut child)
        let born=child.next_float()*360.0f32
        let x=p.body.x+f64(xd);let y=p.body.y+0.5;let z=p.body.z+f64(zd)
        let a=Actor {id:i,l:Living {body:Body {random:child,x:x,y:y,z:z,y_rot:yaw,on_ground:false}},moves:Moves {cube_y_rot:180.0f32*born/3.1415927f32}}
        actors.push(a)
        println("c {size} {base} {i} {hi} {lo} {x.to_bits()} {y.to_bits()} {z.to_bits()} {yaw.to_bits()} {child.raw_seed()}")
    }
    let w=f64(0.52f32*f32.nearest(child_size))
    var pushes=0
    for t in 1..=16 {
        for i in 0..actors.len(){
            step(mut actors[i],t,child_size)
            for j in 0..actors.len(){
                if i!=j and overlaps(actors[i],actors[j],w){
                    if let (x,z)=push_between(actors[j].l.body.x,actors[j].l.body.z,actors[i].l.body.x,actors[i].l.body.z){
                        pushes+=1
                        actors[j].l.body.vx-=x;actors[j].l.body.vz-=z
                        actors[i].l.body.vx+=x;actors[i].l.body.vz+=z
                    }
                }
            }
        }
        for a in actors {
            let l=a.l.copy()
            println("t {size} {base} {t} {a.id} {l.body.x.to_bits()} {l.body.y.to_bits()} {l.body.z.to_bits()} {l.body.vx.to_bits()} {l.body.vy.to_bits()} {l.body.vz.to_bits()} {l.body.y_rot.to_bits()} {l.body.on_ground} {l.body.fall.to_bits()} {l.body.random.raw_seed()}")
        }
    }
    println("n {size} {base} {pushes}")
  }
 }
}
"""
if group_seams:
    c=c[:c.index('pub fn main(){')]
    # Native found_over: signed X, nonnegative then negative Z, section
    # arrival order. The group has one height section and no other entities.
    c=c.replace('    previous: bool=false\n','    previous: bool=false\n    arrival: i32=0\n')
    c+="""
fn col(d:f64)->i32 { return i32.saturate(d.floor()) >> 4 }
pub fn main(){
 for size in [2,4] {
  for base in [155i64,901i64] {
    let corner=if base==155i64 { 16.0 } else { -16.0 }
    var actors=List<Actor>()
    for id in 1..=4 {
        let sx=if id==1 or id==3 { 1.0 } else { -1.0 }
        let sz=if id==1 or id==2 { 1.0 } else { -1.0 }
        let x=corner+sx*0.2;let z=corner+sz*0.2
        var r=LegacyRandom.new(mix_stafford13(base^i64(id)))
        _=insecure_uuid(mut r)
        let born=r.next_float()*360.0f32
        actors.push(Actor {id:id,l:Living {body:Body {random:r,x:x,z:z,xo:x,zo:z,vx:-sx*0.32,vz:-sz*0.32}},moves:Moves {cube_y_rot:180.0f32*born/3.1415927f32},previous:true,arrival:id})
    }
    let w=f64(0.52f32*f32.nearest(size))
    var arrivals=4
    var pushes=0
    var transfers=0
    for t in 1..=16 {
        for i in 0..actors.len(){
            let ox=col(actors[i].l.body.x);let oz=col(actors[i].l.body.z)
            step(mut actors[i],t,size)
            if ox!=col(actors[i].l.body.x) or oz!=col(actors[i].l.body.z) {
                arrivals+=1;actors[i].arrival=arrivals;transfers+=1
            }
            var candidates=List<usize>()
            for j in 0..actors.len(){
                if i!=j and overlaps(actors[i],actors[j],w) {candidates.push(j)}
            }
            candidates.sort_by_key(|j| (col(actors[j].l.body.x),col(actors[j].l.body.z)<0,col(actors[j].l.body.z),actors[j].arrival))
            for j in candidates {
                if let (x,z)=push_between(actors[j].l.body.x,actors[j].l.body.z,actors[i].l.body.x,actors[i].l.body.z){
                    pushes+=1
                    actors[j].l.body.vx-=x;actors[j].l.body.vz-=z
                    actors[i].l.body.vx+=x;actors[i].l.body.vz+=z
                }
            }
        }
        for a in actors {
            let l=a.l.copy()
            println("t {size} {base} {t} {a.id} {l.body.x.to_bits()} {l.body.y.to_bits()} {l.body.z.to_bits()} {l.body.vx.to_bits()} {l.body.vy.to_bits()} {l.body.vz.to_bits()} {l.body.y_rot.to_bits()} {l.body.on_ground} {l.body.fall.to_bits()} {l.body.random.raw_seed()}")
        }
    }
    println("n {size} {base} {pushes} {transfers}")
  }
 }
}
"""
if group_high:
    c=c.replace('y: f64=64.0','y: f64=288.0').replace('yo: f64=64.0','yo: f64=288.0').replace('fast_slime_travel(64,','fast_slime_travel(288,')
(work/'src/probe.calx').write_text(c)
subprocess.run([sys.argv[2],'run','src/probe.calx'],cwd=work,check=True)
