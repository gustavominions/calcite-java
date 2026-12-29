"""Native CAL-3171 alert replacement of an already-running nearest target goal.
Usage: python stock-nearest-alert-trace.py UPSTREAM CALX WORK [player-alert]
The fixture supplies actual present player/prey and clear/blocked sensing
receipts; this is target-goal continuation, not acquisition or navigation.
"""
import hashlib
import pathlib
import re
import subprocess
import sys
src=pathlib.Path(sys.argv[1]).resolve()/'src/world'
work=pathlib.Path(sys.argv[3]).resolve()
pins={
 'mob.calx':'0831628a5cc15f168f4812786a2e44f84d8f9f39002ff863c2828a7a705d9cef',
 'goals.calx':'76daba77405a97a3520c32d9f6e2b0b72eda4bfc1c0155325d58aa4b2e546440',
 'entities.calx':'4dd82f942b64e4b3f8699b4f7b80ab0de3045f9ecd34eeecfe9c71a16df994dd',
}
for name,digest in pins.items():
 if hashlib.sha256((src/name).read_bytes()).hexdigest()!=digest:raise ValueError(name)
def native(name,part):
 s=(src/name).read_text();a=s.index(part);b=s.index('{',a);d=1
 for i in range(b+1,len(s)):
  if s[i]=='{':d+=1
  elif s[i]=='}':
   d-=1
   if not d:return s[a:i+1]
 raise ValueError(part)
mob='mob.calx'
continuation=native(mob,'fn targeting_continues<B:')
continuation=re.sub(r'^.*?-> bool \{','fn targeting_continues(mut self,g:mut Targeting,lf:i32,players:List<Follower>)->bool{',continuation,count=1)
continuation=continuation.replace('            let me = self.looker()\n','').replace('sees_player(m, f, blocks, mut self.live_ai[0].sensing, me, p)','self.visible')
code='''module fixture
const CREEPER:i32=30
const GOAT:i32=31
struct Body{id:i32=2,x:f64=8.5,y:f64=64.0,z:f64=8.5}
struct Living{body:Body,range:f64=4.0}
impl Living{fn cached_follow_range_val(self,_lf:i32)->f64{return self.range}}
struct Side{team:i32?=none}
pub struct Follower{label:String,id:i32,x:f64,y:f64,z:f64,species:i32=1,spectator:bool=false,dead:bool=false,creative:bool=false,enemy:bool=true,side:Side=Side{}}
pub struct Mob{living:Living,species:i32=1,target:i32?=none,visible:bool=true,prey:List<Follower>}
impl Mob{
 fn followed(self,players:List<Follower>,id:i32)->Follower?{
  for p in players{if p.id==id{return some(p.copy())}}
  for p in self.prey{if p.id==id{return some(p.copy())}}
  return none
 }
 fn target_from(mut self,id:i32?,_had_none:bool){self.target=id} // ordinary zombie, no extra setter effects
 fn golem_refuses(self,p:Follower)->bool{return p.id==self.living.body.id}
 fn get_team(self)->i32?{if self.living.body.id<1{panic("invalid ID")};return none}
'''+ '\n'.join(native(mob,s) for s in [
 'fn target_in(self,','fn without_target(self,','fn set_target(mut self,','pub fn alerted_to(mut self,',
 'fn goals_start_at(self,','fn distance_sqr_to(self, x: f64,'])+'\n'+continuation+'''
}
'''+native(mob,'fn valid_target(players:')+'\n'+native(mob,'fn player_at(players:')+'\n'+native('goals.calx','pub struct Targeting')+'\n'+native('goals.calx','pub fn reduced_tick_delay(')+'''
pub fn main(){
 for scene in 0..2{
  let new=Follower{label:String("resident"),id:3,x:if scene==0{13.5}else{8.5},y:64.0,z:if scene==0{8.5}else{12.0}}
  let player=Follower{label:String("player"),id:100,x:12.0,y:64.0,z:8.5}
  var mob=Mob{living:Living{body:Body{}},target:some(100),prey:[new.copy()]}
  var g=Targeting{must_see:true};var running=true
  let alert=if scene==0{3}else{23}
  let n=if scene==0{5}else{66}
  for tick in 1..=n{
   var players=List<Follower>();if tick<alert{players.push(player.copy())}
   mob.visible=scene==0 or tick==1
   if tick==alert{mob.alerted_to(3,players.copy())}
   // One already-acquired nearest goal before the alert, with no
   // other candidate after it. The source's stop/start phase and
   // native setter preserve the active goal's private sight memory.
   if tick>1 and running and mob.goals_start_at(tick){
    if not mob.targeting_continues(mut g,0,players){mob.target=none;running=false}
   }
   println("{scene}:{tick}:{mob.target ?? 0}:{running}:{g.unseen_ticks}")
  }
 }
}
'''
if len(sys.argv)>4 and sys.argv[4]=='player-alert':
 code=code[:code.index('pub fn main(){')]+'''
pub fn main(){
 for scene in 0..3{
  var mob=Mob{living:Living{body:Body{x:5.5,y:64.0,z:5.5},range:1.0},prey:[]}
  let invalid=if scene==0{71}else{7}
  for tick in 1..=invalid+1{
   let player=Follower{label:String("player"),id:100,x:11.5,y:64.0,z:7.5,
     creative:scene==1 and tick>=invalid,dead:scene==2 and tick>=invalid}
   var players=List<Follower>()
   if tick>=3 and (scene!=0 or tick<invalid){players.push(player)}
   if tick==3{
    mob.alerted_to(100,players.copy())
    // The distinct active native goal would refuse this range.
    var owned=Mob{living:mob.living,target:mob.target,prey:[]}
    var g=Targeting{must_see:true}
    if owned.goals_start_at(4) and owned.targeting_continues(mut g,0,players.copy()){panic("not a distant direct alert")}
   }
   // Direct setTarget has no running TargetGoal and thus no
   // targeting_continues invocation. Read current native target_in;
   // actual personal range and sensing never acquire this player.
   mob.visible=tick<4
   let target=if let p=mob.target_in(players){p.id}else{0}
   println("{scene}:{tick}:{target}")
  }
 }
}
'''
(work/'src').mkdir(parents=True,exist_ok=True)
(work/'calx.toml').write_text('[package]\nname="stock_nearest_alert"\nversion="0.1.0"\n')
(work/'src/fixture.calx').write_text(code)
subprocess.run([sys.argv[2],'run','src/fixture.calx'],cwd=work,check=True)
