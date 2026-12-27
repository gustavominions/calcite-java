package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.ScheduledBlockTicks;
import calcite.game.ScheduledBlockTicks.Tick;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.world.ChunkPos;
import calcite.world.LevelData;
import calcite.world.SavedChunkTicks;
import calcite.world.SavedWorldClocks;
import java.util.*;
import static calcite.runtime.TicketedStockReadinessTest.install;

public final class ScheduledReadinessWakeTest {
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final BlockPos AT=new BlockPos(1,64,1);
    private static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
    private static void eq(Object got,Object wanted){
        if(!Objects.equals(got,wanted))throw new AssertionError(got+" != "+wanted);
    }
    private static Object field(Object owner,String name)throws Exception {
        var f=owner.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(owner);
    }

    private static void graphEntries(){
        var entered=new ArrayList<Long>();
        var dm=new ChunkDistanceManager((k,d)->{},entered::add);
        long generation=dm.simulationGeneration(),key=CENTER.pack();
        var ticket=new Ticket(Type.FORCED,32);
        check(dm.addTicket(key,ticket),"source admitted");dm.update();
        eq(entered,List.of(key));eq(dm.simulationGeneration(),generation);
        dm.update();eq(entered,List.of(key));
        dm.removeTicket(key,Type.FORCED,32);dm.update();eq(entered,List.of(key));
        dm.addTicket(key,ticket);dm.update();eq(entered,List.of(key,key));
        dm.simulationDistance(4);eq(dm.simulationGeneration(),generation+1);
        dm.simulationDistance(4);eq(dm.simulationGeneration(),generation+1);
        System.out.println("simulation level32 entry, removal, reentry and explicit generation passed");
    }

    private static void candidateChecks(){
        var q=new ScheduledBlockTicks();
        var at=AT.chunk();q.register(at);q.schedule(new Tick(1,AT,1,0,0));
        int[] calls={0};
        java.util.function.Predicate<BlockPos.ChunkPos> refused=k->{calls[0]++;return false;};
        eq(q.collectReady(1,1,refused,true),List.of());
        for(int i=2;i<102;i++)eq(q.collectReady(i,1,refused,false),List.of());
        eq(calls[0],1);
        eq(q.collectReady(102,1,refused,true),List.of());eq(calls[0],2);
        q.wakeStalled(at);
        eq(q.collectReady(103,1,k->{calls[0]++;return true;},false).size(),1);
        eq(calls[0],3);
        System.out.println("100 idle stalled turns skipped; explicit generation + wake rechecked exactly once each");
    }

    private static void actualOwner()throws Exception {
        var seen=new ArrayList<String>();
        var hooks=new TicketedStockSimulation.Hooks(){
            public void block(ScheduledBlockTicks.Owned t){seen.add("block:"+t.tick().position());}
            public void fluid(ScheduledBlockTicks.Owned t){seen.add("fluid:"+t.tick().position());}
            public void save(BlockPos.ChunkPos chunk,SavedChunkTicks.Queues queues,long time){}
        };
        try(var level=TicketedStockReadinessTest.level()){
            // Only the held centre is loaded first; block body still lacks
            // neighbours and the simulation graph has no block-ticking range.
            try(var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),
                    SavedWorldClocks.load(Optional.empty()),hooks)){
                level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.PREGEN,33))));
                install(level,CENTER);level.settleBetweenTicks();
                sim.tickAt(true,1,0);
                check(sim.scheduleBlock(new Tick(1,AT,2,0,0)),"held block queue");
                check(sim.scheduleFluid(new Tick(2,AT,2,0,0)),"held fluid queue");
                sim.tickAt(true,2,0);eq(seen,List.of());
                eq(((Set<?>)field(field(sim,"blocks"),"stalled")).size(),1);
                eq(((Set<?>)field(field(sim,"fluids"),"stalled")).size(),1);
                long gen=level.scheduledGeneration();
                eq(field(sim,"blockTicksGeneration"),gen);eq(field(sim,"fluidTicksGeneration"),gen);
                sim.tickAt(true,3,0);eq(seen,List.of());
                // Range entry wakes both, but cannot execute a not-yet-published
                // block body. After another failed check, body publication (not
                // another range entry) independently wakes again.
                level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,32))));
                eq(level.scheduledGeneration(),gen);
                check(!level.blocksTicking(CENTER),"not ready before halo");
                eq(((Set<?>)field(field(sim,"blocks"),"stalled")).size(),0);
                eq(((Set<?>)field(field(sim,"fluids"),"stalled")).size(),0);
                sim.tickAt(true,4,0);eq(seen,List.of());
                eq(((Set<?>)field(field(sim,"blocks"),"stalled")).size(),1);
                eq(((Set<?>)field(field(sim,"fluids"),"stalled")).size(),1);
                for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)
                    if(x!=0||z!=0)install(level,new ChunkPos(x,z));
                level.promoteWaitingBodies();level.settleBetweenTicks();
                check(level.blocksTicking(CENTER),"actual stamped body published");
                eq(level.scheduledGeneration(),gen);
                eq(((Set<?>)field(field(sim,"blocks"),"stalled")).size(),0);
                eq(((Set<?>)field(field(sim,"fluids"),"stalled")).size(),0);
                sim.tickAt(true,5,0);
                eq(seen,List.of("block:"+AT,"fluid:"+AT));
                sim.tickAt(true,6,0);eq(seen.size(),2);
            }
            eq(field(level,"scheduledWake"),null); // close released the owner lease
            try(var again=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),
                    SavedWorldClocks.load(Optional.empty()),hooks)){
                check(field(level,"scheduledWake")!=null,"new owner can bind after close");
            }
        }
        System.out.println("actual range entry and independent delayed-body receipt woke both queues, two ordered callbacks");
    }

    public static void main(String[] args)throws Exception{
        graphEntries();candidateChecks();actualOwner();
    }
}
