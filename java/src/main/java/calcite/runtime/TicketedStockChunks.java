package calcite.runtime;

import calcite.game.ChunkDistanceManager;
import calcite.world.ChunkPacket;
import calcite.world.ChunkPos;
import calcite.world.StockWorldGeneration;
import calcite.world.FreshStockLighting;
import calcite.world.SavedChunkTicks;
import calcite.world.ChunkNbtDocument;
import calcite.world.SavedChunkFeed;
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
        /** Compare and persist an edited document under the same storage lease. */
        default void save(ChunkPos position,ChunkNbtDocument expected,ChunkNbtDocument updated,
                          AtomicBoolean permitted)throws IOException {
            throw new IOException("stock chunk storage does not support edits");
        }
    }
    @FunctionalInterface public interface Generate {
        StockWorldGeneration.Cohort begin(ChunkPos position)throws IOException;
    }
    private static final class Work {
        final ChunkDistanceManager.Demand demand;
        final AtomicBoolean permitted=new AtomicBoolean(true);
        Future<Optional<FreshStockLighting.Full>> job;
        FreshStockLighting.Full full;
        long readyOrder;
        SavedChunkFeed.LoadedChunk editable;
        boolean pinned;
        IOException failure;
        Work(ChunkDistanceManager.Demand demand){this.demand=demand;}
    }
    private final Thread owner=Thread.currentThread();
    private final ChunkDistanceManager tickets;
    private final Storage storage;
    private final Generate generate;
    private final ExecutorService workers;
    private final boolean sky;
    private final SavedChunkFeed.Dimension dimension;
    private final SavedChunkTicks tickCodec;
    private final LongSupplier gameTime;
    private final java.util.function.Consumer<ChunkPos> becameFull;
    private final Map<ChunkPos,Work> work=new HashMap<>();
    private final Map<ChunkPos,Future<Optional<FreshStockLighting.Full>>> withdrawing=new HashMap<>();
    private boolean stopping,closed;
    private long lastReadyOrder;

    public TicketedStockChunks(ChunkDistanceManager tickets,Storage storage,Generate generate,
                               ExecutorService workers,boolean sky,SavedChunkTicks tickCodec,LongSupplier gameTime){
        this(tickets,storage,generate,workers,sky,tickCodec,gameTime,
                new SavedChunkFeed.Dimension(-64,24,sky),ignored->{});
    }
    TicketedStockChunks(ChunkDistanceManager tickets,Storage storage,Generate generate,
                        ExecutorService workers,boolean sky,SavedChunkTicks tickCodec,LongSupplier gameTime,
                        SavedChunkFeed.Dimension dimension,java.util.function.Consumer<ChunkPos> becameFull){
        this.tickets=Objects.requireNonNull(tickets);this.storage=Objects.requireNonNull(storage);
        this.generate=Objects.requireNonNull(generate);this.workers=Objects.requireNonNull(workers);this.sky=sky;
        this.tickCodec=Objects.requireNonNull(tickCodec);this.gameTime=Objects.requireNonNull(gameTime);
        this.dimension=Objects.requireNonNull(dimension);
        this.becameFull=Objects.requireNonNull(becameFull);
    }

    /** Call after the ticket graph has published its current FULL demand. */
    public void advance(ChunkPos position)throws IOException { advance(position,true); }

    /** Advance completions even when the caller's new-work budget is exhausted. */
    boolean advance(ChunkPos position,boolean canStart)throws IOException {
        check();
        if(stopping)return false;
        var demand=tickets.fullDemand(position.pack()).orElse(null);
        var current=work.get(position);
        if(current!=null&&!current.demand.equals(demand)){
            if(current.pinned)return false;
            retire(position,current);current=null;
        }
        if(demand==null)return false;
        if(current!=null&&current.failure!=null)throw current.failure;
        if(current==null){
            if(!canStart)return false;
            var previous=withdrawing.get(position);
            if(previous!=null){
                if(!previous.isDone())return false;
                withdrawing.remove(position);
            }
            var created=new Work(demand);
            long time=gameTime.getAsLong();
            created.job=workers.submit(()->{
                if(!created.permitted.get())return Optional.empty();
                var existing=storage.load(position);
                if(!created.permitted.get())return Optional.empty();
                if(existing.isPresent())return existing;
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
                var full=current.job.get().orElse(null);
                if(full==null)retire(position,current);
                else if(!full.packet().position().equals(position)
                        ||full.document()!=null&&!full.document().position().equals(position)){
                    current.failure=new IOException("loaded chunk position differs from its ticket");
                    current.permitted.set(false);throw current.failure;
                }else {
                    current.full=full;
                    current.readyOrder=++lastReadyOrder;
                    becameFull.accept(position);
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
            if(!current.pinned&&tickets.fullDemand(at.pack()).filter(current.demand::equals).isEmpty())retire(at,current);
        }
        reapWithdrawals();
    }

    void reapWithdrawals(){check();withdrawing.values().removeIf(Future::isDone);}

    void stopLaunching() {
        check();
        stopping=true;
        for(var entry:java.util.List.copyOf(work.entrySet())) {
            var current=entry.getValue();
            if(current.full==null)retire(entry.getKey(),current);
        }
    }

    public int buffered(){check();return work.size();}

    boolean readyForTicketExpiry(ChunkPos position){
        check();
        var demand=tickets.fullDemand(position.pack()).orElse(null);
        if(demand==null)return true;
        var current=work.get(position);
        return current!=null&&current.demand.equals(demand)&&(current.full!=null||current.failure!=null);
    }

    long lastReadyOrder(){check();return lastReadyOrder;}

    long readyOrder(ChunkPos position){
        check();var current=sendable(position);return current==null?0:current.readyOrder;
    }

    @Override public Optional<ChunkPacket> ready(ChunkPos position){
        check();var current=sendable(position);
        return current==null?Optional.empty():Optional.of(current.full.packet());
    }

    private Work sendable(ChunkPos position){
        var current=work.get(position);
        return current!=null&&current.full!=null&&
                tickets.fullDemand(position.pack()).filter(current.demand::equals).isPresent()?current:null;
    }

    public Optional<FreshStockLighting.Full> full(ChunkPos position){
        check();var current=work.get(position);
        return current==null||current.full==null||(!current.pinned&&ready(position).isEmpty())
                ?Optional.empty():Optional.of(current.full);
    }

    /** Mutable world data belongs to the tick owner and is retired with its ticket. */
    Optional<SavedChunkFeed.LoadedChunk> editable(ChunkPos position)throws IOException {
        check();
        var current=work.get(position);
        if(current==null||current.full==null||(!current.pinned&&
                tickets.fullDemand(position.pack()).filter(current.demand::equals).isEmpty()))return Optional.empty();
        if(current.editable==null){
            var document=current.full.document();
            if(document==null)throw new IOException("stock chunk has no source document");
            current.editable=SavedChunkFeed.decodeStock(document,dimension);
        }
        return Optional.of(current.editable);
    }

    /** Publish an edited document and packet after the storage comparison succeeds. */
    void save(ChunkPos position,FreshStockLighting.Full updated)throws IOException {
        check();var current=work.get(position);
        if(current==null||current.full==null||(!current.pinned&&
                !current.demand.equals(tickets.fullDemand(position.pack()).orElse(null))))
            throw new IOException("stock chunk is no longer held by its ticket");
        var before=current.full.document();var after=updated.document();
        if(before==null||after==null||!position.equals(updated.packet().position())||!position.equals(after.position()))
            throw new IOException("edited stock chunk lacks a matching document");
        SavedChunkFeed.LoadedChunk decoded=null;
        if(current.editable!=null)decoded=SavedChunkFeed.decodeStock(after,dimension);
        storage.save(position,before,after,current.permitted);
        current.full=updated;
        if(decoded!=null){
            var prior=current.editable;
            current.editable=new SavedChunkFeed.LoadedChunk(position,prior.world(),decoded.sky(),decoded.block(),
                    decoded.projected(),decoded.entityPositions(),after,null);
        }
    }

    void pin(ChunkPos position){
        check();var current=work.get(position);
        if(current==null||current.full==null||current.pinned)throw new IllegalStateException("stock chunk cannot be pinned");
        current.pinned=true;
    }
    void unpin(ChunkPos position){
        check();var current=work.get(position);
        if(current==null||!current.pinned)throw new IllegalStateException("stock chunk is not pinned");
        current.pinned=false;
        if(tickets.fullDemand(position.pack()).filter(current.demand::equals).isEmpty())retire(position,current);
    }

    private void retire(ChunkPos position,Work current){
        current.permitted.set(false);
        // The old result is no longer admissible, but its worker may still be finishing the slot.
        if(work.remove(position,current)&&!current.job.isDone())withdrawing.put(position,current.job);
    }
    private void check(){
        if(Thread.currentThread()!=owner||closed)throw new IllegalStateException("chunk frontier requires its live owner");
    }
    @Override public void close(){
        check();closed=true;
        for(var current:work.values())current.permitted.set(false);
        work.clear();withdrawing.clear();
    }
}
