package calcite.runtime;

import calcite.game.BlockPos.ChunkPos;
import calcite.game.ChunkDistanceManager.Demand;
import calcite.game.ScheduledBlockTicks;
import calcite.game.ScheduledBlockTicks.Owned;
import calcite.game.ScheduledBlockTicks.Tick;
import calcite.world.LevelData;
import calcite.world.PreparedOverworldTick;
import calcite.world.PreparedTickChecks;
import calcite.world.SavedChunkTicks;
import calcite.world.SavedWorldClocks;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Owner-thread scheduled work for a ticketed level. Block and fluid callbacks mutate the live level. */
public final class TicketedStockSimulation implements AutoCloseable {
    public interface Hooks {
        /** Retry pending durable world changes before processing this dimension's work. */
        default void beginTick() throws IOException {}
        void block(Owned tick);
        void fluid(Owned tick);
        /** Persist dirty world data and these queues before the holder is released. */
        void save(ChunkPos chunk,SavedChunkTicks.Queues queues,long gameTime)throws IOException;
        default void beforeUnpack(ChunkPos chunk) {}
        default void unavailable(calcite.world.ChunkPos chunk,IOException failure) {}
    }
    private final Thread owner=Thread.currentThread();
    private final TicketedStockLevel level;
    private final Hooks hooks;
    private final ScheduledBlockTicks blocks=new ScheduledBlockTicks(),fluids=new ScheduledBlockTicks();
    private final PreparedTickChecks checks=new PreparedTickChecks(blocks,fluids);
    private final PreparedOverworldTick clock;
    private final java.util.function.LongSupplier sharedTime;
    private final Set<ChunkPos> registered=new LinkedHashSet<>();
    private final Map<ChunkPos,Demand> prepared=new HashMap<>();
    private boolean closed;

    public TicketedStockSimulation(TicketedStockLevel level,LevelData metadata,SavedWorldClocks clocks,Hooks hooks){
        this(level,metadata,clocks,hooks,null);
    }
    TicketedStockSimulation(TicketedStockLevel level,LevelData metadata,SavedWorldClocks clocks,Hooks hooks,
                            java.util.function.LongSupplier sharedTime){
        this.level=Objects.requireNonNull(level);this.hooks=Objects.requireNonNull(hooks);
        clock=new PreparedOverworldTick(metadata,clocks,blocks,fluids);
        this.sharedTime=sharedTime;
    }
    public long gameTime(){return sharedTime==null?clock.gameTime():sharedTime.getAsLong();}
    public boolean scheduleBlock(Tick tick){check();return blocks.schedule(tick);}
    public boolean scheduleFluid(Tick tick){check();return fluids.schedule(tick);}

    /** Run dimension work against the shared world's already advanced game time. */
    public void tickAt(boolean runsNormally,long gameTime,int newWorkBudget)throws IOException{
        check();if(newWorkBudget<0)throw new IllegalArgumentException("negative chunk work budget");
        tickWork(runsNormally,gameTime,newWorkBudget);
    }

    /** Run once after the shared ticket graph settles and before connection ticks. */
    public void tick(boolean runsNormally,boolean advanceTime,int newWorkBudget,java.util.function.LongConsumer functions)throws IOException{
        check();if(newWorkBudget<0)throw new IllegalArgumentException("negative chunk work budget");
        clock.advanceClocks(runsNormally,advanceTime);
        clock.tickTime(runsNormally,functions);
        tickWork(runsNormally,clock.gameTime(),newWorkBudget);
    }

    private void tickWork(boolean runsNormally,long gameTime,int newWorkBudget)throws IOException{
        hooks.beginTick();
        var full=new LinkedHashSet<ChunkPos>();
        for(var at:level.fullDemand()){
            try{
                if(level.startWork(at,newWorkBudget>0))newWorkBudget--;
                if(level.available(at))full.add(new ChunkPos(at.x(),at.z()));
            }catch(IOException unavailable){hooks.unavailable(at,unavailable);}
        }
        level.promoteWaitingBodies();
        for(var old:List.copyOf(registered))if(!full.contains(old))release(old,gameTime);
        for(var at:full)if(!registered.contains(at))checks.note(at);
        var bodies=level.blockBodies();
        prepared.keySet().removeIf(at->!bodies.containsKey(new calcite.world.ChunkPos(at.x(),at.z())));
        bodies.forEach((at,demand)->{
            var key=new ChunkPos(at.x(),at.z());
            if(!demand.equals(prepared.put(key,demand)))checks.note(key);
        });
        var work=new PreparedTickChecks.Work(){
            public java.util.Optional<SavedChunkTicks.Queues> fullTicks(ChunkPos at){
                return level.full(new calcite.world.ChunkPos(at.x(),at.z())).map(g->g.ticks());
            }
            public boolean sendable(ChunkPos at){return full.contains(at)&&prepared.containsKey(at);}
            public void registered(ChunkPos at){
                level.pin(new calcite.world.ChunkPos(at.x(),at.z()));registered.add(at);
            }
            public void beforeUnpack(ChunkPos at){hooks.beforeUnpack(at);}
        };
        checks.check(gameTime,work);
        if(runsNormally){
            blocks.collect(gameTime,65_536,tickingNow()).forEach(hooks::block);
            checks.check(gameTime,work);
            fluids.collect(gameTime,65_536,tickingNow()).forEach(hooks::fluid);
        }
    }
    private Set<ChunkPos> tickingNow(){
        var ticking=new HashSet<ChunkPos>();
        for(var at:prepared.keySet())if(level.blocksTicking(new calcite.world.ChunkPos(at.x(),at.z())))ticking.add(at);
        return ticking;
    }
    private void release(ChunkPos at,long gameTime)throws IOException{
        var b=blocks.save(at,gameTime).orElseThrow();
        var f=fluids.save(at,gameTime).orElseThrow();
        hooks.save(at,new SavedChunkTicks.Queues(b,f),gameTime);
        blocks.unload(at,gameTime);fluids.unload(at,gameTime);registered.remove(at);
        level.unpin(new calcite.world.ChunkPos(at.x(),at.z()));
    }
    private void check(){if(Thread.currentThread()!=owner||closed)throw new IllegalStateException("simulation owner scope");}
    @Override public void close()throws IOException{
        check();Exception failure=null;
        long time=gameTime();
        for(var at:List.copyOf(registered))try{release(at,time);}catch(IOException|RuntimeException error){
            if(failure==null)failure=error;else if(failure!=error)failure.addSuppressed(error);
        }
        closed=true;
        if(failure instanceof IOException io)throw io;
        if(failure instanceof RuntimeException runtime)throw runtime;
    }
}
