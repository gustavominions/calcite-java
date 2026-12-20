package calcite.runtime;

import calcite.game.ChunkDistanceManager;
import calcite.world.ChunkPacket;
import calcite.world.ChunkPos;
import calcite.world.StockWorldGeneration;
import calcite.world.FreshStockLighting;
import calcite.world.SavedChunkTicks;
import calcite.world.ChunkNbtDocument;
import calcite.world.SavedChunkFeed;
import calcite.world.LiveChunkLighting;
import calcite.world.LiveChunkEditor;
import java.io.IOException;
import java.io.UncheckedIOException;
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
        /** A ticket may complete a supported saved protochunk while its demand is live. */
        default Optional<FreshStockLighting.Full> load(ChunkPos position,AtomicBoolean permitted)throws IOException {
            return load(position);
        }
        /** Resume supported saved protochunks with the same generator used for new columns. */
        default Optional<FreshStockLighting.Full> load(ChunkPos position,AtomicBoolean permitted,Generate generate)throws IOException {
            return load(position,permitted);
        }
        /** Detached saved inputs around a generation cohort. Reading never creates a column. */
        default java.util.List<ChunkNbtDocument> neighbors(ChunkPos position)throws IOException {
            return java.util.List.of();
        }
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
        default StockWorldGeneration.Cohort begin(ChunkPos position,java.util.List<ChunkNbtDocument> neighbors)throws IOException {
            return begin(position);
        }
        /** Resume a saved below-zero protochunk using its detached neighborhood. */
        default StockWorldGeneration.Cohort resume(ChunkPos position,java.util.List<ChunkNbtDocument> neighbors)
                throws IOException {
            throw new IOException("generator does not support legacy protochunks");
        }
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
    private final java.util.function.Consumer<LiveChunkEditor.Edit> lightPublished;
    private final LiveChunkLighting lighting;
    private final Map<ChunkPos,FreshStockLighting.Full> lightWrites=new java.util.LinkedHashMap<>();
    private final java.util.ArrayDeque<LiveChunkEditor.Edit> lightPublications=new java.util.ArrayDeque<>();
    private final Map<ChunkPos,Work> work=new HashMap<>();
    private final Map<ChunkPos,Future<Optional<FreshStockLighting.Full>>> withdrawing=new HashMap<>();
    private boolean stopping,closed;
    private long lastReadyOrder;

    public TicketedStockChunks(ChunkDistanceManager tickets,Storage storage,Generate generate,
                               ExecutorService workers,boolean sky,SavedChunkTicks tickCodec,LongSupplier gameTime){
        this(tickets,storage,generate,workers,sky,tickCodec,gameTime,
                new SavedChunkFeed.Dimension(-64,24,sky),ignored->{},ignored->{});
    }
    TicketedStockChunks(ChunkDistanceManager tickets,Storage storage,Generate generate,
                        ExecutorService workers,boolean sky,SavedChunkTicks tickCodec,LongSupplier gameTime,
                        SavedChunkFeed.Dimension dimension,java.util.function.Consumer<ChunkPos> becameFull,
                        java.util.function.Consumer<LiveChunkEditor.Edit> lightPublished){
        this.tickets=Objects.requireNonNull(tickets);this.storage=Objects.requireNonNull(storage);
        this.generate=Objects.requireNonNull(generate);this.workers=Objects.requireNonNull(workers);this.sky=sky;
        this.tickCodec=Objects.requireNonNull(tickCodec);this.gameTime=Objects.requireNonNull(gameTime);
        this.dimension=Objects.requireNonNull(dimension);
        this.becameFull=Objects.requireNonNull(becameFull);
        this.lightPublished=Objects.requireNonNull(lightPublished);
        lighting=new LiveChunkLighting(dimension);
    }

    /** Call after the ticket graph has published its current FULL demand. */
    public void advance(ChunkPos position)throws IOException { advance(position,true); }

    /** Advance completions even when the caller's new-work budget is exhausted. */
    boolean advance(ChunkPos position,boolean canStart)throws IOException {
        check();
        flushLighting();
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
                var existing=storage.load(position,created.permitted,generate);
                if(!created.permitted.get())return Optional.empty();
                if(existing.isPresent())return existing;
                var neighbors=storage.neighbors(position);
                if(!created.permitted.get())return Optional.empty();
                var cohort=generate.begin(position,neighbors);
                while(created.permitted.get()&&cohort.advance()){}
                if(!created.permitted.get())return Optional.empty();
                var decorated=cohort.take().orElseThrow(()->new IOException("stock decoration did not complete"));
                if(!created.permitted.get())return Optional.empty();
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
                    if(full.document()!=null) {
                        boolean lit=full.document().tag().children().get("isLightOn") instanceof calcite.wire.NbtCodec.ByteTag b
                                &&b.value()!=0;
                        var decoded=lit?SavedChunkFeed.decodeStock(full.document(),dimension)
                                :SavedChunkFeed.decodeStockForLighting(full.document(),dimension);
                        current.editable=decoded;
                        if(lit)lighting.arrive(decoded);
                        else lighting.arriveUnlit(java.util.List.of(decoded));
                        collectLighting();
                    }
                    flushLighting();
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

    boolean hasWork(ChunkPos position){check();return work.containsKey(position);}

    /** Includes withdrawn jobs until their worker has actually returned. */
    int inFlight(){
        check();int count=0;
        for(var current:work.values())if(!current.job.isDone())count++;
        for(var job:withdrawing.values())if(!job.isDone())count++;
        return count;
    }

    /** Keep at most two jobs per worker outstanding, as the stock generator does. */
    int flightLimit(){
        check();
        int count=workers instanceof java.util.concurrent.ThreadPoolExecutor pool?pool.getMaximumPoolSize():1;
        return (int)Math.clamp((long)count*2,1,128);
    }

    boolean readyForTicketExpiry(ChunkPos position){
        check();
        var demand=tickets.fullDemand(position.pack()).orElse(null);
        if(demand==null)return true;
        var current=work.get(position);
        return current!=null&&current.demand.equals(demand)&&(current.readyOrder!=0||current.failure!=null);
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
        return current!=null&&current.full!=null&&current.readyOrder!=0&&
                tickets.fullDemand(position.pack()).filter(current.demand::equals).isPresent()?current:null;
    }

    public Optional<FreshStockLighting.Full> full(ChunkPos position){
        check();var current=work.get(position);
        return current==null||current.full==null||current.readyOrder==0||(!current.pinned&&ready(position).isEmpty())
                ?Optional.empty():Optional.of(current.full);
    }

    /** Mutable world data belongs to the tick owner and is retired with its ticket. */
    Optional<SavedChunkFeed.LoadedChunk> editable(ChunkPos position)throws IOException {
        check();
        var current=work.get(position);
        if(current==null||current.full==null||current.readyOrder==0||(!current.pinned&&
                tickets.fullDemand(position.pack()).filter(current.demand::equals).isEmpty()))return Optional.empty();
        if(current.full.document()==null)throw new IOException("stock chunk has no source document");
        return lighting.column(position);
    }

    LiveChunkLighting lighting(){check();return lighting;}

    private void collectLighting() throws IOException {
        var step=lighting.finishStep();
        for(var change:step.changes()){
            var current=work.get(change.position());
            if(current==null||current.full==null)throw new IOException("light changed an unowned column");
            if(lighting.isAwaitingLight(change.position()))continue;
            lightWrites.put(change.position(),new FreshStockLighting.Full(change.packet(),current.full.ticks(),change.document()));
        }
        var notifications=step.lights().stream().filter(l->{
            var current=work.get(l.position());
            return current!=null&&current.readyOrder!=0;
        }).toList();
        if(!notifications.isEmpty()) {
            var published=step.changes().stream().filter(c->{
                var current=work.get(c.position());
                return current!=null&&current.readyOrder!=0;
            }).toList();
            lightPublications.addLast(new LiveChunkEditor.Edit(null,published,notifications));
        }
    }

    private void flushLighting() throws IOException {
        for(var entry:java.util.List.copyOf(lightWrites.entrySet())){
            saveOwned(entry.getKey(),entry.getValue());
            lightWrites.remove(entry.getKey());
        }
        while(!lightPublications.isEmpty())lightPublished.accept(lightPublications.removeFirst());
        // A saved full column can wait for its 3×3 neighborhood to initialize. Publish only
        // after the light engine has finished and all resulting document writes have succeeded.
        for(var entry:java.util.List.copyOf(work.entrySet())) {
            var current=entry.getValue();
            if(current.full!=null&&current.readyOrder==0&&!lighting.isAwaitingLight(entry.getKey())) {
                current.readyOrder=++lastReadyOrder;
                becameFull.accept(entry.getKey());
            }
        }
    }

    /** Publish an edited document and packet after the storage comparison succeeds. */
    void save(ChunkPos position,FreshStockLighting.Full updated)throws IOException {
        check();var current=work.get(position);
        if(current==null||current.full==null||current.readyOrder==0||(!current.pinned&&
                !current.demand.equals(tickets.fullDemand(position.pack()).orElse(null))))
            throw new IOException("stock chunk is no longer held by its ticket");
        saveOwned(position,updated);
    }

    private void saveOwned(ChunkPos position,FreshStockLighting.Full updated)throws IOException {
        var current=work.get(position);
        if(current==null||current.full==null)throw new IOException("stock chunk is no longer owned");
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
            lighting.rebase(current.editable);
        }
    }

    void pin(ChunkPos position){
        check();var current=work.get(position);
        if(current==null||current.full==null||current.readyOrder==0||current.pinned)throw new IllegalStateException("stock chunk cannot be pinned");
        current.pinned=true;
    }
    void unpin(ChunkPos position){
        check();var current=work.get(position);
        if(current==null||!current.pinned)throw new IllegalStateException("stock chunk is not pinned");
        current.pinned=false;
        if(tickets.fullDemand(position.pack()).filter(current.demand::equals).isEmpty())retire(position,current);
    }

    private void retire(ChunkPos position,Work current){
        if(current.editable!=null){
            try {
                flushLighting();
                lighting.withdraw(position);
                collectLighting();
                flushLighting();
            }catch(IOException failure){throw new UncheckedIOException(failure);}
        }
        current.permitted.set(false);
        // The old result is no longer admissible, but its worker may still be finishing the slot.
        if(work.remove(position,current)&&!current.job.isDone())withdrawing.put(position,current.job);
    }
    private void check(){
        if(Thread.currentThread()!=owner||closed)throw new IllegalStateException("chunk frontier requires its live owner");
    }
    @Override public void close(){
        check();
        try { flushLighting(); }
        catch(IOException failure){throw new UncheckedIOException(failure);}
        finally {
            closed=true;
            for(var current:work.values())current.permitted.set(false);
            work.clear();withdrawing.clear();
        }
    }
}
