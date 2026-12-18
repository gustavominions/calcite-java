package calcite.runtime;

import java.util.ArrayList;
import java.util.List;

import static calcite.runtime.RegionScheduler.*;
import static calcite.runtime.RuntimeTest.eq;

public final class RegionEscalationTest {
    private static RegionLayout.Player at(int id,int x){
        return new RegionLayout.Player(id,0,x,0,4,id);
    }

    private static Escalation<String> command(long seq,long actor,String value){
        return new Escalation<>(seq,actor,value);
    }

    private static void replay(int workers,boolean viaTicket){
        var ticket=new RegionLayout.Ticket(0,50,0,1);
        var tickets=viaTicket?List.of(ticket):List.<RegionLayout.Ticket>of();
        var apart=new Placement(List.of(at(1,0),at(2,50),at(3,200)),tickets);
        var joined=new Placement(viaTicket?List.of(at(1,36),at(3,200)):
                List.of(at(1,0),at(2,2),at(3,200)),tickets);
        var calls=new ArrayList<List<Escalation<String>>>();
        int[] tick={0};
        try(var scheduler=new RegionScheduler<String>(workers)){
            var work=new Work<String>(){
                public void packets(Turn<String> t){
                    if(tick[0]==2&&t.actor()==1)t.escalate(15,"next packet");
                }
                public void global(List<Escalation<String>> ordered,RegionLayout.Snapshot layout){
                    calls.add(ordered);
                }
                public void world(Turn<String> t){
                    if(tick[0]==1){
                        if(t.actor()==1)t.escalate(15,"survivor");
                        if(t.actor()==2){
                            t.escalate(12,"retired first");
                            t.escalate(15,"retired second");
                            t.escalate(-1L,"unsigned last");
                        }
                        if(t.actor()==3)t.escalate(15,"separate");
                    }
                    if(tick[0]==2&&t.actor()==1)t.escalate(30,"after leave");
                }
                public Placement barrier(){
                    return switch(tick[0]){
                        case 0 -> apart;
                        case 1 -> joined;
                        default -> Placement.empty();
                    };
                }
            };
            for(tick[0]=0;tick[0]<5;tick[0]++)scheduler.tick(work);
        }
        eq(calls,List.of(List.of(),List.of(),
                List.of(command(12,1,"retired first"),command(15,1,"survivor"),
                        command(15,1,"retired second"),command(15,1,"next packet"),
                        command(15,3,"separate"),command(-1L,1,"unsigned last")),
                List.of(command(30,0,"after leave")),List.of()));
    }

    public static void main(String[] args){
        for(int workers:new int[]{1,4})for(boolean tickets:new boolean[]{false,true})replay(workers,tickets);
        System.out.println("Region escalations survive the world barrier, actor merges and ticket/player departures");
    }
}
