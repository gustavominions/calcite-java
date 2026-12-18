package calcite.runtime;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class RegionInboxTest {
    private record Empty() implements RegionActors.Contents<Void> {
        public List<RegionActors.Handoff<Void>> strays(long self,RegionLayout.Snapshot ownership){return List.of();}
        public void adopt(Void item,long from){throw new AssertionError("unexpected handoff");}
    }

    private static void eq(Object got,Object want){
        if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);
    }

    // trace from the original Regions barrier and std.mail.Inbox
    private static final String NATIVE="""
        take 1 0 100
        take 2 0 200
        heir 1 0 101
        heir 1 1 103
        heir 1 2 104
        heir 1 0 201
        heir 1 2 202
        heir 1 0 203
        global 0 0 300
        global 0 1 301
        empty
        """;

    private static RegionLayout.Player at(int player,int x){
        return new RegionLayout.Player(player,0,x,0,4,player);
    }

    private static String line(String phase,long id,RegionScheduler.Mail<Integer> mail){
        return phase+" "+id+" "+mail.from()+" "+mail.note();
    }

    private static String replay(int workers){
        var apart=new RegionScheduler.Placement(List.of(at(1,0),at(2,100)),List.of());
        var together=new RegionScheduler.Placement(List.of(at(1,0),at(2,2)),List.of());
        var trace=new ArrayList<String>();
        try(var regions=new RegionActors<Empty,Void,Integer>(workers,Empty::new)){
            var work=new RegionActors.Work<Empty,Void,Integer>(){
                int tick;

                public void packets(RegionActors.Actor<Empty,Void,Integer> actor){
                    long id=actor.id();
                    if(tick==1){
                        if(id==0){
                            actor.send(1,100); actor.send(1,101);
                            actor.send(2,200); actor.send(2,201);
                        }
                        if(id==2)actor.send(2,202);
                    }else if(tick==2){
                        if(id==0)actor.send(2,203);
                        if(id==1){
                            var before=actor.inbox();
                            eq(before,List.of(new RegionScheduler.Mail<>(0L,100),new RegionScheduler.Mail<>(0L,101)));
                            trace.add(line("take",id,actor.nextMail().orElseThrow()));
                            eq(before.size(),2);
                            eq(actor.inbox(),List.of(new RegionScheduler.Mail<>(0L,101)));
                            actor.send(1,103);
                        }
                        if(id==2)actor.send(1,104);
                    }else if(tick==3){
                        if(id==1){
                            for(var mail=actor.nextMail();mail.isPresent();mail=actor.nextMail())
                                trace.add(line("heir",id,mail.orElseThrow()));
                            actor.send(1,301);
                        }
                        if(id==0)actor.send(1000,300);
                    }else if(tick==4&&id==0){
                        for(var mail=actor.nextMail();mail.isPresent();mail=actor.nextMail())
                            trace.add(line("global",id,mail.orElseThrow()));
                    }else if(tick==5&&id==0){
                        eq(actor.inbox(),List.of());
                        eq(actor.nextMail().isEmpty(),true);
                        trace.add("empty");
                    }
                }
                public void global(List<RegionScheduler.Escalation<Integer>> commands,RegionLayout.Snapshot ownership){}
                public void world(RegionActors.Actor<Empty,Void,Integer> actor){
                    if(tick==2&&actor.id()==2)trace.add(line("take",2,actor.nextMail().orElseThrow()));
                }
                public RegionScheduler.Placement barrier(){
                    return switch(tick++){
                        case 0,1 -> apart;
                        case 2 -> together;
                        default -> RegionScheduler.Placement.empty();
                    };
                }
            };
            for(int tick=0;tick<6;tick++)regions.tick(work);
        }
        return String.join("\n",trace)+"\n";
    }

    public static void main(String[] args){
        eq(replay(1),NATIVE);
        String parallel=replay(4);
        eq(parallel,NATIVE);
        if(args.length==1&&args[0].equals("--trace"))System.out.print(parallel);
    }
}
