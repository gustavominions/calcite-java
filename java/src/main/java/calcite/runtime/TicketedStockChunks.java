package calcite.runtime;

import calcite.game.ChunkDistanceManager;
import calcite.world.ChunkPacket;
import calcite.world.ChunkPos;
import calcite.world.StockWorldGeneration;
import calcite.world.FreshStockLighting;
import calcite.world.SavedChunkTicks;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

/**
 * Ticket-bound load, generation and lighting for supported stock columns. The owner advances
 * each demanded position; workers never install a holder or send a packet.
 */
public final class TicketedStockChunks implements PlayerChunkView.Chunks,AutoCloseable {
    public interface Storage {
        /** Read only an existing full column, including its saved tick queues. */
        Optional<FreshStockLighting.Full> load(ChunkPos position)throws IOException;
        /** Recheck absence and the permit under the storage lock; return the existing column if present. */
        Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos position,FreshStockLighting.Generated generated,
                                                          AtomicBoolean permitted)throws IOException;
    }
    @FunctionalInterface public interface Generate {
        StockWorldGeneration.Cohort begin(ChunkPos position)throws IOException;
    }
    private static final class Work {
        final ChunkDistanceManager.Demand demand;
        final AtomicBoolean permitted=new AtomicBoolean(true);
        Future<Optional<FreshStockLighting.Full>> job;
        FreshStockLighting.Full full;
        IOException failure;
        Work(ChunkDistanceManager.Demand demand){this.demand=demand;}
    }
    private final Thread owner=Thread.currentThread();
    private final ChunkDistanceManager tickets;
    private final Storage storage;
    private final Generate generate;
    private final ExecutorService workers;
    private final boolean sky;
    private final SavedChunkTicks tickCodec;
    private final LongSupplier gameTime;
    private final Map<ChunkPos,Work> work=new HashMap<>();
    private boolean closed;

    public TicketedStockChunks(ChunkDistanceManager tickets,Storage storage,Generate generate,
                               ExecutorService workers,boolean sky,SavedChunkTicks tickCodec,LongSupplier gameTime){
        this.tickets=Objects.requireNonNull(tickets);this.storage=Objects.requireNonNull(storage);
        this.generate=Objects.requireNonNull(generate);this.workers=Objects.requireNonNull(workers);this.sky=sky;
        this.tickCodec=Objects.requireNonNull(tickCodec);this.gameTime=Objects.requireNonNull(gameTime);
    }

    /** Call after the ticket graph has published its current FULL demand. */
    public void advance(ChunkPos position)throws IOException { advance(position,true); }

    /** Advance completions even when the caller's new-work budget is exhausted. */
    boolean advance(ChunkPos position,boolean canStart)throws IOException {
        check();
        var demand=tickets.fullDemand(position.pack()).orElse(null);
        var current=work.get(position);
        if(current!=null&&!current.demand.equals(demand)){retire(position,current);current=null;}
        if(demand==null)return false;
        if(current!=null&&current.failure!=null)throw current.failure;
        if(current==null){
            if(!canStart)return false;
            var created=new Work(demand);
            long time=gameTime.getAsLong();
            created.job=workers.submit(()->{
                if(!created.permitted.get())return Optional.empty();
                var existing=storage.load(position);
                if(existing.isPresent()||!created.permitted.get())return existing;
                var cohort=generate.begin(position);
                while(created.permitted.get()&&cohort.advance()){}
                if(!created.permitted.get())return Optional.empty();
                var decorated=cohort.take().orElseThrow(()->new IOException("stock decoration did not complete"));
                var full=FreshStockLighting.finish(position,decorated,sky,tickCodec,time);
                if(!created.permitted.get())return Optional.empty();
                return storage.publishIfAbsent(position,full,created.permitted);
            });
            work.put(position,created);
            return true;
        }else if(current.full==null&&current.job.isDone()){
            try{
                current.full=current.job.get().orElse(null);
                if(current.full==null)retire(position,current);
                else if(!current.full.packet().position().equals(position)){
                    current.failure=new IOException("loaded chunk position differs from its ticket");
                    current.permitted.set(false);throw current.failure;
                }
            }catch(InterruptedException interrupted){
                Thread.currentThread().interrupt();throw new IOException("chunk completion interrupted",interrupted);
            }catch(ExecutionException failed){
                current.permitted.set(false);
                current.failure=failed.getCause() instanceof IOException io?io:
                        new IOException("chunk generation or storage failed",failed.getCause());
                throw current.failure;
            }
        }
        return false;
    }

    /** Retire stale generations after the shared ticket graph has settled. */
    public void reap() {
        check();
        for(var entry:java.util.List.copyOf(work.entrySet())) {
            var at=entry.getKey();var current=entry.getValue();
            if(tickets.fullDemand(at.pack()).filter(current.demand::equals).isEmpty())retire(at,current);
        }
    }

    public int buffered(){check();return work.size();}

    @Override public Optional<ChunkPacket> ready(ChunkPos position){
        check();
        var current=work.get(position);
        if(current==null||current.full==null||
                tickets.fullDemand(position.pack()).filter(current.demand::equals).isEmpty())return Optional.empty();
        return Optional.of(current.full.packet());
    }

    public Optional<FreshStockLighting.Full> full(ChunkPos position){
        return ready(position).isEmpty()?Optional.empty():Optional.of(work.get(position).full);
    }

    private void retire(ChunkPos position,Work current){
        current.permitted.set(false);
        // Do not interrupt a storage publication that already acquired its permit.
        work.remove(position,current);
    }
    private void check(){
        if(Thread.currentThread()!=owner||closed)throw new IllegalStateException("chunk frontier requires its live owner");
    }
    @Override public void close(){
        check();closed=true;
        for(var current:work.values())current.permitted.set(false);
        work.clear();
    }
}
