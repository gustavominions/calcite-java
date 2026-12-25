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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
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
        /** Opaque, detached witness that this lane read an absent generation neighborhood. */
        interface FreshReadSet { ChunkPos position(); }
        enum FreshStatus { READY, STALE, WITHDRAWN }
        record FreshPublication(FreshStatus status,Optional<FreshStockLighting.Full> body) {
            public FreshPublication {
                Objects.requireNonNull(status); Objects.requireNonNull(body);
                if((status==FreshStatus.READY)!=body.isPresent())
                    throw new IllegalArgumentException("fresh publication status differs from body");
            }
        }
        /** Optional storage capability; no speculative publication if unsupported or not fresh. */
        default Optional<FreshReadSet> captureFreshReadSet(ChunkPos position,AtomicBoolean permitted)throws IOException {
            return Optional.empty();
        }
        /** An independently admitted lane with its original monotonic withdrawal permit. */
        record FreshLane(ChunkPos position,AtomicBoolean permitted) {
            public FreshLane { Objects.requireNonNull(position); Objects.requireNonNull(permitted); }
        }
        /**
         * Optional atomic same-snapshot capture: all lanes or no witnesses, in input order.
         * The caller must prove simultaneous scheduler admission; capture grants no ticket.
         */
        default Optional<java.util.List<FreshReadSet>> captureFreshReadSets(java.util.List<FreshLane> lanes)throws IOException {
            return Optional.empty();
        }
        /** Opaque group of exact lane identities captured together. */
        interface SealedFreshReadSet { java.util.List<FreshLane> lanes(); }
        /**
         * Optional sealed capture. The caller, not this storage interface, proves that
         * every lane holds an already reserved same-tick physical active worker slot;
         * reservedActiveSlots is the exact count of those reservations, not queue capacity.
         */
        default Optional<SealedFreshReadSet> captureSealedFreshReadSets(java.util.List<FreshLane> lanes,
                                                                     int reservedActiveSlots)throws IOException {
            return Optional.empty();
        }
        /** Only successful durable own-group creations may advance one expected region. */
        default FreshPublication publishSealedFresh(SealedFreshReadSet group,FreshLane lane,
                                                    FreshStockLighting.Generated generated)throws IOException {
            return new FreshPublication(FreshStatus.STALE,Optional.empty());
        }
        /** Strictly reject changed read sets, including earlier adjacent speculative publications. */
        default FreshPublication publishFresh(FreshReadSet read,FreshStockLighting.Generated generated)throws IOException {
            return new FreshPublication(FreshStatus.STALE,Optional.empty());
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
        ChunkDistanceManager.Demand demand;
        final AtomicBoolean permitted=new AtomicBoolean(true);
        Future<Optional<FreshStockLighting.Full>> job;
        FreshStockLighting.Full full;
        Map<ChunkPos,FreshStockLighting.Full> halo=Map.of();
        long haloRevision;
        boolean haloPreparing;
        long readyOrder;
        SavedChunkFeed.LoadedChunk editable;
        boolean pinned;
        IOException failure;
        Work(ChunkDistanceManager.Demand demand){this.demand=demand;}
        boolean pendingAdmission(){return demand!=null&&full!=null&&readyOrder==0;}
    }
    private final Thread owner=Thread.currentThread();
    private final ChunkDistanceManager tickets;
    private final Storage storage;
    private final Generate generate;
    private final ExecutorService workers;
    private final StockWorldGeneration sealedStock;
    private Future<?> groupWorker;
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
    // Track writes while detached halo reads are outstanding. Old entries are bounded;
    // eviction forces a conservative reread for older snapshots.
    private final java.util.LinkedHashMap<ChunkPos,Long> writeRevisions=new java.util.LinkedHashMap<>();
    private long revision,discardedRevision;
    private boolean stopping,closed;
    private long lastReadyOrder;
    // Completed, demanded bodies which have yet to receive a ready order. Use a count
    // rather than another ordered collection to preserve work's existing admission order.
    private int pendingAdmissions;

    public TicketedStockChunks(ChunkDistanceManager tickets,Storage storage,Generate generate,
                               ExecutorService workers,boolean sky,SavedChunkTicks tickCodec,LongSupplier gameTime){
        this(tickets,storage,generate,workers,sky,tickCodec,gameTime,
                new SavedChunkFeed.Dimension(-64,24,sky),ignored->{},ignored->{});
    }
    TicketedStockChunks(ChunkDistanceManager tickets,Storage storage,Generate generate,
                        ExecutorService workers,boolean sky,SavedChunkTicks tickCodec,LongSupplier gameTime,
                        SavedChunkFeed.Dimension dimension,java.util.function.Consumer<ChunkPos> becameFull,
                        java.util.function.Consumer<LiveChunkEditor.Edit> lightPublished){
        this(tickets,storage,generate,workers,sky,tickCodec,gameTime,dimension,becameFull,lightPublished,false);
    }
    TicketedStockChunks(ChunkDistanceManager tickets,Storage storage,Generate generate,
                        ExecutorService workers,boolean sky,SavedChunkTicks tickCodec,LongSupplier gameTime,
                        SavedChunkFeed.Dimension dimension,java.util.function.Consumer<ChunkPos> becameFull,
                        java.util.function.Consumer<LiveChunkEditor.Edit> lightPublished,boolean sealedFreshGroups){
        this.tickets=Objects.requireNonNull(tickets);this.storage=Objects.requireNonNull(storage);
        this.generate=Objects.requireNonNull(generate);this.workers=Objects.requireNonNull(workers);this.sky=sky;
        this.tickCodec=Objects.requireNonNull(tickCodec);this.gameTime=Objects.requireNonNull(gameTime);
        this.dimension=Objects.requireNonNull(dimension);
        this.sealedStock=sealedFreshGroups&&generate instanceof StockWorldGeneration stock&&stock.supportsFreshBatchShape()
                &&sky&&dimension.minY()==-64&&dimension.sections()==24&&dimension.hasSky()?stock:null;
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
        boolean startedHalo=false;
        if(current!=null&&current.demand==null) {
            if(demand==null)return false;
            if(lighting.isAwaitingLight(position)&&current.halo.isEmpty()&&!current.haloPreparing) {
                if(!canStart||inFlight()>=flightLimit())return false;
                var auxiliary=current;
                var body=current.full;
                current.haloPreparing=true;
                current.job=workers.submit(()->prepareHalo(position,Optional.of(body),auxiliary));
                startedHalo=true;
            }
            setDemand(current,demand);
        }
        if(current!=null&&!Objects.equals(current.demand,demand)){
            if(current.pinned)return false;
            if(current.full!=null&&haloNeeded(position)) {
                setDemand(current,demand);
                if(demand==null)return false;
            } else {
                retire(position,current);current=null;
            }
        }
        if(demand==null)return false;
        if(current!=null&&current.failure!=null)throw current.failure;
        if(current!=null&&current.haloPreparing) {
            if(!current.job.isDone())return startedHalo;
            try {
                if(current.job.get().isEmpty())throw new IOException("lighting halo load was withdrawn");
                current.haloPreparing=false;
            } catch(InterruptedException interrupted) {
                Thread.currentThread().interrupt();throw new IOException("lighting halo load interrupted",interrupted);
            } catch(ExecutionException failed) {
                current.failure=failed.getCause() instanceof IOException io?io:new IOException("lighting halo load failed",failed.getCause());
                throw current.failure;
            }
        }
        if(current==null){
            if(!canStart||groupActive()&&inFlight()>=physicalWorkers())return false;
            var previous=withdrawing.get(position);
            if(previous!=null){
                if(!previous.isDone())return false;
                withdrawing.remove(position);
            }
            var created=new Work(demand);
            long time=gameTime.getAsLong();
            created.job=workers.submit(()->ordinary(position,created,time));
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
                    if(current.pendingAdmission())pendingAdmissions++;
                    if(full.document()!=null)installHalo(position,current);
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
        } else if(current.full!=null&&current.full.document()!=null&&current.editable==null) {
            installHalo(position,current);
            flushLighting();
        } else if(current.full!=null&&lighting.isAwaitingLight(position)) {
            installHalo(position,current);
            flushLighting();
        } else if(current.full!=null&&current.readyOrder==0)flushLighting();
        return startedHalo;
    }

    private Optional<FreshStockLighting.Full> ordinary(ChunkPos position,Work created,long time)throws IOException {
        if(!created.permitted.get())return Optional.empty();
        var existing=storage.load(position,created.permitted,generate);
        if(!created.permitted.get())return Optional.empty();
        if(existing.isPresent())return prepareHalo(position,existing,created);
        var neighbors=storage.neighbors(position);
        if(!created.permitted.get())return Optional.empty();
        var cohort=generate.begin(position,neighbors);
        while(created.permitted.get()&&cohort.advance()){}
        if(!created.permitted.get())return Optional.empty();
        var decorated=cohort.take().orElseThrow(()->new IOException("stock decoration did not complete"));
        if(!created.permitted.get())return Optional.empty();
        var full=FreshStockLighting.finish(position,decorated,sky,tickCodec,time);
        if(!created.permitted.get())return Optional.empty();
        return prepareHalo(position,storage.publishIfAbsent(position,full,created.permitted),created);
    }

    private record Reserved(ChunkPos position,Work work,long time,Storage.FreshLane lane,
                            CompletableFuture<Optional<FreshStockLighting.Full>> result) {}
    private static final class StopGroup extends RuntimeException {
        private static final long serialVersionUID=1L;
    }

    /** Only an empty frontier of outstanding jobs can prove simultaneous physical slots. */
    int groupCapacity() {
        check();
        if(sealedStock==null||stopping||groupActive()||inFlight()!=0||physicalWorkers()<2)return 0;
        return Math.min(25,physicalWorkers());
    }

    boolean groupCandidate(ChunkPos position) {
        check();
        var old=withdrawing.get(position);
        return !stopping&&!work.containsKey(position)&&(old==null||old.isDone())&&tickets.fullDemand(position.pack()).isPresent();
    }

    /** Reserve exact individual demands before submission, never wait to fill a group. */
    boolean startGroup(List<ChunkPos> positions)throws IOException {
        check();
        var requested=List.copyOf(positions);
        if(requested.size()<2||requested.size()>groupCapacity()||new HashSet<>(requested).size()!=requested.size())return false;
        int minX=Integer.MAX_VALUE,maxX=Integer.MIN_VALUE,minZ=Integer.MAX_VALUE,maxZ=Integer.MIN_VALUE;
        for(var at:requested) {
            if(!groupCandidate(at))return false;
            minX=Math.min(minX,at.x());maxX=Math.max(maxX,at.x());
            minZ=Math.min(minZ,at.z());maxZ=Math.max(maxZ,at.z());
        }
        if((long)maxX-minX>4||(long)maxZ-minZ>4)return false;
        flushLighting();
        if(requested.size()>groupCapacity())return false;
        for(var at:requested)if(!groupCandidate(at))return false;
        var lanes=new ArrayList<Reserved>(requested.size());
        for(var at:requested) {
            var demand=tickets.fullDemand(at.pack()).orElseThrow();
            withdrawing.remove(at);
            var member=new Work(demand);
            var result=new CompletableFuture<Optional<FreshStockLighting.Full>>();
            member.job=result;
            var reserved=new Reserved(at,member,gameTime.getAsLong(),new Storage.FreshLane(at,member.permitted),result);
            lanes.add(reserved);
        }
        for(var lane:lanes)work.put(lane.position(),lane.work());
        try {
            groupWorker=workers.submit(()->runGroup(List.copyOf(lanes)));
        }catch(RejectedExecutionException rejected) {
            for(var lane:lanes) {
                lane.work().permitted.set(false);
                work.remove(lane.position(),lane.work());
                lane.result().completeExceptionally(rejected);
            }
            throw new IOException("experimental group submission rejected",rejected);
        }
        return true;
    }

    private void runGroup(List<Reserved> lanes) {
        try {
            // Capture and generate off owner. Each output completes only its own future;
            // holder/lighting/ready order remain the existing owner-side path.
            Optional<Storage.SealedFreshReadSet> captured;
            try {
                captured=storage.captureSealedFreshReadSets(lanes.stream().map(Reserved::lane).toList(),lanes.size());
            }catch(IOException|RuntimeException unsafe) {
                // A declined proof can fall back; a storage diagnostic is a real failure,
                // not authority to ignore the unsafe observation through another path.
                for(var lane:lanes)lane.result().completeExceptionally(unsafe);
                return;
            }
            try {
                if(captured.isPresent()) {
                    var engine=sealedStock.beginFreshBatch(lanes.stream().map(Reserved::position).toList());
                    if(engine.isPresent()) {
                        var byPos=new LinkedHashMap<ChunkPos,Reserved>();
                        var times=new LinkedHashMap<ChunkPos,Long>();
                        for(var lane:lanes) {
                            byPos.put(lane.position(),lane);times.put(lane.position(),lane.time());
                        }
                        engine.orElseThrow().generate(tickCodec,Map.copyOf(times),(at,generated)->{
                            var lane=byPos.get(at);
                            if(lane==null||lane.result().isDone())throw new IllegalStateException("unexpected experimental batch output");
                            if(!lane.work().permitted.get())lane.result().complete(Optional.empty());
                            else {
                                Storage.FreshPublication publication;
                                try {
                                    publication=storage.publishSealedFresh(captured.orElseThrow(),lane.lane(),generated);
                                }catch(IOException|RuntimeException failure) {
                                    lane.result().completeExceptionally(failure);
                                    throw new StopGroup();
                                }
                                if(publication.status()==Storage.FreshStatus.STALE)throw new StopGroup();
                                try {
                                    lane.result().complete(prepareHalo(at,publication.body(),lane.work()));
                                }catch(IOException|RuntimeException failure) {
                                    lane.result().completeExceptionally(failure);
                                    throw new StopGroup();
                                }
                            }
                            if(lanes.stream().noneMatch(l->!l.result().isDone()&&l.work().permitted.get()))
                                throw new StopGroup();
                        });
                    }
                }
            }catch(StopGroup discarded) {
                // A stale or declined lane must not publish through the sealed group again.
            }catch(IOException|RuntimeException declined) {
                // Detached generation may be unsupported. Ordinary read/validation
                // is the authoritative fallback for every never-published live lane.
            }
            // Once the group is abandoned, re-read every remaining lane independently,
            // in admission order. Never reuse its old empty snapshot after a sibling write.
            for(var lane:lanes) if(!lane.result().isDone()) {
                if(!lane.work().permitted.get())lane.result().complete(Optional.empty());
                else try {
                    lane.result().complete(ordinary(lane.position(),lane.work(),lane.time()));
                }catch(IOException|RuntimeException failure){lane.result().completeExceptionally(failure);}
            }
        }catch(Throwable failure) {
            for(var lane:lanes)if(!lane.result().isDone())lane.result().completeExceptionally(failure);
            if(failure instanceof Error error)throw error;
        }
    }

    private boolean groupActive(){return groupWorker!=null&&!groupWorker.isDone();}
    private int physicalWorkers(){
        return workers instanceof ThreadPoolExecutor pool&&pool.getCorePoolSize()==pool.getMaximumPoolSize()
                ?pool.getCorePoolSize():1;
    }

    private static boolean lit(ChunkNbtDocument document) {
        return document!=null&&document.tag().children().get("isLightOn") instanceof calcite.wire.NbtCodec.ByteTag b
                &&b.value()!=0;
    }

    /** Read the existing full halo without acquiring tickets or generating/writing new columns. */
    private Optional<FreshStockLighting.Full> prepareHalo(ChunkPos at,Optional<FreshStockLighting.Full> result,Work current)
            throws IOException {
        if(result.isEmpty()||result.orElseThrow().document()==null||lit(result.orElseThrow().document()))return result;
        current.haloRevision=readRevision();
        var halo=new java.util.LinkedHashMap<ChunkPos,FreshStockLighting.Full>();
        for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++) {
            if(dx==0&&dz==0)continue;
            if(!current.permitted.get())return Optional.empty();
            var next=new ChunkPos(Math.addExact(at.x(),dx),Math.addExact(at.z(),dz));
            var body=storage.load(next).orElseThrow(()->new IOException("unlit chunk requires an existing full neighbor at "+next));
            if(body.document()==null||!next.equals(body.document().position())||!next.equals(body.packet().position()))
                throw new IOException("invalid lighting halo at "+next);
            halo.put(next,body);
        }
        current.halo=Map.copyOf(halo);
        return result;
    }

    private synchronized long readRevision() { return revision; }
    private synchronized void recordWrite(ChunkPos at) {
        writeRevisions.remove(at);
        writeRevisions.put(at,++revision);
        if(writeRevisions.size()>4096) {
            var oldest=writeRevisions.entrySet().iterator().next();
            discardedRevision=oldest.getValue();
            writeRevisions.remove(oldest.getKey());
        }
    }
    private synchronized boolean staleHalo(Work current) {
        if(current.halo.isEmpty())return false;
        if(current.haloRevision<discardedRevision)return true;
        for(var pos:current.halo.keySet())
            if(!work.containsKey(pos)&&writeRevisions.getOrDefault(pos,0L)>current.haloRevision)return true;
        return false;
    }

    /** Admit the detached halo to this owner. Halo bodies are never exposed without a demand. */
    private void installHalo(ChunkPos at,Work current)throws IOException {
        if(staleHalo(current)) {
            // An old detached halo still has to be refreshed at the owner, but
            // not by borrowing an active slot reserved to a sealed member.
            if(groupActive()&&inFlight()>=physicalWorkers())return;
            current.halo=Map.of();
            current.haloPreparing=true;
            var body=current.full;
            current.job=workers.submit(()->prepareHalo(at,Optional.of(body),current));
            return;
        }
        var arrivals=new java.util.ArrayList<LiveChunkLighting.Admission>();
        var additions=new java.util.LinkedHashMap<ChunkPos,Work>();
        SavedChunkFeed.LoadedChunk center=null;
        if(current.editable==null) {
            var doc=current.full.document();
            var decoded=lit(doc)?SavedChunkFeed.decodeStock(doc,dimension):SavedChunkFeed.decodeStockForLighting(doc,dimension);
            center=decoded;
            arrivals.add(new LiveChunkLighting.Admission(decoded,lit(doc)));
        }
        for(var entry:current.halo.entrySet()) {
            var pos=entry.getKey();
            var present=work.get(pos);
            if(present!=null) {
                if(present.failure!=null)throw new IOException("lighting halo failed at "+pos,present.failure);
                continue;
            }
            var body=entry.getValue();
            var doc=body.document();
            var decoded=lit(doc)?SavedChunkFeed.decodeStock(doc,dimension):SavedChunkFeed.decodeStockForLighting(doc,dimension);
            var auxiliary=new Work(null);
            auxiliary.full=body;
            auxiliary.job=java.util.concurrent.CompletableFuture.completedFuture(Optional.of(body));
            auxiliary.editable=decoded;
            additions.put(pos,auxiliary);
            arrivals.add(new LiveChunkLighting.Admission(decoded,lit(doc)));
        }
        if(!arrivals.isEmpty()) {
            if(center!=null)current.editable=center;
            work.putAll(additions);
            lighting.arriveMixed(arrivals);
            collectLighting();
        }
    }

    private boolean haloNeeded(ChunkPos at) {
        for(var entry:work.entrySet()) {
            var pos=entry.getKey();var body=entry.getValue();
            if(pos.equals(at)||body.demand==null||body.full==null||!lighting.isAwaitingLight(pos)
                    ||tickets.fullDemand(pos.pack()).filter(body.demand::equals).isEmpty())continue;
            if(Math.abs((long)pos.x()-at.x())<=1&&Math.abs((long)pos.z()-at.z())<=1)return true;
        }
        return false;
    }

    /** Retire stale generations after the shared ticket graph has settled. */
    public void reap() {
        check();
        for(var entry:java.util.List.copyOf(work.entrySet())) {
            var at=entry.getKey();var current=entry.getValue();
            if(current.pinned)continue;
            var demand=tickets.fullDemand(at.pack()).orElse(null);
            if(current.demand==null) {
                if(demand==null&&!haloNeeded(at))retire(at,current);
            } else if(!current.demand.equals(demand)) {
                if(current.full!=null&&haloNeeded(at)) {
                    setDemand(current,null);
                } else retire(at,current);
            }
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

    boolean hasWork(ChunkPos position){
        check();var current=work.get(position);
        return current!=null&&current.demand!=null;
    }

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
        // A group occupies its original logical worker width even though it runs on
        // one physical thread. Do not start queued jobs early into hypothetical slots.
        if(groupActive())return physicalWorkers();
        return (int)Math.clamp((long)count*2,1,128);
    }

    boolean readyForTicketExpiry(ChunkPos position){
        check();
        var demand=tickets.fullDemand(position.pack()).orElse(null);
        if(demand==null)return true;
        var current=work.get(position);
        return current!=null&&demand.equals(current.demand)&&(current.readyOrder!=0||current.failure!=null);
    }

    long lastReadyOrder(){check();return lastReadyOrder;}

    long readyOrder(ChunkPos position){
        check();var current=sendable(position);return current==null?0:current.readyOrder;
    }

    @Override public Optional<ChunkPacket> ready(ChunkPos position){
        check();var current=sendable(position);
        return current==null?Optional.empty():Optional.of(current.full.packet());
    }

    @Override public boolean isReady(ChunkPos position){
        check();return sendable(position)!=null;
    }

    private Work sendable(ChunkPos position){
        var current=work.get(position);
        return current!=null&&current.full!=null&&current.demand!=null&&current.readyOrder!=0&&
                tickets.fullDemand(position.pack()).filter(current.demand::equals).isPresent()?current:null;
    }

    public Optional<FreshStockLighting.Full> full(ChunkPos position){
        check();var current=work.get(position);
        return current==null||current.full==null||current.readyOrder==0||(!current.pinned&&!isReady(position))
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
        if(!lightWrites.isEmpty()){
            for(var entry:java.util.List.copyOf(lightWrites.entrySet())){
                saveOwned(entry.getKey(),entry.getValue());
                lightWrites.remove(entry.getKey());
            }
        }
        while(!lightPublications.isEmpty())lightPublished.accept(lightPublications.removeFirst());
        // A saved full column can wait for its 3×3 neighborhood to initialize. Publish only
        // after the light engine has finished and all resulting document writes have succeeded.
        if(pendingAdmissions==0)return;
        for(var entry:java.util.List.copyOf(work.entrySet())) {
            var current=entry.getValue();
            if(current.pendingAdmission()&&(current.full.document()==null||current.editable!=null)
                    &&tickets.fullDemand(entry.getKey().pack()).filter(current.demand::equals).isPresent()
                    &&!lighting.isAwaitingLight(entry.getKey())&&work.get(entry.getKey())==current) {
                current.readyOrder=++lastReadyOrder;
                pendingAdmissions--;
                current.halo=Map.of();
                becameFull.accept(entry.getKey());
                if(pendingAdmissions==0)break;
            }
        }
    }

    private void setDemand(Work current,ChunkDistanceManager.Demand demand) {
        if(current.pendingAdmission())pendingAdmissions--;
        current.demand=demand;current.readyOrder=0;
        if(current.pendingAdmission())pendingAdmissions++;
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
        recordWrite(position);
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
        if(work.remove(position,current)){
            if(current.pendingAdmission())pendingAdmissions--;
            if(!current.job.isDone())withdrawing.put(position,current.job);
        }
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
            work.clear();withdrawing.clear();pendingAdmissions=0;
        }
    }
}
