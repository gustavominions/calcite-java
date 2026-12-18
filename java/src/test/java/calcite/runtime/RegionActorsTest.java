package calcite.runtime;

import java.util.*;
import static calcite.runtime.RegionActors.*;

public final class RegionActorsTest {
    record PassengerTree(String id,int x,List<String> passengers){}
    static final class Items implements Contents<PassengerTree>{
        final List<PassengerTree> live=new ArrayList<>();
        public List<Handoff<PassengerTree>> strays(long self,RegionLayout.Snapshot map){
            var out=new ArrayList<Handoff<PassengerTree>>();
            var it=live.iterator();while(it.hasNext()){
                var item=it.next();var dest=map.owner(0,item.x,0);
                if(dest!=self){out.add(new Handoff<>(dest,item));it.remove();}
            }return out;
        }
        public void adopt(PassengerTree item,long sender){live.add(item);}
    }
    static List<String> replay(int workers){
        var result=new ArrayList<String>();int[] step={0};
        var a=new RegionLayout.Player(1,0,0,0,4,0);
        var b=new RegionLayout.Player(2,0,60,0,4,1);
        var far=new RegionScheduler.Placement(List.of(a,b),List.of());
        var near=new RegionScheduler.Placement(List.of(a,new RegionLayout.Player(2,0,0,0,4,1)),List.of());
        try(var sim=new RegionActors<Items,PassengerTree,String>(workers,Items::new)){
            var work=new Work<Items,PassengerTree,String>(){
                public void packets(Actor<Items,PassengerTree,String> actor){
                    int t=step[0];var c=actor.contents();
                    if(t==0){
                        c.live.add(new PassengerTree("unclaimed",1000,List.of()));
                        c.live.add(new PassengerTree("mount",0,List.of("rider")));
                        c.live.add(new PassengerTree("second",60,List.of()));
                    }
                    if(t==1 && actor.id()<2)
                        actor.handOff(2,new PassengerTree("from"+actor.id(),60,List.of()));
                    if(t==2 && actor.id()==1){
                        for(var item:c.live){result.add(item.id);if(item.id.equals("mount")&&!item.passengers.equals(List.of("rider")))throw new AssertionError();}
                    }
                    if(t==3 && actor.id()==0)for(var item:c.live)result.add("global/"+item.id);
                }
                public void global(List<RegionScheduler.Escalation<String>> cmd,RegionLayout.Snapshot s){}
                public void world(Actor<Items,PassengerTree,String> actor){}
                public RegionScheduler.Placement barrier(){return switch(step[0]){case 0 -> far;case 1 -> near;default -> RegionScheduler.Placement.empty();};}
            };
            for(step[0]=0;step[0]<=3;step[0]++)sim.tick(work);
        }
        return result;
    }
    public static void main(String[] args){
        var result=replay(1);
        var want=List.of("mount","unclaimed","second","from0","from1","global/mount","global/unclaimed","global/second","global/from0","global/from1");
        if(!result.equals(want) || !replay(4).equals(want))throw new AssertionError(result.toString());
        System.out.println("Stateful actor replay passed: handoffs, split/merge, retirement, sender ordering, passenger tree identity");
    }
}
