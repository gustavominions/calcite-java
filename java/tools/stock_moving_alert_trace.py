"""CAL-3171 native zombie alert target identity reference; actual mob target
functions with a minimal current Follower host, not a synthetic path oracle.
Usage: python stock_moving_alert_trace.py UPSTREAM CALX WORK"""
import pathlib,subprocess,sys
src=pathlib.Path(sys.argv[1]).resolve()/'src/world/mob.calx'
work=pathlib.Path(sys.argv[3]).resolve();(work/'src').mkdir(parents=True,exist_ok=True)
(work/'calx.toml').write_text('[package]\nname="moving_alert_target"\nversion="0.1.0"\n')
text=src.read_text()
def native(part):
    a=text.index(part);b=text.index('{',a);depth=1
    for j in range(b+1,len(text)):
        if text[j]=='{':depth+=1
        elif text[j]=='}':
            depth-=1
            if not depth:return text[a:j+1]
    raise ValueError(part)
code='''module probe
const CREEPER:i32=12
const GOAT:i32=13
struct Follower{pub id:i32,pub species:i32=1,pub x:f64=0.0,pub dead:bool=false,pub creative:bool=false,pub spectator:bool=false,pub enemy:bool=true,pub label:String=String()}
struct Mob{pub species:i32=1,pub target:i32?=none,pub prey:List<Follower>=List<Follower>()}
impl Mob{
 fn followed(self,players:List<Follower>,id:i32)->Follower?{
  if let at=player_at(players,id){return some(players[at].copy())}
  if let at=player_at(self.prey,id){return some(self.prey[at].copy())}
  return none
 }
 fn target_from(mut self,id:i32?,_had_none:bool){self.target=id}
'''
for part in ['fn target_in(self, players:', 'fn without_target(self, players:', 'fn set_target(mut self, id:', 'pub fn alerted_to(mut self, id:']:
    code+=native(part)+'\n'
code+='}\n'
for part in ['fn valid_target(players:', 'fn player_at(players:']:
    code+=native(part)+'\n'
code+='''
fn show(m:Mob,n:i32){
 let t=m.target_in([]);println("{n} {if let f=t { f.id } else { 0 }}")
}
pub fn main(){
 var mob=Mob{};
 let hunted=Follower{id:3,x:8.0}
 let next=Follower{id:5,x:9.0}
 // Entities.alert_others refreshes hunted then hurter before alerted_to.
 show(mob,0)
 mob.prey=[hunted.copy()]
 mob.alerted_to(3,[]);show(mob,1)
 mob.prey=[Follower{id:3,x:10.0}]
 show(mob,2)
 mob.prey=[Follower{id:3,x:11.0},next.copy()]
 mob.alerted_to(5,[]);show(mob,3)
 mob.prey=[Follower{id:3,x:11.0,dead:true},next.copy()]
 show(mob,4)
 mob.alerted_to(5,[]);show(mob,5)
}
'''
(work/'src/probe.calx').write_text(code)
subprocess.run([sys.argv[2],'run','src/probe.calx'],cwd=work,check=True)
