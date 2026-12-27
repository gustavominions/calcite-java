package calcite.game;

import calcite.game.BlockPos.ChunkPos;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.game.ScheduledBlockTicks.Tick;
import java.util.*;

public final class ScheduledLooseSweepTest {
    private static ChunkPos c(int x){return new ChunkPos(x,0);}
    private static BlockPos p(ChunkPos chunk,int local){return new BlockPos(chunk.x()*16+(local&15),64,local>>>4);}
    private static Saved saved(ChunkPos target,int delay){return new Saved(1,p(target,0),delay,0);}
    private static void eq(Object got,Object wanted){if(!Objects.equals(got,wanted))throw new AssertionError(got+" != "+wanted);}
    private static Object field(Object owner,String name)throws Exception{
        var f=owner.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(owner);
    }

    /** Current native idle_ticks_release_only_the_container_index, including
     * the real deferred sweep (not an explicit collection workaround). */
    private static void deferredIdle()throws Exception{
        var q=new ScheduledBlockTicks();var home=c(0);var far=c(64);var moved=c(2);
        q.register(home,List.of(saved(moved,5)));q.register(far);q.unpack(home,0);
        q.unload(home,0);q.shrinkIdle();eq(q.loaded(far),true);
        q.unload(far,0);
        eq(q.prepareDue(5,false),Set.of());
        q.shrinkIdle();q.shrinkIdle();
        eq(q.nextTicks(),List.of(Map.entry(moved.pack(),5L)));
        eq(field(q,"looseAt"),5L);eq(field(q,"sweepAt"),5L);
        q.register(far);
        eq(q.nextTicks(),List.of());eq(field(q,"sweepAt"),null);
        eq(field(field(q,"containers"),"grid"),null);
        q.register(home);
        eq(q.loaded(home),true);eq(q.loaded(far),true);eq(q.loaded(moved),false);
    }

    private static void futureOrphans()throws Exception{
        var q=new ScheduledBlockTicks();
        q.register(c(0),List.of(saved(c(2),5)));q.unpack(c(0),0);
        q.register(c(1),List.of(saved(c(3),9)));q.unpack(c(1),0);
        q.unload(c(0),0);q.unload(c(1),0);
        eq(q.prepareDue(5,false),Set.of());eq(q.nextTicks().size(),2);
        q.register(c(64)); // this unrelated add must settle only the earlier stale row
        eq(q.nextTicks(),List.of(Map.entry(c(3).pack(),9L)));eq(field(q,"looseAt"),9L);
        eq(q.prepareDue(8,false),Set.of());eq(field(q,"sweepAt"),null);
        eq(q.prepareDue(9,false),Set.of());eq(field(q,"sweepAt"),9L);
        q.schedule(new Tick(3,p(c(64),0),10,0,0));
        eq(q.nextTicks(),List.of(Map.entry(c(64).pack(),10L)));
        eq(q.collect(10,1,Set.of(c(64))).size(),1);
    }

    private static void retimeStalledAndLoose()throws Exception{
        var q=new ScheduledBlockTicks();
        var target=c(1);var owner=c(0);var live=c(64);var future=c(65);
        q.register(target);q.schedule(new Tick(2,p(target,1),20,0,0));
        q.register(owner,List.of(saved(target,5)));q.unpack(owner,0);
        eq(q.prepareDue(5,false),Set.of());
        eq(q.nextTicks(),List.of(Map.entry(target.pack(),20L)));
        // A new ordinary due row at an unrelated key must not be consumed by settle.
        q.register(live);q.schedule(new Tick(3,p(live,0),5,0,0));
        q.register(future);q.schedule(new Tick(4,p(future,0),5,0,0));
        eq(q.collect(5,1,Set.of(live),false).stream().map(ScheduledBlockTicks.Owned::chunk).toList(),List.of(live));
        eq(q.collect(5,1,Set.of(future),false),List.of()); // stalled stays stalled
        q.wakeStalled(future);
        eq(q.collect(5,1,Set.of(future),false).stream().map(ScheduledBlockTicks.Owned::chunk).toList(),List.of(future));
        eq(q.collect(20,1,Set.of(target),false).size(),1);
        eq(q.count(owner),1);eq(q.nextTicks(),List.of());
    }

    private static void compactStalled(){
        var q=new ScheduledBlockTicks();var stalled=c(-65);var crowded=c(64);
        q.register(stalled);q.schedule(new Tick(1,p(stalled,0),0,0,0));
        eq(q.collect(0,1,Set.of(),false),List.of());
        q.register(crowded);
        // Ever-earlier heads force repeated alarm compaction while one unrelated
        // due key is asleep. It must stay deferred until specifically awakened.
        for(int i=0;i<256;i++)q.schedule(new Tick(2,p(crowded,i),1000-i,0,i));
        eq(q.collect(0,1,Set.of(stalled),false),List.of());
        q.wakeStalled(stalled);
        eq(q.collect(0,1,Set.of(stalled),false).size(),1);
        eq(q.count(crowded),256);
        eq(q.collect(2000,300,Set.of(crowded),false).size(),256);
        eq(q.count(),0L);
    }

    private static void liveReadinessCut()throws Exception{
        // Exercise the same predicate path used by TicketedStockSimulation,
        // not merely the standalone rig's eager collect.
        var q=new ScheduledBlockTicks();var absent=c(2);var held=c(64);
        q.register(c(0),List.of(saved(absent,5)));q.unpack(c(0),0);q.unload(c(0),0);
        q.register(held);q.schedule(new Tick(3,p(held,0),5,0,0));
        for(int i=0;i<256;i++)q.register(c(1000+i)); // held but never due
        var asked=new ArrayList<ChunkPos>();
        eq(q.collectReady(4,3,k->{asked.add(k);return true;}),List.of());
        eq(asked,List.of());
        eq(q.collectReady(5,3,k->{asked.add(k);return false;}),List.of());
        eq(asked,List.of(held));eq(field(q,"sweepAt"),5L);
        eq(q.nextTicks().size(),2); // no callback ready, native defers the sweep
        q.register(c(2000)); // settle stale row before this later admission
        eq(q.nextTicks(),List.of(Map.entry(held.pack(),5L)));
        eq(q.collectReady(6,3,k->{asked.add(k);return true;}).size(),1);
        eq(asked,List.of(held,held));eq(q.nextTicks(),List.of());
    }

    public static void main(String[]args)throws Exception{
        deferredIdle();futureOrphans();retimeStalledAndLoose();compactStalled();liveReadinessCut();
        System.out.println("native staged loose sweep: idle storage preserved, mutation settles stale rows, future stale rows retained, live callbacks/stalls and alarm compaction correct");
    }
}
