package calcite.runtime;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class WholeRegionsTest {
    private static void eq(Object got,Object want) {
        if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);
    }

    private static RegionLayout.Player at(int id,int dim,int x) {
        return new RegionLayout.Player(id,dim,x,0,6,id*2);
    }

    private static final class Live {
        final RegionCounters.IdBlock ids=RegionCounters.IdBlock.alone(41);
        final ArrayList<String> trace=new ArrayList<>();
        int attempt;
        Thread owner;
        int id() {
            eq(Thread.currentThread(),owner);
            return ids.take();
        }
    }

    private static void owner(RegionLayout.Ownership o) {
        for(int dim=0;dim<4;dim++){
            eq(o.owner(dim,100000,-100000),1L);
            eq(o.regionsIn(dim),List.of(1L));
            eq(o.sole(dim).orElseThrow(),1L);
        }
        eq(o.soleRegion().orElseThrow(),1L);
        eq(o.hasOtherDimRegions(0),false);
        eq(o.ownsChunkBox(8,1,Integer.MIN_VALUE,Integer.MIN_VALUE,Integer.MAX_VALUE,Integer.MAX_VALUE),true);
        eq(o.ownsChunkBox(8,0,0,0,0,0),false);
        eq(o.distanceToOtherRegionSquared(0,1,5,5).isEmpty(),true);
        eq(o.distanceToOutsideSquared(0,1,5,5).isEmpty(),true);
        eq(o.distanceToOutsideSquared(0,0,5,5).orElseThrow(),0.0);
    }

    // trace from the pinned original Regions.whole, WholeTick and TickRate
    private static final String NATIVE = """
        p 1 42 false true
        p 2 43 false true
        p 3 44 false true
        g 3 45 true true
        w 3 46
        b 3 47 4 3 1 1
        p 4 48 true true
        g 4 49 true false
        w 4 50
        b 4 51 3 3 1 1
        p 5 52 true false
        g 5 53 false false
        w 5 54
        b 5 55 3 3 1 1
        p 6 56 false false
        g 6 57 true false
        w 6 58
        b 6 59 0 0 0 1
        complete 4
        """;

    public static void main(String[] args) throws Exception {
        var rate=new TickRate();
        rate.setFrozen(true);
        rate.tick();
        eq(rate.step(2),true);
        var live=new Live();
        var loop=new TickLoop[1];
        var route=new WholeRegions<?>[1];
        var stable=new WholeRegions.View[1];
        var regions=new WholeRegions<>(live,new WholeRegions.Work<Live>(){
            public boolean packets(Live s,long now){
                if(++s.attempt==1)s.owner=Thread.currentThread();
                eq(now,s.attempt*50_000_000L);
                s.trace.add("p "+s.attempt+" "+s.id()+" "+rate.runs()+" "+rate.stepping());
                if(s.attempt<=3)eq(route[0].view().players(),List.of());
                if(s.attempt<3)return false; // paused, then waiting on respawn
                if(s.attempt==6)rate.setFrozen(false);
                return true;
            }
            public void global(Live s,long now){
                s.trace.add("g "+s.attempt+" "+s.id()+" "+rate.runs()+" "+rate.stepping());
            }
            public void world(Live s,long now){
                s.trace.add("w "+s.attempt+" "+s.id());
            }
            public RegionScheduler.Placement barrier(Live s){
                eq(Thread.currentThread(),s.owner);
                if(s.attempt==6)return RegionScheduler.Placement.empty();
                int far=s.attempt==3?600:4;
                return new RegionScheduler.Placement(List.of(at(9,0,far),at(4,1,0),at(3,0,0)),
                    List.of(new RegionLayout.Ticket(2,-300,400,1),new RegionLayout.Ticket(2,-300,400,2)));
            }
            public void finish(Live s,long now){
                var view=route[0].view();
                owner(view.ownership());
                if(s.attempt<6){
                    eq(view.players().stream().map(RegionLayout.Player::id).toList(),List.of(3,4,9));
                    eq(view.players().stream().map(RegionLayout.Player::slot).toList(),List.of(6,8,18));
                    eq(view.tickets(),List.of(new RegionLayout.Ticket(2,-300,400,2)));
                    eq(view.layout().regionOfPlayer(3)==view.layout().regionOfPlayer(9),s.attempt!=3);
                    eq(view.layout().owner(8,100000,-100000),0L);
                }
                if(s.attempt==4)stable[0]=view;
                if(s.attempt==5)eq(view,stable[0]);
                s.trace.add("b "+s.attempt+" "+s.id()+" "+view.layout().regions().size()+" "+
                    view.players().size()+" "+view.tickets().size()+" "+view.ownership().owner(8,100000,-100000));
                if(s.attempt==6)loop[0].requestStop();
            }
        });
        route[0]=regions;
        owner(regions.view().ownership());
        long[] clock={0};
        loop[0]=new TickLoop(rate,regions,warning->{throw new AssertionError(warning);},
            ()->clock[0],duration->clock[0]+=duration);
        try(var running=loop[0]){
            running.start();
            running.awaitStopped();
            if(running.failure().isPresent())throw new AssertionError(running.failure().orElseThrow());
            live.trace.add("complete "+running.completedTicks());
        }
        String trace=String.join("\n",live.trace)+"\n";
        eq(trace,NATIVE);
        if(args.length==1&&args[0].equals("--trace"))System.out.print(trace);
    }
}
