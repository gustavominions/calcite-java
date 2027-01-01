package calcite.runtime;

import calcite.world.SavedWorldStart;

import calcite.game.ChunkDistanceManager;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPacket;
import calcite.world.ChunkPos;
import calcite.world.StockWorldGeneration;
import calcite.world.FreshStockLighting;
import calcite.world.FreshStockDecoration;
import java.util.List;
import calcite.world.SavedChunkTicks;
import calcite.world.ChunkNbtDocument;
import calcite.world.SavedChunkFeed;
import calcite.world.SavedWorldWritePlan;
import calcite.world.LiveChunkLighting;
import calcite.world.LiveChunkEditor;
import calcite.world.LegacyTerrainBlender;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.OptionalLong;
import java.util.Map;
import java.util.Set;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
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
    public sealed interface BorderInput permits BorderSlot,SavedBorder,TerrainInput {}
    public enum BorderSlot implements BorderInput { MISSING, OCCUPIED }
    public record TerrainInput(ChunkNbtDocument document,boolean strictLegacyBorder,boolean zeroStructureBorder,boolean positiveStructureBorder) implements BorderInput {
        public TerrainInput {
            if((strictLegacyBorder?1:0)+(zeroStructureBorder?1:0)+(positiveStructureBorder?1:0)>1)
                throw new IllegalArgumentException("incompatible terrain border receipts");
        }
        public TerrainInput(ChunkNbtDocument document){this(document,false,false,false);}
        public TerrainInput(ChunkNbtDocument document,boolean strictLegacyBorder){this(document,strictLegacyBorder,false,false);}
        public TerrainInput(ChunkNbtDocument document,boolean strictLegacyBorder,boolean zeroStructureBorder){this(document,strictLegacyBorder,zeroStructureBorder,false);}
    }
    public sealed interface SavedBorder extends BorderInput,BorderBody permits SavedSpawn,SavedFlatDecoration,SavedDecoration,ResumedTerrain,SavedPositiveLit {
        ChunkNbtDocument document();
    }
    public record SavedDecoration(ChunkNbtDocument document) implements SavedBorder {
        public SavedDecoration { Objects.requireNonNull(document); }
    }
    public record SavedFlatDecoration(ChunkNbtDocument document) implements SavedBorder {
        public SavedFlatDecoration { Objects.requireNonNull(document); }
    }
    public record SavedSpawn(ChunkNbtDocument document) implements SavedBorder {
        public SavedSpawn { Objects.requireNonNull(document); }
    }
    /** Already-lit positive old saved body; no generation cohort or parked write. */
    public static final class SavedPositiveLit implements SavedBorder {
        private final ChunkNbtDocument document;
        private final List<ChunkNbtDocument> inputs;
        private final StockWorldGeneration.PositiveBorderReceipt receipt;
        private SavedPositiveLit(ChunkNbtDocument document,List<ChunkNbtDocument> inputs,
                                 StockWorldGeneration.PositiveBorderReceipt receipt){
            this.document=document;this.inputs=List.copyOf(inputs);this.receipt=receipt;
        }
        public ChunkNbtDocument document(){return document;}
        public StockWorldGeneration.PositiveBorderReceipt receipt(){return receipt;}
        public boolean matches(List<ChunkNbtDocument> now)throws IOException{return sameInputs(inputs,now);}
    }
    /** Decoration at level 34 is detached. Only the storage owner can accept its inputs for FULL. */
    public static final class ResumedTerrain implements SavedBorder {
        private final ChunkNbtDocument document;
        private final List<ChunkNbtDocument> inputs;
        private final Map<ChunkPos,FreshStockDecoration.Column> columns;
        private final boolean strictLegacyBorder,zeroStructureBorder;
        private final StockWorldGeneration.PositiveBorderReceipt positiveReceipt;
        private ResumedTerrain(ChunkNbtDocument document,List<ChunkNbtDocument> inputs,
                Map<ChunkPos,FreshStockDecoration.Column> columns,boolean strictLegacyBorder,boolean zeroStructureBorder,
                StockWorldGeneration.PositiveBorderReceipt positiveReceipt){
            this.document=document;this.inputs=List.copyOf(inputs);this.columns=Map.copyOf(columns);
            this.strictLegacyBorder=strictLegacyBorder;this.zeroStructureBorder=zeroStructureBorder;this.positiveReceipt=positiveReceipt;
        }
        public ChunkNbtDocument document(){return document;}
        public boolean strictLegacyBorder(){return strictLegacyBorder;}
        public boolean zeroStructureBorder(){return zeroStructureBorder;}
        public StockWorldGeneration.PositiveBorderReceipt positiveReceipt(){return positiveReceipt;}
        public Map<ChunkPos,FreshStockDecoration.Column> columns(){return columns;}
        public boolean matches(List<ChunkNbtDocument> now)throws IOException{return sameInputs(inputs,now);}
    }
    @FunctionalInterface public interface BorderProbe {
        boolean missing(ChunkPos position)throws IOException;
        default BorderInput inspect(ChunkPos position)throws IOException {
            return missing(position)?BorderSlot.MISSING:BorderSlot.OCCUPIED;
        }
    }

    /** Reading a saved slot can hand its remaining feature passes back to the ticket scheduler. */
    public sealed interface SavedRead {
        record Loaded(Optional<FreshStockLighting.Full> body) implements SavedRead {}
        @FunctionalInterface interface Finish {
            Optional<FreshStockLighting.Full> save(Map<ChunkPos,FreshStockDecoration.Column> columns)throws IOException;
        }
        record Resume(StockWorldGeneration.Cohort cohort,Finish finish) implements SavedRead {}
        record Promote(ResumedTerrain held,Finish finish) implements SavedRead {}
    }

    /** Physical stage read: a missing slot is different from an unsupported saved input. */
    public sealed interface StartsRead {
        enum Empty implements StartsRead { MISSING,REFUSED }
        record Loaded(ChunkNbtDocument document) implements StartsRead {}
    }
    /** Single-use detached POI/terrain before-image acceptance. It may stage an
     * ordinary repair only on the owning level, not while a search observes disk. */
    @FunctionalInterface public interface StartsAcceptance { boolean accept()throws IOException; }
    public interface Storage {
        default boolean supportsStartsStage()throws IOException{return false;}
        default StartsRead readStartsStage(ChunkPos at)throws IOException{return StartsRead.Empty.REFUSED;}
        default Optional<StartsAcceptance> prepareStartsAcceptance(ChunkPos at,ChunkNbtDocument doc,
                boolean generated,AtomicBoolean permitted)throws IOException{return Optional.empty();}
        /** Park a fresh starts-only body if its physical slot is still absent. */
        default boolean parkStartsStage(ChunkPos at,ChunkNbtDocument document,AtomicBoolean permitted)throws IOException{return false;}
        /** Park only an accepted, private retrogen decoration while withdrawing its border.
         * The storage owner must compare the source and its whole detached neighborhood. */
        default boolean parkResumedBorder(ChunkPos at,ResumedTerrain held,Generate generator,AtomicBoolean permitted)throws IOException{return false;}
        /** Resolve a loaded document in the same template context as unheld starts. */
        default calcite.world.SavedStructureIndex structureIndex(ChunkNbtDocument document){return document.stockStructures();}
        /** Cannot assume unkeyed structure placement for custom or protected worlds. */
        default boolean stockLocateUnkeyed()throws IOException{return false;}
        /** Exact currently held ordinary old FULL source only. Never load or write it. */
        default boolean proveHeldBlending(ChunkNbtDocument source)throws IOException{return false;}
        /** Exact physical before-image from the same admitted stock source.
         * This check must not load a holder, stage any POI or write. */
        default boolean proveRetainedSectionSource(StockWorldGeneration source,StockWorldGeneration.RetainedSource result)throws IOException{return false;}
        default boolean proveRetainedStreamCut(StockWorldGeneration source,StockWorldGeneration.RetainedStream stream)throws IOException{return false;}
        /** Issued only from the actual missing FULL read and its detached
         * saved-neighborhood cut, with exact physical source/absence. */
        default Optional<StockWorldGeneration.RetainedWorker> prepareRetainedForTicket(ChunkPos at,
                StockWorldGeneration source,List<ChunkNbtDocument> neighbors,AtomicBoolean permitted)throws IOException{return Optional.empty();}
        /** One-shot bound owner result; check the same physical source and
         * center absence inside the ordinary center publication lease. */
        default Optional<FreshStockLighting.Full> publishRetainedForTicket(ChunkPos at,
                StockWorldGeneration source,FreshStockLighting.Generated generated,AtomicBoolean permitted,
                java.util.function.Consumer<Boolean> origin,RetainedPublication proof)throws IOException{return Optional.empty();}
        /** Revalidate the complete already-held ordinary stock upgrade read cut. No generation or source loading. */
        default boolean proveDryUpgrade(ChunkPos center,List<ChunkNbtDocument> source,boolean chestCenter)throws IOException{return false;}
        /** Native StructureCheck's saved-start scan, distinct from loading the pieces for geometry. */
        default StockLocateStarts locateStarts(ChunkPos at)throws IOException{return StockLocateStarts.unknown(at);}
        /** Read only a saved start index; never promote a proto or publish a generated column. */
        default Optional<calcite.world.SavedStructureIndex> savedStarts(ChunkPos at)throws IOException{return Optional.empty();}
        /** Read-only absence check. Unlike load with a generator this must never finish a saved protochunk. */
        default Optional<BorderProbe> borderProbe(){return Optional.empty();}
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
        /** A saved border document is only a hint. A FULL read must still compare against storage. */
        default Optional<FreshStockLighting.Full> load(ChunkPos at,AtomicBoolean permit,Generate generate,SavedSpawn border)
                throws IOException { return load(at,permit,generate); }
        default Optional<FreshStockLighting.Full> load(ChunkPos at,AtomicBoolean permit,Generate generate,SavedBorder border)
                throws IOException {
            return border instanceof SavedSpawn spawned?load(at,permit,generate,spawned):load(at,permit,generate);
        }
        default SavedRead readForTicket(ChunkPos at,AtomicBoolean permit,Generate generate,SavedBorder held)throws IOException {
            return new SavedRead.Loaded(held==null?load(at,permit,generate):load(at,permit,generate,held));
        }
        /** Detached saved inputs around a generation cohort. Reading never creates a column. */
        default java.util.List<ChunkNbtDocument> neighbors(ChunkPos position)throws IOException {
            return java.util.List.of();
        }
        /** Exact already-read ordinary saved cut for a genuinely absent
         * fresh level-34 holder. No new generation or write authority. */
        record FreshBorderInputs(List<ChunkNbtDocument> documents,boolean parkable){
            public FreshBorderInputs{documents=List.copyOf(documents);}
        }
        default FreshBorderInputs freshBorderInputs(ChunkPos at,Generate generator,AtomicBoolean permitted)throws IOException{
            return new FreshBorderInputs(neighbors(at),false);
        }
        default boolean parkFreshBorder(ChunkPos at,FreshStockDecoration.Column body,List<ChunkNbtDocument> inputs,
                Generate generator,AtomicBoolean permitted,long gameTime,FreshBorderPark proof)throws IOException{return false;}

        /** Same ordinary terrain cut; a stock physical storage owner may
         * prove current finalized FULL input before normalizing it. */
        default List<ChunkNbtDocument> neighborsForPlainRetrogenBorder(ChunkPos position)throws IOException{
            return neighbors(position);
        }
        default Optional<StockWorldGeneration.Cohort> resumeFinalizedPlainRetrogenBorder(
                ChunkNbtDocument center,List<ChunkNbtDocument> physical,Generate generator,AtomicBoolean permitted)throws IOException{
            return Optional.empty();
        }
        /** Only an actual zero-structure border request may use an extended
         * read-only physical starts/ref window. Never create missing slots. */
        default java.util.List<ChunkNbtDocument> neighborsForZeroStructureBorder(ChunkPos position)throws IOException {
            throw new IOException("storage cannot provide zero-structure border inputs");
        }
        /** Only a source-proved marked positive old border uses this
         * physical start window and opaque generator proof. */
        default java.util.List<ChunkNbtDocument> neighborsForPositiveStructureBorder(ChunkPos at)throws IOException{
            throw new IOException("storage cannot provide positive-structure border inputs");
        }
        default Optional<StockWorldGeneration.PositiveBorderResume> resumePositiveStructureBorder(
                ChunkNbtDocument center,List<ChunkNbtDocument> physical,Generate generator,AtomicBoolean permitted)throws IOException{
            return Optional.empty();
        }

        /** Recheck absence and the permit under the storage lock; return the existing column if present. */
        Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos position,FreshStockLighting.Generated generated,
                                                          AtomicBoolean permitted)throws IOException;
        /** Report the outcome while holding the storage publication lock, not from a prior existence check. */
        default Optional<FreshStockLighting.Full> publishForTicket(ChunkPos at,FreshStockLighting.Generated body,
                AtomicBoolean permit,java.util.function.Consumer<Boolean> outcome)throws IOException {
            return publishIfAbsent(at,body,permit); // unknown provenance: no load event for this publication
        }
        /** Publish a generated center with any changes to still-saved feature-stage borders. */
        default Optional<FreshStockLighting.Full> publishForTicket(ChunkPos at,FreshStockLighting.Generated body,
                AtomicBoolean permit,java.util.function.Consumer<Boolean> outcome,
                List<StockWorldGeneration.LateDecoration> late)throws IOException {
            if(!late.isEmpty())throw new IOException("storage cannot publish late decorated protochunks");
            return publishForTicket(at,body,permit,outcome);
        }
        /** Exact local PREGEN owner may require the actual stock source plan and constructor receipt.
         * Ordinary storage is unchanged; this is not a generic entity-sidecar publication path. */
        default boolean requiresGeneratedFarmProof(){return false;}
        default Optional<FreshStockLighting.Full> publishGeneratedFarm(ChunkPos at,FreshStockLighting.Generated body,
                FarmPublication proof,AtomicBoolean permit,java.util.function.Consumer<Boolean> outcome,
                List<StockWorldGeneration.LateDecoration> late)throws IOException{
            throw new IOException("storage has no exact generated farm owner");
        }
        /** One prospective owner edit; documents are immutable while the live
         * ticket permit is still checked at physical acceptance. */
        int REGION_PASS_LIMIT=16;
        record SaveRequest(ChunkPos position,ChunkNbtDocument expected,ChunkNbtDocument updated,AtomicBoolean permit) {
            public SaveRequest {
                Objects.requireNonNull(position);Objects.requireNonNull(expected);Objects.requireNonNull(updated);Objects.requireNonNull(permit);
            }
        }
        /** A single region pass, not a cross-region transaction or detached
         * permission to write after the world/owner has retired. */
        interface RegionWrite extends AutoCloseable {
            void publish()throws IOException;
            @Override void close();
        }
        interface RegionSave {
            boolean done();
            /** False only for a clean pre-publication refusal. */
            boolean await()throws IOException;
        }
        default Optional<RegionSave> beginOrdinaryRegion(List<SaveRequest> requests)throws IOException{return Optional.empty();}
        default boolean groupsOrdinaryRegion(){return false;}
        default boolean groupsPeriodicQueueRegion(){return false;}
        default boolean groupsMixedRosterTerrain(SavedWorldStart.MixedPlayerRoster roster){return roster==null&&groupsPeriodicQueueRegion();}
        default boolean savePeriodicQueueRegion(List<SaveRequest> requests)throws IOException{return false;}
        default Optional<RegionSave> beginPeriodicQueueRegion(List<SaveRequest> requests)throws IOException{return Optional.empty();}
        int PERIODIC_ROW_LIMIT=128;
        long PERIODIC_HELD_LIMIT=16L<<20;
        record PeriodicSave(SaveRequest request,boolean queues){}
        record PeriodicResult(Set<SaveRequest> accepted,Throwable failure){}
        interface PeriodicReceipt {
            int rowCount();
            long heldBytes();
            boolean done();
            PeriodicResult await()throws IOException;
            void finish(boolean liveAccepted)throws IOException;
        }
        /** Stage immutable raw rows only. The owning world must seal all
         * selected dimension stages before any physical work is submitted. */
        default Optional<PeriodicReceipt> stagePeriodicTerrain(List<PeriodicSave> requests,
                int remainingRows,long remainingBytes)throws IOException{return Optional.empty();}
        default Optional<PeriodicReceipt> stageMixedTerrain(List<PeriodicSave> requests,
                int remainingRows,long remainingBytes)throws IOException{return Optional.empty();}
        default Optional<PeriodicReceipt> stageMixedTerrain(List<PeriodicSave> requests,
                int remainingRows,long remainingBytes,SavedWorldStart.MixedPlayerRoster roster)throws IOException{
            return roster==null?stageMixedTerrain(requests,remainingRows,remainingBytes):Optional.empty();
        }

        default boolean groupsOrdinaryLightRegion(){return false;}
        default boolean groupsOrdinaryTerrainRegion(){return false;}
        default boolean pipelinesOrdinaryLightRegion(){return false;}
        default boolean pipelinesOrdinaryInhabitedRegion(){return false;}
        default Optional<RegionWrite> stageOrdinaryRegion(List<SaveRequest> requests)throws IOException{return Optional.empty();}
        /** Implementations can keep their existing serialization monitor
         * across stage and commit, until the native region inbox is ported. */
        default boolean saveOrdinaryRegion(List<SaveRequest> requests)throws IOException{return false;}
        /** Exact typed zero-seed pending chest + its owned sequence bank.
         * Other storage owners do not acquire this cross-file authority. */
        default boolean stockPendingChestSequenceReady()throws IOException{return false;}
        default boolean stockPendingChestColumnsReady(boolean sequence)throws IOException{return false;}
        default boolean saveStockPendingChestSequence(SaveRequest request,StockPendingChestSequenceCut cut)throws IOException{return false;}
        default boolean saveStockPendingChestColumns(List<SaveRequest> requests,StockPendingChestSequenceCut cut)throws IOException{return false;}
        /** Compare and persist an edited document under the same storage lease. */
        default void save(ChunkPos position,ChunkNbtDocument expected,ChunkNbtDocument updated,
                          AtomicBoolean permitted)throws IOException {
            throw new IOException("stock chunk storage does not support edits");
        }
        /** Actual live light-engine publication. Most storage owners use
         * their ordinary CAS; a private readmission can restrict this route
         * to lighting-only changes without permitting generic gameplay. */
        default void saveLighting(ChunkPos position,ChunkNbtDocument expected,ChunkNbtDocument updated,
                                  AtomicBoolean permitted)throws IOException {save(position,expected,updated,permitted);}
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
        /** Optional exact saved-input border lane, separate from the prior
         * legacy FULL fallback and its historical read-only dependencies. */
        default StockWorldGeneration.Cohort resumeStrictLegacyBorder(ChunkPos position,List<ChunkNbtDocument> neighbors)
                throws IOException {
            throw new UnsupportedOperationException("generator does not support strict legacy border");
        }
        default StockWorldGeneration.Cohort resumeZeroStructureRetrogen(ChunkPos position,List<ChunkNbtDocument> neighbors)
                throws IOException {
            throw new UnsupportedOperationException("generator cannot prove zero structure influence");
        }
    }
    private sealed interface BorderBody permits Decorated,SavedBorder {}
    // The room receipt belongs only to the actual fresh stock border worker.
    // It never authorizes reuse: the same border epoch and physical inputs
    // must still pass the existing FULL owner's checks.
    private record Decorated(Map<ChunkPos,FreshStockDecoration.Column> columns,
                             List<ChunkNbtDocument> inputs,List<StockWorldGeneration.LateDecoration> late,
                             List<LegacyTerrainBlender.PackedReceipt> blending,boolean parkable,
                             GenerationCpuRoom freshFinishRoom) implements BorderBody {}
    private record Border(ChunkDistanceManager.Demand demand,AtomicBoolean permit,CompletableFuture<BorderBody> job) {}
    /** Single-use capability minted by the actual retiring holder, not by
     * a direct storage caller or a detached synthetic column. */
    public static final class FreshBorderPark {
        private final Generate generator;private final ChunkPos at;private final FreshStockDecoration.Column body;
        private final List<ChunkNbtDocument> inputs;private final AtomicBoolean permit;private boolean claimed;
        private FreshBorderPark(Generate generator,ChunkPos at,FreshStockDecoration.Column body,List<ChunkNbtDocument> inputs,AtomicBoolean permit){
            this.generator=generator;this.at=at;this.body=body;this.inputs=inputs;this.permit=permit;
        }
        public synchronized boolean claim(Generate generator,ChunkPos at,FreshStockDecoration.Column body,List<ChunkNbtDocument> inputs,AtomicBoolean permit){
            if(claimed||this.generator!=generator||!this.at.equals(at)||this.body!=body||this.inputs!=inputs||this.permit!=permit||!permit.get())return false;
            claimed=true;return true;
        }
    }

    /** A worker owns only the immutable returned halo cut, not the live holder's fields. */
    private sealed interface PendingPublication permits GeneratedPending,SavedPending,RetainedPrepared,RetainedGeneratedPending{}
    private record GeneratedPending(FreshStockLighting.Generated full,List<StockGenerationFarm.Animal> animals,
                               List<StockWorldGeneration.LateDecoration> late,List<LegacyTerrainBlender.PackedReceipt> blending,
                               boolean strictFarm) implements PendingPublication{}
    private record RetainedPrepared(StockWorldGeneration.RetainedWorker worker,long time) implements PendingPublication{}
    private record RetainedGeneratedPending(StockWorldGeneration.RetainedFinish finish,FreshStockLighting.Generated generated) implements PendingPublication{}
    /** Issued only by the current center's owner after the actual native
     * intermediate stream and terminal stage. No generic storage caller can
     * mint permission for a different body, generator or withdrawn permit. */
    public static final class RetainedPublication{
        private final StockWorldGeneration source;
        private final StockWorldGeneration.RetainedFinish finish;
        private final FreshStockLighting.Generated body;
        private final AtomicBoolean permit;
        private boolean claimed;
        private RetainedPublication(StockWorldGeneration source,StockWorldGeneration.RetainedFinish finish,
                                    FreshStockLighting.Generated body,AtomicBoolean permit){
            this.source=source;this.finish=finish;this.body=body;this.permit=permit;
        }
        public StockWorldGeneration.RetainedStream stream(){return finish.stream();}
        public synchronized boolean claim(StockWorldGeneration stock,ChunkPos at,FreshStockLighting.Generated body,AtomicBoolean permit){
            if(claimed||source!=stock||this.body!=body||this.permit!=permit||!permit.get()||
                    !finish.stream().center().equals(at)||!finish.stream().belongsTo(stock))return false;
            claimed=true;return true;
        }
    }
    /** Single-use proof produced only from the live ticket worker's exact source plan and
     * owner-thread saved constructor results. A direct storage caller cannot mint it. */
    public static final class FarmPublication {
        private final Generate generator;private final ChunkPos at;private final FreshStockLighting.Generated body;
        private boolean claimed;
        private FarmPublication(Generate generator,ChunkPos at,FreshStockLighting.Generated body){
            this.generator=generator;this.at=at;this.body=body;
        }
        public synchronized boolean claim(Generate generator,ChunkPos at,FreshStockLighting.Generated body){
            if(claimed||this.generator!=generator||!this.at.equals(at)||this.body!=body)return false;
            claimed=true;return true;
        }
    }
    private record SavedPending(SavedRead.Finish finish,Map<ChunkPos,FreshStockDecoration.Column> columns,
                                StockWorkReceipt.JobKind kind) implements PendingPublication{
        SavedPending{columns=java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(columns));}
    }
    private record HaloRead(ChunkDistanceManager.Demand demand,FreshStockLighting.Full body,
                            long revision,Map<ChunkPos,FreshStockLighting.Full> halo,Set<ChunkPos> missing,PendingPublication publication,
                            List<LegacyTerrainBlender.PackedReceipt> blending){
        HaloRead(ChunkDistanceManager.Demand demand,FreshStockLighting.Full body,long revision,
                 Map<ChunkPos,FreshStockLighting.Full> halo,Set<ChunkPos> missing){
            this(demand,body,revision,halo,missing,null,List.of());
        }
        HaloRead(ChunkDistanceManager.Demand demand,FreshStockLighting.Full body,long revision,
                 Map<ChunkPos,FreshStockLighting.Full> halo,Set<ChunkPos> missing,PendingPublication publication){
            this(demand,body,revision,halo,missing,publication,List.of());
        }
        HaloRead{halo=Map.copyOf(halo);missing=Set.copyOf(missing);blending=List.copyOf(blending);}
    }
    private static Optional<HaloRead> afterBlending(Optional<HaloRead> read,boolean generated,List<LegacyTerrainBlender.PackedReceipt> blending){
        if(!generated||blending.isEmpty())return read;
        return read.map(r->new HaloRead(r.demand(),r.body(),r.revision(),r.halo(),r.missing(),r.publication(),blending));
    }
    // Native Level.blended is metadata retained with a holder, NOT a dirty mark.
    private record HeldBlending(CompoundTag original,CompoundTag packed){}
    private record PassiveTimerChange(CompoundTag before,CompoundTag after,boolean gateway){}
    private static final class Work {
        ChunkDistanceManager.Demand demand;
        final AtomicBoolean permitted=new AtomicBoolean(true);
        Future<Optional<HaloRead>> job;
        FreshStockLighting.Full full;
        // Generated section changes are live, not independently unsaved.
        // Keep the exact physical before-image for a later ordinary save.
        ChunkNbtDocument retainedSectionBefore;
        LiveDecorationJobs.RetainedJob retainedJob;
        Map<ChunkPos,FreshStockLighting.Full> halo=Map.of();
        long haloRevision;
        boolean haloPreparing,haloNeedsRead;
        ChunkDistanceManager.Demand haloJobDemand;
        AtomicBoolean haloPermit;
        Set<ChunkPos> missingHalo=Set.of();
        int haloRetryWait,haloBackoff=1;
        long readyOrder;
        long inhabitedDelta;
        // Local, canonical timer turns are live immediately, but join the
        // same durable column cut as queues/inhabited time.
        Map<calcite.game.BlockPos,PassiveTimerChange> passiveTimers=Map.of();
        FreshStockLighting.Full passiveTimerView;
        boolean beenFull;
        boolean returningFull;
        Boolean generated = false;
        SavedChunkFeed.LoadedChunk editable;
        boolean pinned;
        HeldBlending blending;
        boolean blendingSeen;
        IOException failure;
        Work(ChunkDistanceManager.Demand demand){this.demand=demand;}
    }
    private final Thread owner=Thread.currentThread();
    private final ChunkDistanceManager tickets;
    private final Storage storage;
    private final Optional<BorderProbe> borderProbe;
    private final Map<ChunkPos,Border> borders=new java.util.LinkedHashMap<>();
    private final Map<ChunkPos,ChunkDistanceManager.Demand> deferredBorders=new HashMap<>();
    private final Generate generate;
    private StockSpawnSettings generationFarmSettings;
    private LiveItemEntities generationFarmOwner;
    void bindGenerationFarm(StockSpawnSettings settings,LiveItemEntities owner){
        check();
        if(generationFarmOwner!=null)throw new IllegalStateException("generation farm already bound");
        if(generate instanceof StockWorldGeneration stock&&stock.stockInitialFarmGeneration()){
            generationFarmSettings=Objects.requireNonNull(settings);generationFarmOwner=Objects.requireNonNull(owner);
        }
    }
    private final ExecutorService workers;
    private final LiveDecorationJobs decorations;
    private final boolean sky;
    private final SavedChunkFeed.Dimension dimension;
    private final SavedChunkTicks tickCodec;
    private final LongSupplier gameTime;
    private final java.util.function.Consumer<ChunkPos> becameFull;
    private TicketedStockLevel.ChunkEvents chunkEvents;

    Runnable listen(TicketedStockLevel.ChunkEvents sink) {
        check();
        if (chunkEvents != null) throw new IllegalStateException("chunk event owner already bound");
        chunkEvents = Objects.requireNonNull(sink);
        return () -> {
            if(Thread.currentThread()!=owner)throw new IllegalStateException("foreign chunk event owner");
            if(chunkEvents==sink)chunkEvents=null;
        };
    }

    private void notice(ChunkPos at,Work body,Boolean generated) {
        var sink=chunkEvents;
        if (sink == null) return;
        boolean[] live={true};
        try {
            sink.changed(at,generated,() -> {
                if(Thread.currentThread()!=owner||!live[0])throw new IllegalStateException("expired chunk snapshot");
                return lighting.snapshot(at).orElseGet(() -> body.full==null?null:body.full.document());
            });
        } finally { live[0]=false; }
    }
    private final java.util.function.Consumer<LiveChunkEditor.Edit> lightPublished;
    private final LiveChunkLighting lighting;
    private java.util.function.BooleanSupplier emptyPregenRoster=()->false;
    void bindPregenRoster(java.util.function.BooleanSupplier empty){check();emptyPregenRoster=Objects.requireNonNull(empty);}
    private boolean localBulkLight,localLightHandoffPending;
    private void refreshPregenLight(){
        boolean pregen=stockReadyTape==null&&tickets.hasActivePregen();
        boolean empty=(pregen||localBulkLight||localLightHandoffPending)&&emptyPregenRoster.getAsBoolean();
        boolean quiet=pregen&&empty;
        if(quiet!=localBulkLight){
            localBulkLight=quiet;
            // A player admission never starts a handoff. Keep the original
            // immediate bulk retention toggle, even while export is fenced.
            localLightHandoffPending=empty&&stockReadyTape==null;
        }
        lighting.quietPregen(quiet);
        if(!localLightHandoffPending)return;
        if(!empty||stockReadyTape!=null||stopping||!lighting.boundedOwnerHandoff()){localLightHandoffPending=false;return;}
        if(!lightWrites.isEmpty()||!lightPublications.isEmpty()||!inhabitedDirty.isEmpty()||pendingInhabited!=null
                ||!lighting.settledOwnerHandoff())return;
        var owners=lighting.ownerHandoffPositions();
        if(owners.isEmpty()){localLightHandoffPending=false;return;}
        for(var at:owners){
            var w=work.get(at);
            if(w==null||w.full==null||w.editable==null||w.full.document()==null||w.pinned||!w.permitted.get()
                    ||w.demand!=null&&!tickets.fullDemand(at.pack()).filter(w.demand::equals).isPresent()){
                localLightHandoffPending=false;return;
            }
            var live=lighting.column(at).orElse(null);
            if(live==null||live.world()!=w.editable.world()){localLightHandoffPending=false;return;}
            // An awaited light halo has never been published FULL. Its
            // private projected document may be newer than the backing
            // unlit NBT, because collectLighting intentionally skips its
            // writes until it can light. Export its actual engine/body,
            // never that stale disk image, and leave its packet unexposed.
            if(live.originalDocument()!=w.full.document()&&(w.readyOrder!=0||!lighting.isAwaitingLight(at))){
                localLightHandoffPending=false;return;
            }
        }
        // One attempt per eligible mode edge. A reseed mismatch is a
        // refusal, not a retry loop; the old engine remains authoritative.
        localLightHandoffPending=false;
        var next=lighting.replaceSettledOwner(quiet);
        if(next.isEmpty())return;
        var packets=next.orElseThrow();
        // Native Export includes retained save-only light as a saved/read
        // seed. Its queued packet representation can change without any
        // canonical document write. Refresh only these same held images;
        // no publication/admission, generation or permit is advanced.
        for(var at:owners){
            var packet=packets.get(at);if(packet==null)continue;
            var w=work.get(at);var full=w.full;
            w.full=new FreshStockLighting.Full(packet,full.ticks(),full.document(),full.handoff());
        }
    }

    private final Map<ChunkPos,FreshStockLighting.Full> lightWrites=new java.util.LinkedHashMap<>();
    private final java.util.ArrayDeque<LiveChunkEditor.Edit> lightPublications=new java.util.ArrayDeque<>();
    private final Map<ChunkPos,Work> work=new HashMap<>();
    private final Map<ChunkPos,StockWorldGeneration.DetachedRetained> retainedSetsWaiting=new LinkedHashMap<>();
    /** One global decoration acknowledgment owns its complete bounded
     * set of independent physical retained inputs. Each accepted pending prefix has its own original
     * source/holder lifetime; one sibling never substitutes for another. */
    private static final class RetainedTarget{
        final StockWorldGeneration.RetainedInput input;
        final java.util.ArrayList<StockWorldGeneration.RetainedDecorationCompletion> waiting=new java.util.ArrayList<>();
        int waitingSets;
        LiveChunkLighting.PendingGeneratedSections pendingProof;
        Work held;
        ChunkNbtDocument document;
        long version;
        boolean refused;
        RetainedTarget(StockWorldGeneration.RetainedInput input){this.input=input;}
    }
    private static final class RetainedRun{
        LiveDecorationJobs.RetainedJob job;
        final StockWorldGeneration.RetainedStream stream;
        final ChunkDistanceManager.Demand demand;
        final AtomicBoolean permit;
        final LinkedHashMap<ChunkPos,RetainedTarget> targets;
        int accepted,sets;
        Work centerOwner;
        boolean terminal;
        RetainedRun(LiveDecorationJobs.RetainedJob job,ChunkDistanceManager.Demand demand,AtomicBoolean permit,
                    Work centerOwner,LinkedHashMap<ChunkPos,RetainedTarget> targets){
            this.job=job;this.stream=job.stream();this.demand=demand;this.permit=permit;this.centerOwner=centerOwner;this.targets=targets;
        }
        boolean hasWaiting(){for(var target:targets.values())if(!target.waiting.isEmpty())return true;return false;}
    }
    // Key by the actual requested center; each physical retained input is
    // independently located within the bounded active/pending receiver set.
    private final Map<ChunkPos,RetainedRun> retainedRuns=new LinkedHashMap<>();
    private final Map<ChunkPos,ChunkDistanceManager.Demand> retainedDeclined=new HashMap<>();
    private record StreamArrival(RetainedRun run,RetainedTarget target,LiveChunkLighting.GeneratedSectionPlan plan){}
    private RetainedRun retainedRunAt(ChunkPos at){
        for(var run:retainedRuns.values())if(run.targets.containsKey(at))return run;
        return null;
    }

    /** Explicit intermediate-only diagnostic entry. Normal requested FULL
     * uses startRetainedRun with its already existing Work and permit. */
    Optional<LiveDecorationJobs.RetainedJob> beginRetainedSectionJob(ChunkPos center,ChunkNbtDocument source)throws IOException{
        check();var demand=tickets.fullDemand(center.pack()).orElse(null);
        if(demand==null||work.containsKey(center)||!(generate instanceof StockWorldGeneration stock))return Optional.empty();
        return startRetainedRun(stock.beginRetainedStream(center,source),demand,new AtomicBoolean(true),null);
    }
    private Optional<LiveDecorationJobs.RetainedJob> startRetainedRun(StockWorldGeneration.RetainedWorker worker,
            ChunkDistanceManager.Demand demand,AtomicBoolean permit,Work centerOwner)throws IOException{
        var stream=worker.stream();var center=stream.center();var positions=stream.retainedPositions();
        if(stopping||stockReadyTape!=null||tickets.hasActivePregen()||!permit.get()||
                !tickets.fullDemand(center.pack()).filter(demand::equals).isPresent()||
                !(generate instanceof StockWorldGeneration stock)||!stream.belongsTo(stock)||
                !dimension.equals(new SavedChunkFeed.Dimension(-64,24,true))||
                work.get(center)!=centerOwner||centerOwner!=null&&(centerOwner.permitted!=permit||!centerOwner.demand.equals(demand))||
                borders.containsKey(center)||retainedRuns.containsKey(center)||retainedRuns.size()>=8)return Optional.empty();
        for(var at:positions)if(retainedSetsWaiting.containsKey(at)||retainedRunAt(at)!=null)return Optional.empty();
        if(!retainedColdAreaClear(stream,centerOwner)||!storage.proveRetainedStreamCut(stock,stream)||!retainedBarrierSettled())return Optional.empty();
        var targets=new LinkedHashMap<ChunkPos,RetainedTarget>();
        // Prepare every held identity before issuing the shared generator;
        // an unsupported sibling cannot launch a partial source owner.
        for(var at:positions){
            var target=new RetainedTarget(stream.input(at));var current=work.get(at);
            if(current!=null&&current.editable!=null){
                if(!retainedHeld(current,at)||current.retainedSectionBefore!=null||
                        LiveChunkLighting.prepareGeneratedSections(current.editable,stream,List.of(),current.editable.originalDocument(),0).isEmpty())
                    return Optional.empty();
                bindRetained(target,current);
            }
            targets.put(at,target);
        }
        var job=decorations.startRetained(worker,permit);
        retainedRuns.put(center,new RetainedRun(job,demand,permit,centerOwner,targets));return Optional.of(job);
    }
    private static boolean retainedArea(ChunkPos center,ChunkPos other){
        return Math.abs((long)center.x()-other.x())<=16&&Math.abs((long)center.z()-other.z())<=16;
    }
    private boolean retainedColdAreaClear(StockWorldGeneration.RetainedStream stream,Work centerOwner){
        var center=stream.center();var retained=stream.retainedPositions();
        if(work.get(center)!=centerOwner)return false;
        for(var at:work.keySet())if(!retained.contains(at)&&!(at.equals(center)&&centerOwner!=null)&&retainedArea(center,at))return false;
        for(var at:borders.keySet())if(retainedArea(center,at))return false;
        for(var at:startsWork.keySet())if(retainedArea(center,at))return false;
        for(var at:withdrawing.keySet())if(retainedArea(center,at))return false;
        for(var at:retainedSetsWaiting.keySet())if(retainedArea(center,at))return false;
        for(var run:retainedRuns.values())if(run.stream!=stream&&retainedArea(center,run.stream.center()))return false;
        return true;
    }
    private boolean retainedBarrierSettled(){
        return pendingTerrain==null&&pendingInhabited==null&&lightWrites.isEmpty()&&lightPublications.isEmpty()&&lighting.settledForPeriodicSave();
    }
    private boolean retainedHeld(Work current,ChunkPos at){
        return current!=null&&current.permitted.get()&&current.failure==null&&current.editable!=null&&current.full!=null&&
                current.generated==Boolean.FALSE&&current.full.document()==current.editable.originalDocument()&&
                current.passiveTimers.isEmpty()&&current.blending==null&&!lighting.isAwaitingLight(at);
    }
    private static void bindRetained(RetainedTarget target,Work current){
        target.held=current;target.document=current.editable.originalDocument();target.version=current.editable.world().blockVersion();
    }
    private boolean retainedCurrent(RetainedTarget target,Work current,ChunkPos at){
        return !target.refused&&target.held==current&&retainedHeld(current,at)&&
                current.editable.originalDocument()==target.document&&current.editable.world().blockVersion()==target.version;
    }
    private boolean retainedTargetsCurrent(RetainedRun run){
        for(var row:run.targets.entrySet()){
            var target=row.getValue();var current=work.get(row.getKey());
            if(target.refused||target.held!=null&&!retainedCurrent(target,current,row.getKey()))return false;
        }
        return true;
    }
    private boolean acceptRetainedCompletion(RetainedRun run,StockWorldGeneration.RetainedDecorationCompletion event)throws IOException{
        var stream=run.stream;
        if(stopping||stockReadyTape!=null||!run.permit.get()||tickets.hasActivePregen()||
                !(generate instanceof StockWorldGeneration stock)||event.stream()!=stream||event.ordinal()!=run.accepted+1||
                !retainedBarrierSettled()||!tickets.fullDemand(stream.center().pack()).filter(run.demand::equals).isPresent())return false;
        var writes=event.decoration().sets();
        if(writes.size()>65536-run.sets||!retainedColdAreaClear(stream,run.centerOwner)||
                !storage.proveRetainedStreamCut(stock,stream))return false;
        // A single physical span verifies every original source and absence
        // before accepting any effect, including untouched seed-only inputs.
        // No independent N-times reopening of the same MCA per event.
        for(var target:run.targets.values())if(target.refused)return false;
        var counts=new HashMap<ChunkPos,Integer>();
        for(var set:writes){
            var at=new ChunkPos(set.x()>>4,set.z()>>4);
            if(!run.targets.containsKey(at)||run.targets.get(at).input.use()!=StockWorldGeneration.RetainedUse.TERRAIN)return false;
            counts.merge(at,1,Integer::sum);
        }
        var plans=new java.util.ArrayList<LiveChunkLighting.GeneratedSectionPlan>(Math.min(counts.size(),9));
        var pending=new LinkedHashSet<ChunkPos>();
        var pendingPlans=new LinkedHashMap<ChunkPos,LiveChunkLighting.PendingGeneratedPlan>();
        for(var row:run.targets.entrySet()){
            var at=row.getKey();var target=row.getValue();var current=work.get(at);int count=counts.getOrDefault(at,0);
            if(current==null||current.editable==null){
                if(target.held!=null)return false;
                if(count!=0){
                    if(target.pendingProof==null)target.pendingProof=LiveChunkLighting.pendingGeneratedSections(target.input);
                    var plan=target.pendingProof.prepare(event).orElse(null);
                    if(plan==null)return false;
                    pending.add(at);pendingPlans.put(at,plan);
                }
            }else{
                if(!retainedHeld(current,at)||!target.waiting.isEmpty())return false;
                if(target.held==null){
                    if(current.retainedSectionBefore!=null||
                            LiveChunkLighting.prepareGeneratedSections(current.editable,stream,List.of(),current.editable.originalDocument(),0).isEmpty())return false;
                    bindRetained(target,current);
                }
                if(!retainedCurrent(target,current,at))return false;
                if(count!=0){
                    var plan=LiveChunkLighting.prepareGeneratedSections(current.editable,stream,List.of(event),target.document,target.version).orElse(null);
                    if(plan==null)return false;plans.add(plan);
                }
            }
        }
        // Exactly one claim for the entire event, after all per-source
        // preflights. No earlier sibling mutation can survive a later refusal.
        if(!event.claimFor(stock))return false;
        if(!plans.isEmpty()){
            var applied=lighting.generatedSections(plans,writes,pending);
            for(var row:applied.entrySet()){
                var at=row.getKey();var holder=work.get(at);
                installRetainedSectionView(at,holder,row.getValue());bindRetained(run.targets.get(at),holder);
            }
        }
        // Absent bodies keep only their own subsequences, in native event
        // order. The global event is immutable; neither source can claim it twice.
        for(var at:pending){
            var target=run.targets.get(at);target.pendingProof.accept(pendingPlans.get(at));
            target.waiting.add(event);target.waitingSets+=counts.get(at);
        }
        run.accepted++;run.sets+=writes.size();return true;
    }

    /** Observe at most one actual completion per active worker at this owner
     * barrier. Workers wait asynchronously for acknowledgment, so even the
     * empty native events cannot be skipped or collapsed into FINISH. */
    void pollRetainedSectionJobs()throws IOException{
        check();
        for(var slot:List.copyOf(retainedRuns.entrySet())){
            var run=slot.getValue();var stream=run.stream;
            IOException refusal=null;
            if(!run.terminal){
                var job=run.job;
                if(!run.permit.get()||!tickets.fullDemand(stream.center().pack()).filter(run.demand::equals).isPresent())job.cancel();
                else {
                    var event=job.completion();
                    if(event!=null){
                        boolean accepted=false;
                        try{accepted=acceptRetainedCompletion(run,event);}
                        catch(IOException failure){refusal=failure;}
                        finally{job.resolve(event,accepted);}
                        if(!accepted&&refusal==null)refusal=new IOException("retained decoration source/owner changed before completion "+event.ordinal());
                    }
                }
                if(job.workerDone().isDone()){
                    // A pending receiver keeps only the immutable accepted
                    // events and READ, never the generator cursor or 3x3
                    // final output held by the worker's completion Future.
                    run.terminal=true;run.job=null;
                    try{
                        var result=job.workerDone().join(); // observed, never blocks the level
                        if(result!=null){
                            if(result.stream()!=stream||result.completedDecorations()!=run.accepted)
                                throw new IOException("retained FINISH overtook its native decoration barriers");
                            if(!(generate instanceof StockWorldGeneration stock)||!run.permit.get()||
                                    !tickets.fullDemand(stream.center().pack()).filter(run.demand::equals).isPresent()||
                                    !retainedColdAreaClear(stream,run.centerOwner)||!storage.proveRetainedStreamCut(stock,stream)||
                                    !retainedTargetsCurrent(run))
                                throw new IOException("retained FINISH lost the accepted READ/holder");
                        }
                        job.finishOnOwner(result);
                    }catch(IOException failure){
                        job.refuseFinish(failure);
                        if(refusal==null)refusal=failure;else refusal.addSuppressed(failure);
                    }catch(java.util.concurrent.CompletionException failure){
                        var missed=new IOException("retained worker failed before FINISH",failure.getCause());
                        job.refuseFinish(missed);
                        if(refusal==null)refusal=missed;else refusal.addSuppressed(missed);
                    }
                }
            }
            if(refusal!=null&&run.centerOwner!=null){
                run.centerOwner.failure=refusal;run.centerOwner.permitted.set(false);
            }
            if(run.terminal&&run.centerOwner!=null&&!run.centerOwner.permitted.get()&&run.centerOwner.job.isDone())
                run.centerOwner=null;
            if(run.terminal&&run.centerOwner==null&&!run.hasWaiting())retainedRuns.remove(slot.getKey(),run);
            if(refusal!=null)throw refusal;
        }
    }
    int retainedWaitingSets(LiveDecorationJobs.RetainedJob job){
        check();var run=retainedRuns.get(job.stream().center());if(run==null||run.stream!=job.stream())return 0;
        int total=0;for(var target:run.targets.values())total+=target.waitingSets;return total;
    }
    private void retireWaitingTarget(RetainedRun run,RetainedTarget target){
        target.refused=true;target.waiting.clear();target.waitingSets=0;target.pendingProof=null;
        if(run.job!=null)run.job.cancel();
        if(run.centerOwner!=null)run.centerOwner.permitted.set(false);
        if(run.terminal&&run.centerOwner==null&&!run.hasWaiting())retainedRuns.remove(run.stream.center(),run);
    }
    private StreamArrival prepareStreamArrival(ChunkPos at,Work current,SavedChunkFeed.LoadedChunk body)throws IOException{
        var run=retainedRunAt(at);
        if(run==null)return null;
        var target=run.targets.get(at);
        if(target.refused||target.held!=null)return null;
        if(stopping||stockReadyTape!=null||!(generate instanceof StockWorldGeneration stock)||
                !current.permitted.get()||current.generated!=Boolean.FALSE||!storage.proveRetainedSectionSource(stock,target.input)){
            retireWaitingTarget(run,target);
            throw new IOException("retained waiting decoration stream lost physical source at "+at);
        }
        var plan=LiveChunkLighting.prepareGeneratedSections(body,run.stream,target.waiting,body.originalDocument(),0).orElse(null);
        if(plan==null){
            retireWaitingTarget(run,target);
            throw new IOException("retained waiting decoration stream lost its body at "+at);
        }
        return new StreamArrival(run,target,plan);
    }
    private void applyStreamArrival(ChunkPos at,Work holder,StreamArrival arrival){
        var run=arrival.run();var target=arrival.target();applyRetainedSectionSets(at,holder,arrival.plan());
        bindRetained(target,holder);target.waiting.clear();target.waitingSets=0;target.pendingProof=null;
        if(run.terminal&&run.centerOwner==null&&!run.hasWaiting())retainedRuns.remove(run.stream.center(),run);
    }
    private boolean retainedReserved(ChunkPos at,boolean full){
        if(retainedRuns.isEmpty())return false;
        for(var run:retainedRuns.values())if(run.centerOwner!=null&&retainedArea(run.stream.center(),at)){
            if(full&&(at.equals(run.stream.center())||run.stream.retainedPositions().contains(at)))continue;
            return true;
        }
        return false;
    }
    private void releaseRetainedCenter(Work owner){
        if(owner.retainedJob==null)return;
        var at=owner.retainedJob.stream().center();var run=retainedRuns.get(at);
        if(run!=null&&run.centerOwner==owner){
            run.centerOwner=null;
            if(run.terminal&&!run.hasWaiting())retainedRuns.remove(at,run);
        }
        owner.retainedJob=null;
    }
    private void cancelRetainedCenter(Work owner){
        if(owner.retainedJob==null)return;
        owner.retainedJob.cancel();
        if(owner.job.isDone())releaseRetainedCenter(owner);
    }
    private void cancelRetainedJobs(){
        for(var run:retainedRuns.values()){
            if(run.job!=null)run.job.cancel();
            if(run.centerOwner!=null)run.centerOwner.permitted.set(false);
        }
    }

    /** The owner-side Done.Decorated effects, in the worker's order. An absent
     * body receives an immutable waiting receipt; no new ticket is asked.
     * This legacy detached diagnostic stays separate from the actual
     * production intermediate decoration barriers above. */
    boolean acceptRetainedSectionSets(StockWorldGeneration.DetachedRetained receipt)throws IOException{
        check();
        if(stopping||stockReadyTape!=null||tickets.hasActivePregen()||
                !(generate instanceof StockWorldGeneration stock)||!receipt.availableFor(stock)||
                !dimension.equals(new SavedChunkFeed.Dimension(-64,24,true)))return false;
        var at=receipt.retainedPosition();var current=work.get(at);
        if(retainedSetsWaiting.containsKey(at)||retainedRunAt(at)!=null||retainedSetsWaiting.size()>=8)return false;
        // A handed save must be acknowledged before capturing a new mutable
        // body. Refuse unrelated unsettled work rather than forcing its I/O.
        if(pendingTerrain!=null||pendingInhabited!=null||!lightWrites.isEmpty()||!lightPublications.isEmpty()||
                !lighting.settledForPeriodicSave()||!storage.proveRetainedSectionSource(stock,receipt))return false;
        if(current==null||current.editable==null){
            if(!receipt.claimFor(stock))return false;
            retainedSetsWaiting.put(at,receipt);return true;
        }
        if(!current.permitted.get()||current.failure!=null||current.retainedSectionBefore!=null||
                current.generated!=Boolean.FALSE||current.full.document()!=current.editable.originalDocument()||
                !current.passiveTimers.isEmpty()||current.blending!=null||lighting.isAwaitingLight(at))return false;
        var plan=LiveChunkLighting.prepareGeneratedSections(current.editable,receipt).orElse(null);
        if(plan==null||!receipt.claimFor(stock))return false;
        applyRetainedSectionSets(at,current,plan);return true;
    }
    private LiveChunkLighting.GeneratedSectionPlan prepareWaitingSectionSets(ChunkPos at,Work current,
            SavedChunkFeed.LoadedChunk body)throws IOException{
        var waiting=retainedSetsWaiting.get(at);if(waiting==null)return null;
        // Reject a replacement, normalized, withdrawn or newer physical body;
        // never replay a stale receipt on its successor.
        if(stopping||stockReadyTape!=null||!(generate instanceof StockWorldGeneration stock)||
                !current.permitted.get()||current.generated!=Boolean.FALSE||!storage.proveRetainedSectionSource(stock,waiting)){
            retainedSetsWaiting.remove(at,waiting);
            throw new IOException("retained generated sections lost their physical source at "+at);
        }
        var plan=LiveChunkLighting.prepareGeneratedSections(body,waiting).orElse(null);
        if(plan==null){
            retainedSetsWaiting.remove(at,waiting);
            throw new IOException("retained generated sections lost their body at "+at);
        }
        return plan;
    }
    private void applyRetainedSectionSets(ChunkPos at,Work current,LiveChunkLighting.GeneratedSectionPlan plan){
        installRetainedSectionView(at,current,lighting.generatedSections(plan));
    }
    private void installRetainedSectionView(ChunkPos at,Work current,SavedChunkFeed.LoadedChunk live){
        if(live==current.editable)return;
        var previous=current.full;
        if(current.retainedSectionBefore==null)current.retainedSectionBefore=previous.document();
        // A future send uses the new section palette with the previously
        // accepted packet's light and BE rows; no existing viewer is told.
        var packet=ChunkPacket.fromWorld(at,live.world(),previous.packet().light(),live.projected());
        current.full=new FreshStockLighting.Full(packet,previous.ticks(),live.originalDocument());
        current.editable=live;
        current.passiveTimerView=null;
    }
    private final LinkedHashSet<ChunkPos> inhabitedDirty=new LinkedHashSet<>();
    private InhabitedPass pendingInhabited;
    private PeriodicTerrain pendingTerrain;
    private final Map<ChunkPos,Future<?>> withdrawing=new HashMap<>();
    private record StartsBody(ChunkNbtDocument document,boolean generated,StartsAcceptance acceptance){}
    private static final class StartsWork {
        final ChunkDistanceManager.Demand demand;
        final AtomicBoolean permitted=new AtomicBoolean(true);
        Future<Optional<StartsBody>> job;
        StartsBody accepted;
        boolean declined,audited;
        StartsWork(ChunkDistanceManager.Demand demand){this.demand=demand;}
    }
    private final Map<ChunkPos,StartsWork> startsWork=new LinkedHashMap<>();
    private boolean startsStageUsed,locateReadTurn,recordedManagedTurn;
    private java.util.function.Consumer<ChunkPos> startsChanged=ignored->{};
    void onStartsChanged(java.util.function.Consumer<ChunkPos> changed){check();startsChanged=Objects.requireNonNull(changed);}

    boolean supportsStartsStage()throws IOException{
        check();return (stockReadyTape==null||stockReadyTape.stockLocateAudit())&&storage.supportsStartsStage()
                &&generate instanceof StockWorldGeneration stock&&!stock.knownLocateNames().isEmpty();
    }
    /** Explicit level-44 owner turn. Ordinary FULL and light-border scheduling do not
     * launch these new workers, and diagnostic tapes still refuse this unported cut. */
    boolean advanceStartsStage(ChunkPos at)throws IOException{
        check();if(stopping||retainedReserved(at,false)||!supportsStartsStage()||stockReadyTape!=null&&!locateReadTurn||
                tickets.loadingLevel(at.pack())<=ChunkDistanceManager.LIGHT_BORDER)return false;
        var demand=tickets.startsDemand(at.pack()).orElse(null);
        var current=startsWork.get(at);
        if(current!=null&&!current.demand.equals(demand)){retireStarts(at,current);current=null;}
        if(demand==null)return false;
        if(current==null){
            if(inFlight()>=flightLimit()||startsWork.size()>=32)return false;
            var prior=withdrawing.get(at);
            if(prior!=null){if(!prior.isDone())return false;withdrawing.remove(at);}
            var stock=(StockWorldGeneration)generate;var made=new StartsWork(demand);
            made.audited=recordedManagedTurn;
            var issued=made.audited?issueJob(StockWorkReceipt.JobKind.STARTS,at,demand):null;
            var room=stockReadyTape==null?decorations.cpuRoom():null;
            Future<Optional<StartsBody>> job=workers.submit(()->{
                if(!made.permitted.get())return Optional.empty();
                var read=storage.readStartsStage(at);
                if(!made.permitted.get())return Optional.empty();
                ChunkNbtDocument doc;boolean generated;
                if(read instanceof StartsRead.Loaded loaded){doc=loaded.document();generated=false;}
                else{
                    if(read!=StartsRead.Empty.MISSING)return Optional.empty();
                    // CAL-3106 Job.Starts is a CPU job only for a fresh supported source.
                    // The surrounding physical look and its subsequent POI/save acceptance
                    // are deliberately outside both the wait and the timing.
                    Optional<ChunkNbtDocument> fresh;
                    if(room==null)fresh=stock.freshLocateStarts(at);
                    else{
                        if(!stock.supportsFreshLocateStarts(at))return Optional.empty();
                        room.waitBeforeStage(made.permitted);
                        if(!made.permitted.get())return Optional.empty();
                        long began=room.stageStarted();
                        try{fresh=stock.freshLocateStarts(at);}
                        finally{room.stageFinished(began);}
                    }
                    if(fresh.isEmpty()||!made.permitted.get())return Optional.empty();
                    doc=fresh.orElseThrow();generated=true;
                }
                // Native waits for both actual terrain/start and POI reads before
                // accepting a proto. The search-only storage scan remains read-only.
                return storage.prepareStartsAcceptance(at,doc,generated,made.permitted)
                        .filter(ignored->made.permitted.get()).map(accept->new StartsBody(doc,generated,accept));
            });
            made.job=made.audited?ownJob(issued,job):job;
            startsWork.put(at,made);startsStageUsed=true;return false;
        }
        if(current.accepted!=null)return true;
        if(current.declined||!startsDone(current))return false;
        try{
            var body=current.job.get();
            if(body.isEmpty()){current.declined=true;return false;}
            var got=body.orElseThrow();
            if(!got.document().position().equals(at)||!(got.document().tag().children().get("structures") instanceof CompoundTag)||
                    got.generated()&&!got.document().status().filter("minecraft:structure_starts"::equals).isPresent())
                throw new IOException("invalid detached starts body");
            if(recordedManagedTurn&&stockReadyTape.mode()==ReplayInputTape.Mode.REPLAY)
                stockReadyTape.requireManagedLocateEnd();
            if(!got.acceptance().accept()){current.declined=true;return false;}
            current.accepted=got;startsChanged.accept(at);return true;
        }catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new IOException("starts worker interrupted",interrupted);}
        catch(ExecutionException failed){throw failed.getCause() instanceof IOException io?io:new IOException("starts worker failed",failed.getCause());}
    }
    /** This bounded source pump does not yet record native managed-pass steps. */
    boolean supportsManagedStarts()throws IOException{
        check();return stockReadyTape==null&&supportsStartsStage();
    }
    boolean hasBorderWork(ChunkPos at){
        check();var border=borders.get(at);
        return border!=null&&tickets.borderDemand(at.pack()).filter(border.demand::equals).isPresent();
    }
    private boolean startsDone(StartsWork current){
        // Close aborts uninstalled work without consuming another observation.
        return current.audited&&!closingStockReplay?observedDone(current.job):current.job.isDone();
    }
    boolean supportsRecordedManagedStarts()throws IOException{
        check();return stockReadyTape!=null&&stockReadyTape.stockLocateAudit()&&completionAudit!=null&&supportsStartsStage();
    }
    boolean useRecordedMapManaged()throws IOException{
        return supportsRecordedManagedStarts()&&(stockReadyTape.mode()==ReplayInputTape.Mode.RECORD||stockReadyTape.recordedManagedMapPasses());
    }
    boolean freshRecordedMapRead(ChunkPos at){check();return !startsWork.containsKey(at);}
    void beginRecordedManagedTurn()throws IOException{
        if(!supportsRecordedManagedStarts()||locateReadTurn)throw new IOException("unavailable private recorded managed owner");
        locateReadTurn=true;recordedManagedTurn=true;
    }
    void recordManagedPass(boolean reached)throws IOException{
        check();if(!recordedManagedTurn)throw new IllegalStateException("no recorded managed pass");
        stockReadyTape.managedLocatePass(reached);
    }
    void endRecordedManagedTurn(){
        check();recordedManagedTurn=false;locateReadTurn=false;
    }
    boolean permitsStartsAdmission(){check();return stockReadyTape==null||locateReadTurn;}
    /** Explicit synchronous private locate read cut. No ordinary queue turn
     * may observe a pending unaudited starts Future. */
    void beginLocateReadTurn(){
        check();if(stockReadyTape==null||!stockReadyTape.stockLocateAudit()||locateReadTurn)
            throw new IllegalStateException("invalid private locate read turn");
        locateReadTurn=true;
    }
    void endLocateReadTurn(){check();locateReadTurn=false;}
    void awaitLocateStage(ChunkPos at)throws IOException{
        check();var current=startsWork.get(at);
        if(!locateReadTurn||current==null||!current.permitted.get()||
                tickets.startsDemand(at.pack()).filter(current.demand::equals).isEmpty())
            throw new IOException("no admitted private locate starts job at "+at+" level "+tickets.loadingLevel(at.pack()));
        try{current.job.get(10,java.util.concurrent.TimeUnit.SECONDS);}
        catch(java.util.concurrent.TimeoutException timeout){throw new IOException("actual locate stage not ready",timeout);}
        catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new IOException("locate stage interrupted",interrupted);}
        catch(ExecutionException failed){throw failed.getCause() instanceof IOException io?io:new IOException("locate stage failed",failed.getCause());}
    }
    Optional<ChunkNbtDocument> startsStage(ChunkPos at){
        check();var current=startsWork.get(at);
        return current==null||current.accepted==null||tickets.startsDemand(at.pack()).filter(current.demand::equals).isEmpty()
                ||tickets.loadingLevel(at.pack())<=ChunkDistanceManager.LIGHT_BORDER?Optional.empty():Optional.of(current.accepted.document());
    }
    private void retireStarts(ChunkPos at,StartsWork current){
        // Only an accepted freshly generated proto is parked. Never overwrite newer
        // disk terrain or turn a read-only saved proto into a generated body.
        try{
            if(current.accepted!=null&&current.accepted.generated())
                storage.parkStartsStage(at,current.accepted.document(),current.permitted);
        }catch(IOException failure){throw new UncheckedIOException(failure);}
        finally{
            current.permitted.set(false);
            if(startsWork.remove(at,current)&&!startsDone(current))withdrawing.put(at,current.job);
            if(current.accepted!=null)startsChanged.accept(at);
        }
    }
    // Track writes while detached halo reads are outstanding. Old entries are bounded;
    // eviction forces a conservative reread for older snapshots.
    private final java.util.LinkedHashMap<ChunkPos,Long> writeRevisions=new java.util.LinkedHashMap<>();
    private long revision,discardedRevision;
    private boolean stopping,closed;
    private long lastReadyOrder;
    private ReplayInputTape stockReadyTape;
    private boolean workAudit;
    private StockCompletionAudit completionAudit;
    void bindStockCompletionAudit(){
        check();if(stockReadyTape==null||completionAudit!=null||!work.isEmpty()||!borders.isEmpty()||!withdrawing.isEmpty())
            throw new IllegalStateException("invalid stock Future audit binding");
        completionAudit=new StockCompletionAudit(stockReadyTape,stockReadyDimension);
    }
    private boolean observedDone(Future<?> future){
        return completionAudit==null?future.isDone():completionAudit.done(future);
    }
    private StockCompletionReceipt issueJob(StockWorkReceipt.JobKind kind,ChunkPos at,ChunkDistanceManager.Demand demand){
        auditJob(kind,at,demand);
        return completionAudit==null?null:completionAudit.issue(kind,at,demand);
    }
    private boolean stagedGeneratedPublication(){
        return completionAudit!=null&&(stockReadyTape.mode()==ReplayInputTape.Mode.RECORD||stockReadyTape.recordedStagedFull());
    }
    private boolean stagedSavedPublication(){
        return stagedGeneratedPublication()&&(stockReadyTape.mode()==ReplayInputTape.Mode.RECORD||stockReadyTape.recordedPreparedFull());
    }
    private <T extends Future<?>> T ownJob(StockCompletionReceipt receipt,T future){
        return completionAudit==null?future:completionAudit.own(receipt,future);
    }
    boolean beginWorkAudit(){
        check();if(stockReadyTape==null)return false;
        if(workAudit)throw new IllegalStateException("nested stock chunk work audit");
        workAudit=true;return true;
    }
    void endWorkAudit(){check();if(!workAudit)throw new IllegalStateException("no stock work audit");workAudit=false;}
    void workReceipt(StockWorkReceipt.Cut cut){
        check();if(!workAudit)throw new IllegalStateException("outside work audit");
        stockReadyTape.stockWork(new StockWorkReceipt(stockReadyDimension,cut));
    }
    private void auditJob(StockWorkReceipt.JobKind kind,ChunkPos at,ChunkDistanceManager.Demand demand){
        if(workAudit)workReceipt(new StockWorkReceipt.Job(kind,at,demand.holderSerial(),demand.epoch()));
    }
    private void awaitAuditReady(ChunkPos at,Work current){
        if(completionAudit!=null||!workAudit||stockReadyTape.mode()!=ReplayInputTape.Mode.REPLAY||current.job.isDone())return;
        try{
            var next=stockReadyTape.peekStockReady(stockReadyDimension);
            if(next.isEmpty()||!next.get().position().equals(at))return;
            var receipt=next.orElseThrow();var demand=current.demand;
            if(demand==null||!current.permitted.get()||receipt.holder()!=demand.holderSerial()||receipt.epoch()!=demand.epoch())
                throw new calcite.wire.ProtocolException("cannot wait for withdrawn stock work");
            // Only offline, only an already accepted real job. Waiting cannot launch work
            // or bypass ordinary result/lighting validation.
            try{current.job.get(10,java.util.concurrent.TimeUnit.SECONDS);}
            catch(java.util.concurrent.TimeoutException timeout){throw new IOException("recorded stock work not ready",timeout);}
            catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new IOException("stock work wait interrupted",interrupted);}
            catch(ExecutionException failed){throw new IOException("recorded stock work failed",failed.getCause());}
        }catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
    }
    private boolean closingStockReplay;
    private String stockReadyDimension;
    void bindStockReadyAudit(ReplayInputTape tape,String dimension){
        check();
        if(stockReadyTape!=null||startsStageUsed||!work.isEmpty()||lastReadyOrder!=0||!tape.stockViewAudit())
            throw new IllegalStateException("invalid stock FULL audit binding");
        stockReadyTape=tape;stockReadyDimension=Objects.requireNonNull(dimension);
    }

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
        borderProbe=storage.borderProbe();
        decorations=new LiveDecorationJobs(workers);
        this.generate=Objects.requireNonNull(generate);this.workers=Objects.requireNonNull(workers);this.sky=sky;
        this.tickCodec=Objects.requireNonNull(tickCodec);this.gameTime=Objects.requireNonNull(gameTime);
        this.dimension=Objects.requireNonNull(dimension);
        this.becameFull=Objects.requireNonNull(becameFull);
        this.lightPublished=Objects.requireNonNull(lightPublished);
        lighting=new LiveChunkLighting(dimension);
        if(generate instanceof StockWorldGeneration stock&&stock.ownsUniformFlatLight()&&dimension.hasSky()
                &&dimension.minY()==stock.level().minY()&&dimension.sections()*16==stock.level().height())
            lighting.bindUniformFlatRows(stock::uniformFlatLightRows);
    }

    calcite.world.FreshStockBiomeDependencies.Stats sharedStockBiomeStats(){return decorations.sharedBiomeStats();}
    calcite.world.FreshStockRingDependencies.Stats sharedStockRingStats(){return decorations.sharedRingStats();}
    void bindGenerationCpuRoom(GenerationCpuRoom room){
        check();
        if(stopping||!work.isEmpty()||!startsWork.isEmpty()||!borders.isEmpty())
            throw new IllegalStateException("generation CPU room after work");
        decorations.bindCpuRoom(room);
    }

    /** Call after the ticket graph has published its current FULL demand. */
    public void advance(ChunkPos position)throws IOException { advance(position,true); }

    /** Advance completions even when the caller's new-work budget is exhausted. */
    boolean advance(ChunkPos position,boolean canStart)throws IOException {
        check();refreshPregenLight();
        flushLighting();
        if(stopping)return false;
        if(!retainedRuns.isEmpty()){
            boolean retainedCenter=false;
            for(var run:retainedRuns.values())if(!run.terminal&&run.stream.center().equals(position)){retainedCenter=true;break;}
            pollRetainedSectionJobs();
            if(retainedCenter)return false;
        }
        var demand=tickets.fullDemand(position.pack()).orElse(null);
        if(!retainedRuns.isEmpty()&&retainedReserved(position,demand!=null))return false;
        var current=work.get(position);
        boolean startedHalo=false;
        if(current!=null&&current.demand==null) {
            if(demand==null)return false;
            if(lighting.isAwaitingLight(position)&&current.halo.isEmpty()&&!current.haloPreparing) {
                if(!canStart||inFlight()>=flightLimit())return false;
                beginHaloRead(position,current,demand);
                startedHalo=true;
            }
            current.demand=demand;current.haloBackoff=1;current.haloRetryWait=0;
        }
        if(current!=null&&!Objects.equals(current.demand,demand)){
            if(current.pinned)return false;
            if(current.full!=null&&haloNeeded(position)) {
                cancelHaloRead(current);
                current.demand=demand;
                current.readyOrder=0;
                if(demand==null)return false;
            } else {
                retire(position,current);current=null;
            }
        }
        if(demand==null)return advanceBorder(position,canStart);
        if(current!=null&&current.failure!=null)throw current.failure;
        if(current!=null)awaitAuditReady(position,current);
        if(current!=null&&current.haloPreparing) {
            if(!observedDone(current.job))return startedHalo;
            if(!Objects.equals(current.haloJobDemand,current.demand)){
                // An auxiliary FULL can remain installed for its neighbor while
                // its own demand is withdrawn and reacquired. Its old worker
                // is no longer a receipt for the successor's lighting turn.
                current.halo=Map.of();current.missingHalo=Set.of();
                current.haloPreparing=false;current.haloJobDemand=null;current.haloPermit=null;current.haloNeedsRead=true;
                current.haloBackoff=1;current.haloRetryWait=0;
                if(lighting.isAwaitingLight(position)&&canStart&&inFlight()<flightLimit()){
                    beginHaloRead(position,current,demand);return true;
                }
                return startedHalo;
            }
            try {
                var read=current.job.get().orElseThrow(()->new IOException("lighting halo load was withdrawn"));
                if(!read.demand().equals(current.demand))throw new IOException("lighting halo receipt belongs to another FULL demand");
                if(lighting.isAwaitingLight(position))acceptHalo(current,read);
                current.haloPreparing=false;current.haloJobDemand=null;current.haloPermit=null;
            } catch(InterruptedException interrupted) {
                Thread.currentThread().interrupt();throw new IOException("lighting halo load interrupted",interrupted);
            } catch(ExecutionException failed) {
                current.failure=failed.getCause() instanceof IOException io?io:new IOException("lighting halo load failed",failed.getCause());
                throw current.failure;
            }
        }
        if(current==null){
            if(!canStart)return false;
            var previous=withdrawing.get(position);
            if(previous!=null){
                if(!observedDone(previous))return false;
                withdrawing.remove(position);
            }
            var border=borders.get(position);
            BorderBody cached=null;
            if(border!=null){
                if(!border.demand.equals(tickets.borderDemand(position.pack()).orElse(null))){
                    retireBorder(position,border);return false;
                }
                if(!observedDone(border.job))return false;
                try { cached=borderResult(border); }
                catch(ExecutionException ignored){ /* Check the live FULL path again. */ }
                // Keep the decorated body until its replacement arrives, including across a withdrawn finish.
                if(cached==null)borders.remove(position);
            }
            var prior=cached;
            var created=new Work(demand);
            boolean mayAwaitHalo=localPregen(position);
            long time=gameTime.getAsLong();
            // New audit recordings make the fresh generation result an
            // immutable stage; an early worker cannot write the world before its
            // actual completion is observed. Older tapes retain their original job.
            boolean stagedPublication=stagedGeneratedPublication();
            boolean stagedSaved=stagedSavedPublication();
            var receipt=issueJob(stagedSaved?StockWorkReceipt.JobKind.FULL_PREPARED:
                    stagedPublication?StockWorkReceipt.JobKind.FULL_STAGED:StockWorkReceipt.JobKind.FULL,position,demand);
            boolean farm=stockReadyTape==null&&generationFarmOwner!=null&&generationFarmOwner.generationFarmEnabled();
            boolean strictFarm=storage.requiresGeneratedFarmProof();
            boolean tryRetained=stockReadyTape==null&&!tickets.hasActivePregen()&&!farm&&!strictFarm&&prior==null&&
                    generate instanceof StockWorldGeneration&&dimension.minY()==-64&&dimension.sections()==24&&dimension.hasSky()&&
                    !demand.equals(retainedDeclined.get(position));
            created.job=ownJob(receipt,decorations.submit(()->{
                if(!created.permitted.get())return CompletableFuture.completedFuture(Optional.empty());
                var read=storage.readForTicket(position,created.permitted,generate,prior instanceof SavedBorder saved?saved:null);
                if(!created.permitted.get())return CompletableFuture.completedFuture(Optional.empty());
                if(read instanceof SavedRead.Promote promoted){
                    created.generated=true;
                    if(stagedSaved)return CompletableFuture.completedFuture(Optional.of(new HaloRead(demand,null,0,Map.of(),Set.of(),
                            new SavedPending(promoted.finish(),promoted.held().columns(),StockWorkReceipt.JobKind.PUBLISH_PROMOTE))));
                    return CompletableFuture.completedFuture(prepareHalo(position,
                            promoted.finish().save(promoted.held().columns()),demand,created.permitted,created.permitted,mayAwaitHalo));
                }
                if(read instanceof SavedRead.Resume resume){
                    created.generated=true; // Calx generated() owns a generator-finished proto, not a loaded FULL.
                    var staged=decorations.advance(resume.cohort(),created.permitted);
                    return LiveDecorationJobs.then(staged,columns->{
                        if(columns==null||!created.permitted.get())return Optional.empty();
                        if(stagedSaved)return Optional.of(new HaloRead(demand,null,0,Map.of(),Set.of(),
                                new SavedPending(resume.finish(),columns,StockWorkReceipt.JobKind.PUBLISH_RESUME)));
                        return prepareHalo(position,resume.finish().save(columns),demand,created.permitted,created.permitted,mayAwaitHalo);
                    });
                }
                var existing=((SavedRead.Loaded)read).body();
                if(existing.isPresent())return CompletableFuture.completedFuture(prepareHalo(position,existing,demand,created.permitted,created.permitted,mayAwaitHalo));
                var neighbors=storage.neighbors(position);
                if(!created.permitted.get())return CompletableFuture.completedFuture(Optional.empty());
                if(tryRetained&&!neighbors.isEmpty()&&neighbors.size()<=StockWorldGeneration.retainedSourceBound(position)){
                    var retained=storage.prepareRetainedForTicket(position,(StockWorldGeneration)generate,neighbors,created.permitted);
                    if(retained.isPresent()&&created.permitted.get())
                        return CompletableFuture.completedFuture(Optional.of(new HaloRead(demand,null,0,Map.of(),Set.of(),
                                new RetainedPrepared(retained.orElseThrow(),time))));
                }
                var reused=prior instanceof Decorated fresh && sameInputs(fresh.inputs,neighbors)?fresh:null;
                var cohort=reused==null?beginFreshCohort(position,neighbors):null;
                var room=reused!=null?reused.freshFinishRoom:
                        neighbors.isEmpty()&&generate instanceof StockWorldGeneration
                                ?decorations.roomForFreshFinish(cohort):null;
                var staged=reused!=null?CompletableFuture.completedFuture(reused.columns):decorations.advance(cohort,created.permitted,room);
                return LiveDecorationJobs.then(staged,columns->{
                    if(!created.permitted.get()||columns==null)return Optional.empty();
                    FreshStockLighting.LitGeneration lit;
                    FreshStockLighting.Generated full;
                    if(room!=null){
                        room.waitBeforeStage(created.permitted);
                        if(!created.permitted.get())return Optional.empty();
                    }
                    long start=room!=null?room.stageStarted():0;
                    try{
                        lit=farm?FreshStockLighting.finishWithCenterLight(position,columns,sky,tickCodec,time):null;
                        full=lit!=null?lit.generated():FreshStockLighting.finish(position,columns,sky,tickCodec,time);
                    }finally{if(room!=null)room.stageFinished(start);}
                    // The native worker times Finish, not publication, saves or halo reads.
                    if(!created.permitted.get())return Optional.empty();
                    var late=reused!=null?reused.late:cohort.lateDecorations();
                    var blending=reused!=null?reused.blending:cohort.blended();
                    if(strictFarm&&(!farm||!full.entities().isEmpty()||!full.pois().isEmpty()||!late.isEmpty()||!blending.isEmpty()))
                        throw new IOException("private initial farm source or detached sidecar unsupported");
                    if(farm&&full.entities().isEmpty()){
                        var planned=StockGenerationFarm.plan(((StockWorldGeneration)generate).seed(),generationFarmSettings,
                                position,columns,lit.centerLight());
                        if(strictFarm&&planned.isEmpty())throw new IOException("private initial farm source geometry unproved");
                        if(planned.isPresent()&&(strictFarm||!planned.orElseThrow().isEmpty()))
                            return Optional.of(new HaloRead(demand,full.full(),0,Map.of(),Set.of(),
                                    new GeneratedPending(full,planned.orElseThrow(),late,blending,strictFarm)));
                    }
                    if(stagedPublication)
                        return Optional.of(new HaloRead(demand,full.full(),0,Map.of(),Set.of(),new GeneratedPending(full,List.of(),late,blending,false)));
                    created.generated=null;
                    var published=prepareHalo(position,storage.publishForTicket(position,full,created.permitted,
                            won -> created.generated=won,late),demand,created.permitted,created.permitted,mayAwaitHalo);
                    return afterBlending(published,Boolean.TRUE.equals(created.generated),blending);
                });
            }));
            work.put(position,created);
            return true;
        }else if(current.full==null&&observedDone(current.job)){
            try{
                var read=current.job.get().orElse(null);
                var full=read==null?null:read.body();
                if(read!=null&&read.publication() instanceof RetainedPrepared prepared){
                    if(!read.demand().equals(current.demand)||!position.equals(prepared.worker().stream().center())||
                            !current.permitted.get()){
                        current.failure=new IOException("retained READ belongs to another FULL demand");
                        current.permitted.set(false);throw current.failure;
                    }
                    var started=startRetainedRun(prepared.worker(),demand,current.permitted,current);
                    if(started.isEmpty()){
                        // No intermediate effect was accepted. The original
                        // full path may re-read a changed source once, without
                        // retrying admission for this same holder generation.
                        retainedDeclined.put(position,demand);retire(position,current);return startedHalo;
                    }
                    var running=started.orElseThrow();current.retainedJob=running;
                    var permit=current.permitted;
                    current.job=running.finished().thenCompose(result->{
                        if(result==null||!permit.get())return CompletableFuture.completedFuture(Optional.empty());
                        return decorations.submit(()->{
                            if(!permit.get())return CompletableFuture.completedFuture(Optional.empty());
                            var room=decorations.cpuRoom();if(room!=null)room.waitBeforeStage(permit);
                            if(!permit.get())return CompletableFuture.completedFuture(Optional.empty());
                            long began=room==null?0:room.stageStarted();
                            FreshStockLighting.Generated generated;
                            try{generated=FreshStockLighting.finishRetainedTicket(result,sky,tickCodec,prepared.time());}
                            finally{if(room!=null)room.stageFinished(began);}
                            if(!permit.get())return CompletableFuture.completedFuture(Optional.empty());
                            return CompletableFuture.completedFuture(Optional.of(new HaloRead(demand,generated.full(),0,Map.of(),Set.of(),
                                    new RetainedGeneratedPending(result,generated))));
                        });
                    });
                }else if(read!=null&&read.publication() instanceof SavedPending pending){
                    if(!read.demand().equals(current.demand)||!pending.columns().containsKey(position)){
                        current.failure=new IOException("saved promotion result differs from its ticket");
                        current.permitted.set(false);throw current.failure;
                    }
                    if(!current.permitted.get()){retire(position,current);return startedHalo;}
                    // Existing detached Finish retains its exact before-image,
                    // permit, and neighborhood check. It is invoked only after
                    // the actual preparation receipt, on a distinct real Future.
                    boolean mayAwaitHalo=localPregen(position);
                    var publishing=current;
                    var receipt=issueJob(pending.kind(),position,demand);
                    current.job=ownJob(receipt,decorations.submit(()->CompletableFuture.completedFuture(
                            prepareHalo(position,pending.finish().save(pending.columns()),demand,
                                    publishing.permitted,publishing.permitted,mayAwaitHalo))));
                }else if(full==null){
                    if(current.retainedJob!=null)retainedDeclined.put(position,demand);
                    retire(position,current);
                }
                else if(!read.demand().equals(current.demand)||!full.packet().position().equals(position)
                        ||full.document()!=null&&!full.document().position().equals(position)){
                    current.failure=new IOException("loaded chunk position differs from its ticket");
                    current.permitted.set(false);throw current.failure;
                }else if(read.publication() instanceof RetainedGeneratedPending pending){
                    var stock=(StockWorldGeneration)generate;var finish=pending.finish();
                    if(!current.permitted.get()||current.retainedJob==null||current.retainedJob.finished().getNow(null)!=finish||
                            !finish.stream().center().equals(position)||!retainedColdAreaClear(finish.stream(),current)){
                        current.failure=new IOException("retained FINISH lost its actual center owner");
                        current.permitted.set(false);cancelRetainedCenter(current);throw current.failure;
                    }
                    var proof=new RetainedPublication(stock,finish,pending.generated(),current.permitted);
                    current.generated=null;var publishing=current;
                    current.job=decorations.submit(()->CompletableFuture.completedFuture(prepareHalo(position,
                            storage.publishRetainedForTicket(position,stock,pending.generated(),publishing.permitted,
                                    won->publishing.generated=won,proof),demand,publishing.permitted,publishing.permitted,false)));
                }else if(read.publication() instanceof GeneratedPending pending){
                    if(!current.permitted.get()){retire(position,current);return startedHalo;}
                    var generated=pending.full();
                    if(!pending.animals().isEmpty()){
                        var rows=generationFarmOwner.generateFarmRows(pending.animals());
                        if(pending.strictFarm()&&rows.size()!=pending.animals().size())throw new IOException("private farm lost native constructor receipt");
                        generated=new FreshStockLighting.Generated(pending.full().full(),pending.full().document(),rows,pending.full().pois());
                    }
                    final var publishBody=generated;
                    final var farmProof=pending.strictFarm()?new FarmPublication(generate,position,publishBody):null;
                    current.generated=null;
                    boolean mayAwaitHalo=localPregen(position);
                    var publishing=current;
                    var publishingReceipt=issueJob(StockWorkReceipt.JobKind.PUBLISH_FULL,position,demand);
                    current.job=ownJob(publishingReceipt,decorations.submit(()->{
                        var published=prepareHalo(position,farmProof==null?storage.publishForTicket(position,publishBody,publishing.permitted,
                                won->publishing.generated=won,pending.late()):storage.publishGeneratedFarm(position,publishBody,farmProof,publishing.permitted,
                                won->publishing.generated=won,pending.late()),demand,publishing.permitted,publishing.permitted,mayAwaitHalo);
                        return CompletableFuture.completedFuture(afterBlending(published,Boolean.TRUE.equals(publishing.generated),pending.blending()));
                    }));
                }else {
                    current.full=full;acceptHalo(current,read);
                    releaseRetainedCenter(current);
                    retainBlending(read.blending());
                    borders.remove(position);
                    if(full.document()!=null)installHalo(position,current);
                    flushLighting();
                }
            }catch(InterruptedException interrupted){
                Thread.currentThread().interrupt();throw new IOException("chunk completion interrupted",interrupted);
            }catch(ExecutionException failed){
                current.permitted.set(false);cancelRetainedCenter(current);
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
            if(current.readyOrder==0&&!current.haloPreparing&&(current.haloNeedsRead||!current.missingHalo.isEmpty())){
                // A bounded owner-poll backoff, not a fabricated ready event or
                // an unbounded launch loop. A different holder resets this state.
                if(current.haloRetryWait>0)current.haloRetryWait--;
                else if(canStart&&inFlight()<flightLimit()){
                    current.haloRetryWait=current.haloBackoff;
                    current.haloBackoff=Math.min(64,current.haloBackoff*2);
                    beginHaloRead(position,current,demand);return true;
                }
            }
        } else if(current.full!=null&&current.readyOrder==0)flushLighting();
        return startedHalo;
    }

    boolean readsBorder(){return borderProbe.isPresent();}

    private static boolean sameInputs(List<ChunkNbtDocument> before,List<ChunkNbtDocument> after)throws IOException {
        if(before.size()!=after.size())return false;
        for(int i=0;i<before.size();i++)
            if(!java.util.Arrays.equals(before.get(i).bytes(),after.get(i).bytes()))return false;
        return true;
    }

    // A completed read of a saved stage is just a hint for the next FULL read,
    // which must validate the on-disk bytes anyway. Under pressure discard such
    // a hint before refusing new land. Never discard an in-flight job, unsaved
    // decoration or a resumed terrain cohort: those would have to be made again.
    private boolean borderSlotAvailable() {
        if(borders.size()<flightLimit())return true;
        for(var it=borders.entrySet().iterator();it.hasNext();){
            var entry=it.next();
            var border=entry.getValue();
            if(!observedDone(border.job)||border.job.isCompletedExceptionally())continue;
            var body=border.job.getNow(null);
            if(body instanceof Decorated||body instanceof ResumedTerrain)continue;
            deferredBorders.put(entry.getKey(),border.demand);
            it.remove();
            return true;
        }
        return false;
    }

    private boolean advanceBorder(ChunkPos at,boolean canStart)throws IOException{
        if(borderProbe.isEmpty())return false;
        var demand=tickets.borderDemand(at.pack()).orElse(null);
        if(demand==null||demand.equals(deferredBorders.get(at)))return false;
        var current=borders.get(at);
        if(current!=null){
            if(!demand.equals(current.demand))retireBorder(at,current);
            else {
                if(observedDone(current.job)){
                    try { if(borderResult(current)!=null)return false; }
                    catch(ExecutionException failed){
                        deferredBorders.put(at,demand);
                        borders.remove(at);
                        throw failed.getCause() instanceof IOException io?io:new IOException("decoration failed",failed.getCause());
                    }
                    deferredBorders.put(at,demand);
                    borders.remove(at);
                }
                return false;
            }
        }
        var withdrawn=withdrawing.get(at);
        if(!canStart||withdrawn!=null&&!observedDone(withdrawn)||!borderSlotAvailable())return false;
        withdrawing.remove(at);
        var permit=new AtomicBoolean(true);
        var receipt=issueJob(StockWorkReceipt.JobKind.BORDER,at,demand);
        var job=ownJob(receipt,decorations.<BorderBody>submit(()->{
            if(!permit.get())return CompletableFuture.completedFuture(null);
            var input=Objects.requireNonNull(borderProbe.orElseThrow().inspect(at), "missing border probe result");
            if(!permit.get()||input==BorderSlot.OCCUPIED)return CompletableFuture.completedFuture(null);
            if(input instanceof SavedBorder saved){
                if(!at.equals(saved.document().position()))throw new IOException("saved border chunk position differs from its slot");
                return CompletableFuture.completedFuture(saved);
            }
            var fresh=input instanceof TerrainInput?null:stockReadyTape==null&&generate instanceof StockWorldGeneration
                    ?storage.freshBorderInputs(at,generate,permit):new Storage.FreshBorderInputs(storage.neighbors(at),false);
            var neighbors=input instanceof TerrainInput t&&t.positiveStructureBorder()
                    ?storage.neighborsForPositiveStructureBorder(at)
                    :input instanceof TerrainInput t&&t.zeroStructureBorder()?storage.neighborsForZeroStructureBorder(at)
                    :input instanceof TerrainInput?storage.neighborsForPlainRetrogenBorder(at):fresh.documents();
            if(!permit.get())return CompletableFuture.completedFuture(null);
            if(input instanceof TerrainInput terrain){
                var center=neighbors.stream().filter(doc->at.equals(doc.position())).findFirst();
                if(center.isEmpty()||!java.util.Arrays.equals(center.get().bytes(),terrain.document().bytes()))
                    return CompletableFuture.completedFuture(null);
                StockWorldGeneration.Cohort cohort;
                StockWorldGeneration.PositiveBorderReceipt positiveReceipt;
                try {
                    if(terrain.positiveStructureBorder()){
                        var positive=storage.resumePositiveStructureBorder(center.get(),neighbors,generate,permit);
                        if(positive.isEmpty())return CompletableFuture.completedFuture(null);
                        if(positive.orElseThrow() instanceof StockWorldGeneration.PositiveBorderLit lit)
                            return CompletableFuture.completedFuture(new SavedPositiveLit(center.get(),neighbors,lit.receipt()));
                        var decoration=(StockWorldGeneration.PositiveBorderDecoration)positive.orElseThrow();
                        cohort=decoration.cohort();positiveReceipt=decoration.receipt();
                    }else{
                        if(terrain.zeroStructureBorder())cohort=generate.resumeZeroStructureRetrogen(at,neighbors);
                        else{
                            var finalized=storage.resumeFinalizedPlainRetrogenBorder(center.get(),neighbors,generate,permit);
                            cohort=finalized.isPresent()?finalized.orElseThrow()
                                    :terrain.strictLegacyBorder()?generate.resumeStrictLegacyBorder(at,neighbors):generate.resume(at,neighbors);
                        }
                        positiveReceipt=null;
                    }
                }catch(UnsupportedOperationException unsupported){return CompletableFuture.completedFuture(null);}
                return decorations.advance(cohort,permit).thenApply(columns->columns==null?null:
                        new ResumedTerrain(center.get(),neighbors,columns,terrain.strictLegacyBorder(),terrain.zeroStructureBorder(),positiveReceipt));
            }
            var cohort=beginFreshCohort(at,neighbors);
            var room=stockReadyTape==null&&neighbors.isEmpty()&&generate instanceof StockWorldGeneration
                    ?decorations.roomForFreshFinish(cohort):null;
            return decorations.advance(cohort,permit,room)
                    .thenApply(columns->columns==null?null:new Decorated(columns,List.copyOf(neighbors),cohort.lateDecorations(),cohort.blended(),fresh.parkable(),room));
        }));
        borders.put(at,new Border(demand,permit,job));
        return true;
    }

    private StockWorldGeneration.Cohort beginFreshCohort(ChunkPos at,List<ChunkNbtDocument> neighbors)throws IOException{
        if(stockReadyTape==null&&neighbors.isEmpty()&&generate instanceof StockWorldGeneration stock)
            return stock.beginOrdinaryFresh(at);
        return generate.begin(at,neighbors);
    }

    private static BorderBody borderResult(Border border)throws IOException,ExecutionException {
        try {return border.job.get();}
        catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException("decoration interrupted",e);}
    }
    private void retireBorder(ChunkPos at,Border border){
        try {
            // Never park an unaudited completion or race a FULL publication of the same body.
            if(border.permit.get()&&borders.get(at)==border&&!work.containsKey(at)
                    &&observedDone(border.job)&&!border.job.isCompletedExceptionally()){
                var ready=border.job.getNow(null);
                if(ready instanceof ResumedTerrain held&&storage.parkResumedBorder(at,held,generate,border.permit))recordWrite(at);
                else if(stockReadyTape==null&&ready instanceof Decorated fresh&&fresh.parkable()&&fresh.late().isEmpty()
                        &&fresh.blending().isEmpty()&&fresh.columns().get(at)!=null
                        &&storage.parkFreshBorder(at,fresh.columns().get(at),fresh.inputs(),generate,border.permit,gameTime.getAsLong(),
                                new FreshBorderPark(generate,at,fresh.columns().get(at),fresh.inputs(),border.permit)))
                    recordWrite(at);
            }
        }catch(IOException failure){throw new UncheckedIOException(failure);}
        finally {
            decorations.withdrawUnstarted(border.permit);
            if(borders.remove(at,border)&&!observedDone(border.job))withdrawing.put(at,border.job);
        }
    }

    private static boolean lit(ChunkNbtDocument document) {
        return document!=null&&document.tag().children().get("isLightOn") instanceof calcite.wire.NbtCodec.ByteTag b
                &&b.value()!=0;
    }

    /** A direct local PREGEN ticket, not a propagated player or plugin hold.
     * Recording/replay keep their existing exact completion protocol. */
    private boolean localPregen(ChunkPos at){
        return stockReadyTape==null&&tickets.ticketsAt(at.pack()).stream().anyMatch(t->
                t.type()==calcite.game.ChunkTickets.Type.PREGEN&&t.level()<=ChunkDistanceManager.FULL_LEVEL);
    }

    private void cancelHaloRead(Work current){
        if(current.haloPermit!=null)current.haloPermit.set(false);
    }
    private void beginHaloRead(ChunkPos at,Work current,ChunkDistanceManager.Demand demand){
        var body=current.full;boolean mayAwait=localPregen(at);
        var receipt=issueJob(StockWorkReceipt.JobKind.READ_HALO,at,demand);
        var permit=new AtomicBoolean(true);var bodyPermit=current.permitted;
        current.haloPreparing=true;current.haloJobDemand=demand;current.haloNeedsRead=false;current.haloPermit=permit;
        current.job=ownJob(receipt,workers.submit(()->prepareHalo(at,Optional.of(body),demand,bodyPermit,permit,mayAwait)));
    }

    /** No worker holds a live Work reference; withdrawal invalidates the independent generation receipt. */
    private Optional<HaloRead> prepareHalo(ChunkPos at,Optional<FreshStockLighting.Full> result,
            ChunkDistanceManager.Demand demand,AtomicBoolean bodyPermit,AtomicBoolean readPermit,boolean mayAwait)
            throws IOException {
        if(result.isEmpty()||!bodyPermit.get()||!readPermit.get())return Optional.empty();
        var full=result.orElseThrow();long revision=readRevision();
        if(full.document()==null||lit(full.document()))
            return Optional.of(new HaloRead(demand,full,revision,Map.of(),Set.of()));
        var halo=new java.util.LinkedHashMap<ChunkPos,FreshStockLighting.Full>();
        var missing=new LinkedHashSet<ChunkPos>();
        for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++) {
            if(dx==0&&dz==0)continue;
            if(!bodyPermit.get()||!readPermit.get())return Optional.empty();
            var next=new ChunkPos(Math.addExact(at.x(),dx),Math.addExact(at.z(),dz));
            var loaded=storage.load(next);
            if(loaded.isEmpty()&&mayAwait){missing.add(next);continue;}
            var body=loaded.orElseThrow(()->new IOException("unlit chunk requires an existing full neighbor at "+next));
            if(body.document()==null||!next.equals(body.document().position())||!next.equals(body.packet().position()))
                throw new IOException("invalid lighting halo at "+next);
            halo.put(next,body);
        }
        if(!bodyPermit.get()||!readPermit.get())return Optional.empty();
        return Optional.of(new HaloRead(demand,full,revision,halo,missing));
    }
    private void acceptHalo(Work current,HaloRead read){
        if(!read.demand.equals(current.demand)||!current.permitted.get())
            throw new IllegalStateException("stale detached lighting receipt");
        current.haloRevision=read.revision;current.halo=read.halo;current.missingHalo=read.missing;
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
        drainPeriodicTerrain();finishInhabited();
        if(staleHalo(current)) {
            current.halo=Map.of();
            beginHaloRead(at,current,current.demand);
            return;
        }
        var arrivals=new java.util.ArrayList<LiveChunkLighting.Admission>();
        var additions=new java.util.LinkedHashMap<ChunkPos,Work>();
        var generatedPending=new LinkedHashMap<ChunkPos,LiveChunkLighting.GeneratedSectionPlan>();
        var streamPending=new LinkedHashMap<ChunkPos,StreamArrival>();
        SavedChunkFeed.LoadedChunk center=null;
        if(current.editable==null) {
            var doc=current.full.document();
            var decoded=current.full.lightingBody(dimension);
            center=decoded;
            var planned=prepareWaitingSectionSets(at,current,decoded);if(planned!=null)generatedPending.put(at,planned);
            var streamed=prepareStreamArrival(at,current,decoded);if(streamed!=null)streamPending.put(at,streamed);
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
            var decoded=body.lightingBody(dimension);
            var auxiliary=new Work(null);
            auxiliary.full=body;
            auxiliary.job=java.util.concurrent.CompletableFuture.completedFuture(Optional.empty());
            if(completionAudit!=null)completionAudit.intrinsic(auxiliary.job);
            auxiliary.editable=decoded;
            additions.put(pos,auxiliary);
            var planned=prepareWaitingSectionSets(pos,auxiliary,decoded);if(planned!=null)generatedPending.put(pos,planned);
            var streamed=prepareStreamArrival(pos,auxiliary,decoded);if(streamed!=null)streamPending.put(pos,streamed);
            arrivals.add(new LiveChunkLighting.Admission(decoded,lit(doc)));
        }
        if(!arrivals.isEmpty()) {
            if(center!=null)current.editable=center;
            work.putAll(additions);
            lighting.arriveMixed(arrivals);
            // Native set_waiting occurs after body installation and before
            // promotion/packet publication. Arrival captured old light sources.
            for(var entry:generatedPending.entrySet()){
                applyRetainedSectionSets(entry.getKey(),work.get(entry.getKey()),entry.getValue());
                retainedSetsWaiting.remove(entry.getKey());
            }
            for(var entry:streamPending.entrySet())applyStreamArrival(entry.getKey(),work.get(entry.getKey()),entry.getValue());
            collectLighting();
        } else if (lighting.hasReadyLight()) {
            // CAL-3068: the preceding bounded light step may have left initialized
            // columns ready. Poll them on the next owner advance even if no halo
            // body arrived in the meantime. Do not spin on an incomplete halo.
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
        check();refreshPregenLight();
        if(!retainedDeclined.isEmpty())retainedDeclined.entrySet().removeIf(e->!tickets.fullDemand(e.getKey().pack()).filter(e.getValue()::equals).isPresent());
        deferredBorders.entrySet().removeIf(e->!tickets.borderDemand(e.getKey().pack()).filter(e.getValue()::equals).isPresent());
        for(var e:List.copyOf(borders.entrySet()))
            if(tickets.borderDemand(e.getKey().pack()).filter(e.getValue().demand::equals).isEmpty())
                retireBorder(e.getKey(),e.getValue());
        for(var entry:java.util.List.copyOf(work.entrySet())) {
            var at=entry.getKey();var current=entry.getValue();
            if(current.pinned)continue;
            var demand=tickets.fullDemand(at.pack()).orElse(null);
            if(current.demand==null) {
                if(demand==null&&!haloNeeded(at))retire(at,current);
            } else if(!current.demand.equals(demand)) {
                if(pendingCapture(at)!=null)drainInhabitedUnchecked();
                if(current.full!=null&&haloNeeded(at)) {
                    cancelHaloRead(current);
                    current.demand=null;current.readyOrder=0;
                } else retire(at,current);
            }
        }
        for(var entry:List.copyOf(startsWork.entrySet())){
            var at=entry.getKey();var current=entry.getValue();
            if(tickets.loadingLevel(at.pack())<=ChunkDistanceManager.LIGHT_BORDER||
                    tickets.startsDemand(at.pack()).filter(current.demand::equals).isEmpty())retireStarts(at,current);
        }
        reapWithdrawals();
    }

    void reapWithdrawals(){check();withdrawing.values().removeIf(this::observedDone);}

    void stopLaunching() {
        check();
        stopping=true;cancelRetainedJobs();
        for(var entry:List.copyOf(startsWork.entrySet()))if(entry.getValue().accepted==null)retireStarts(entry.getKey(),entry.getValue());
        for(var e:List.copyOf(borders.entrySet()))retireBorder(e.getKey(),e.getValue());
        for(var entry:java.util.List.copyOf(work.entrySet())) {
            var current=entry.getValue();
            if(current.full==null)retire(entry.getKey(),current);
        }
    }

    /** Failure during the stop cut: revoke uninstalled work without observing another
     * Future or publishing a newly ready replay body. Already installed bodies keep
     * the ordinary independent durable-store drain. */
    void abortLaunching(){
        check();stopping=true;closingStockReplay=true;cancelRetainedJobs();
        for(var b:borders.values())b.permit.set(false);
        for(var s:startsWork.values())if(s.accepted==null)s.permitted.set(false);
        for(var w:work.values())if(w.full==null)w.permitted.set(false);
    }

    /** CAL-1044: fence unhanded work but keep the actual accepted immutable
     * region request's permits until its physical worker answers. Nothing
     * captures another live holder, light projection or tick queue here. */
    void freezeHandedFault(){
        check();drainPeriodicUnchecked();stopping=true;closingStockReplay=true;cancelRetainedJobs();
        var kept=new java.util.HashSet<Work>();
        if(pendingInhabited!=null)for(var capture:pendingInhabited.captures)kept.add(capture.current);
        for(var entry:work.entrySet())if(!kept.contains(entry.getValue()))entry.getValue().permitted.set(false);
        for(var border:borders.values())border.permit.set(false);
        for(var stage:startsWork.values())stage.permitted.set(false);
    }
    void drainHandedFault()throws IOException{
        check();var held=pendingInhabited;
        try{
            if(held!=null){
                boolean current=true;
                for(var capture:held.captures)if(work.get(capture.position)!=capture.current
                        ||capture.current.full!=capture.before||!capture.current.permitted.get())current=false;
                // Always wait for the accepted worker, even on a stale owner.
                // Its exact physical source/permit validation remains active.
                if(!held.receipt.await()||!current)throw new IOException("handed region fault receipt did not drain exactly");
            }
        }finally{
            pendingInhabited=null;
            for(var current:work.values())current.permitted.set(false);
        }
    }
    /** After workers and already handed writes have drained, discard this
     * closed owner's in-memory views without evictions/saves or callbacks. */
    void discardHandedFault(){
        check();
        if(pendingInhabited!=null)throw new IllegalStateException("handed region fault receipt still pending");
        closed=true;
        for(var current:work.values())current.permitted.set(false);
        startsWork.clear();borders.clear();deferredBorders.clear();work.clear();withdrawing.clear();retainedSetsWaiting.clear();cancelRetainedJobs();retainedRuns.clear();retainedDeclined.clear();
        inhabitedDirty.clear();lightWrites.clear();lightPublications.clear();
    }

    public int buffered(){check();return work.size();}

    /** A retained PREGEN FULL can need a new detached halo read after its
     * ordinary completion poll. Admit it through the same bounded work queue,
     * never unconditionally from a poll or a retired generation. */
    boolean duePregenHaloRetry(ChunkPos at){
        check();var current=work.get(at);
        return !stopping&&current!=null&&current.demand!=null&&current.full!=null&&current.failure==null
                &&current.readyOrder==0&&current.permitted.get()&&!current.haloPreparing&&current.haloRetryWait==0
                &&(current.haloNeedsRead||!current.missingHalo.isEmpty())
                &&tickets.fullDemand(at.pack()).filter(current.demand::equals).isPresent()
                &&localPregen(at)&&lighting.isAwaitingLight(at);
    }

    boolean hasWork(ChunkPos position){
        check();var current=work.get(position);
        return current!=null&&current.demand!=null;
    }

    /** Includes withdrawn jobs until their worker has actually returned. */
    int inFlight(){
        check();int count=0;
        for(var current:work.values())if(!observedDone(current.job))count++;
        for(var border:borders.values())if(!observedDone(border.job))count++;
        for(var job:withdrawing.values())if(!observedDone(job))count++;
        for(var s:startsWork.values())if(!startsDone(s))count++;
        return count;
    }

    /** Keep at most two jobs per worker outstanding, as the stock generator does. */
    int flightLimit(){
        check();
        int count=workers instanceof java.util.concurrent.ThreadPoolExecutor pool?pool.getMaximumPoolSize():1;
        return (int)Math.clamp((long)count*2,1,128);
    }

    // A read through the same existing, published FULL body as surface()
    // and chunk_state. No raw holder is lent to a caller/worker.
    record SpawnOriginBody(long publication,calcite.world.WorldChunk world,StockWorldGeneration.FlatSpawnOrigin flat){}
    Optional<SpawnOriginBody> spawnOriginBody(ChunkPos at)throws IOException{
        check();
        if(!(generate instanceof StockWorldGeneration stock)||!permitsOrdinaryResidentReads())return Optional.empty();
        var current=sendable(at);if(current==null)return Optional.empty();
        long stamp=current.readyOrder;
        var held=editable(at);
        if(held.isEmpty()||readyOrder(at)!=stamp)return Optional.empty();
        var body=held.orElseThrow().world();
        return Optional.of(new SpawnOriginBody(stamp,body,stock.flatSpawnOrigin(body)));
    }

    // The native resolved precipitation cut has a kept FULL surface and
    // its own block-local biome. It never lends a mutable chunk to weather.
    record PrecipitationBody(ChunkPos column,long publication,int minY,int maxY,int top,int biome,boolean flat){}
    Optional<PrecipitationBody> precipitationBody(int x,int z)throws IOException{
        check();
        if(!(generate instanceof StockWorldGeneration stock)||!permitsOrdinaryResidentReads())return Optional.empty();
        var at=new ChunkPos(x>>4,z>>4);var current=sendable(at);
        if(current==null)return Optional.empty();
        long stamp=current.readyOrder;var held=editable(at);
        if(held.isEmpty()||readyOrder(at)!=stamp)return Optional.empty();
        var body=held.orElseThrow().world();long version=body.blockVersion();
        var flat=stock.flatPrecipitation(body);
        int top=flat==null?body.height(calcite.world.WorldChunk.Heightmap.MOTION_BLOCKING,x&15,z&15):flat.top();
        int y=Math.clamp(top,body.minY(),body.maxYExclusive()-1);
        int biome=flat==null?body.biome(x&15,y,z&15):flat.biome();
        if(readyOrder(at)!=stamp||body.blockVersion()!=version)return Optional.empty();
        return Optional.of(new PrecipitationBody(at,stamp,body.minY(),body.maxYExclusive(),top,biome,flat!=null));
    }

    boolean dryFlatAround(ChunkPos center){
        check();
        if(!(generate instanceof StockWorldGeneration stock)||!permitsOrdinaryResidentReads())return false;
        try{
            for(int z=center.z()-1;z<=center.z()+1;z++)for(int x=center.x()-1;x<=center.x()+1;x++){
                var at=new ChunkPos(x,z);var held=editable(at);
                if(readyOrder(at)==0||held.isEmpty()||!stock.matchesDryFlatGround(held.orElseThrow().world()))return false;
            }
        }catch(IOException ex){return false;}
        return true;
    }
    boolean permitsOrdinaryResidentReads(){check();return !stopping&&stockReadyTape==null;}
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

    /** Native starts rank from an already-published ordinary physical FULL only. */
    long readyStartsReadOrder(ChunkPos position){
        check();var current=sendable(position);
        return current==null||current.full.document()==null||current.editable==null?0:current.readyOrder;
    }

    /** Same held start source, without draining inhabited or loading a proto. */
    calcite.world.SavedStructureIndex readyStartsReadIndex(ChunkPos position){
        check();var current=sendable(position);
        if(current==null||current.full.document()==null||current.editable==null)
            throw new IllegalStateException("held starts source changed");
        return storage.structureIndex(current.editable.originalDocument());
    }

    boolean returningFull(ChunkPos position){
        check();var current=sendable(position);return current!=null&&current.returningFull;
    }

    @Override public Optional<ChunkPacket> ready(ChunkPos position){
        check();var current=sendable(position);
        return current==null?Optional.empty():Optional.of(livePassiveTimerPacket(current));
    }

    /** The actual published image at the same existing FULL permit;
     * neither storage nor lighting may be driven by a local resend. */
    Optional<ChunkPacket> publishedResend(ChunkPos position){
        check();
        if(stopping||stockReadyTape!=null||!lightWrites.isEmpty()||!lightPublications.isEmpty()
                ||!lighting.settledForResend(position))return Optional.empty();
        var current=sendable(position);
        return current==null||!current.permitted.get()?Optional.empty():Optional.of(livePassiveTimerPacket(current));
    }

    private Work sendable(ChunkPos position){
        var current=work.get(position);
        return current!=null&&current.full!=null&&current.demand!=null&&current.readyOrder!=0&&
                tickets.fullDemand(position.pack()).filter(current.demand::equals).isPresent()?current:null;
    }

    public Optional<FreshStockLighting.Full> full(ChunkPos position){
        check();try{drainPeriodicAt(position);drainInhabitedAt(position);}catch(IOException failure){throw new UncheckedIOException(failure);}
        var current=work.get(position);
        return current==null||current.full==null||current.readyOrder==0||(!current.pinned&&ready(position).isEmpty())
                ?Optional.empty():Optional.of(livePassiveTimerView(current));
    }

    /** The actual block-entity tick scan may skip an empty row list
     * without reading the queue/age fields of a prior terrain snapshot.
     * An active or unknown row keeps the original full-owner drain. */
    Optional<Tag> stationScanRows(ChunkPos at){
        check();
        var current=work.get(at);
        if(pendingTerrain!=null&&current!=null&&current.full!=null&&current.full.document()!=null&&
                current.readyOrder!=0&&(current.pinned||ready(at).isPresent())){
            var rows=current.full.document().tag().children().get("block_entities");
            if(rows instanceof ListTag list&&list.elements().isEmpty())return Optional.of(rows);
        }
        return full(at).map(FreshStockLighting.Full::document).map(doc->doc.tag().children().get("block_entities"));
    }

    /** Source-only map sample: no inhabited drain, tickets, generation,
     * storage read, pins or lighting advancement. Exclude stale or
     * draining FULL bodies even if their editable image still exists. */
    Optional<calcite.world.WorldChunk.DryMapPixel> stockDryMapPixel(int x,int z,int scale){
        return stockMapPixel(x,z,scale,null);
    }
    Optional<calcite.world.WorldChunk.DryMapPixel> stockMapPixel(int x,int z,int scale,calcite.world.StockFluidFacts facts){
        check();var pos=new ChunkPos(x>>4,z>>4);
        var current=sendable(pos);
        if(current==null||current.full.document()==null)return Optional.empty();
        return lighting.column(pos).flatMap(held->held.world().stockMapPixel(x&15,z&15,scale,facts));
    }

    /** Native check_banners may only inspect existing saved banner
     * coordinates in the very same current published FULL column
     * whose pixel was sampled. No editable/full acquisition, drain,
     * new ticket, disk read or alternate registry. Same-color rich or
     * ambiguous block-entity names remain unproved. */
    StockDryMapRaster.BannerMatch stockMapBanner(StockDryMapRaster.Banner banner){
        check();
        var unknown=StockDryMapRaster.BannerMatch.UNKNOWN;
        var gone=StockDryMapRaster.BannerMatch.GONE;
        var pos=new ChunkPos(banner.x()>>4,banner.z()>>4);var current=sendable(pos);
        if(current==null||current.full.document()==null)return unknown;
        var held=lighting.column(pos).orElse(null);
        if(held==null||banner.y()<held.world().minY()||banner.y()>=held.world().maxYExclusive())return unknown;
        var regs=calcite.world.VanillaWorldRegistries.v26_4_1();
        int state=held.world().block(banner.x()&15,banner.y(),banner.z()&15);
        if(state<0||state>=regs.blockStates().size())return unknown;
        int dye=stockBannerDye(state);
        if(dye!=banner.color())return gone; // no banner or a proven different stock dye
        var name=literalBannerName(current,banner.x(),banner.y(),banner.z());
        Tag saved=banner.name();
        var literal=StockSavedMapDecorations.plainLiteralName(saved);
        if(name==null||saved!=null&&literal==null)return unknown;
        return Objects.equals(name.value(),literal)?StockDryMapRaster.BannerMatch.SAME:gone;
    }

    static int stockBannerDye(int state){
        var regs=calcite.world.VanillaWorldRegistries.v26_4_1();
        if(state<0||state>=regs.blockStates().size())return -1;
        int type=regs.blockType(state);
        for(var color:calcite.wire.ScalarItemStacks.DyeColor.values()){
            String prefix="minecraft:"+color.saved();
            if(type==regs.blockTypeId(prefix+"_banner")||type==regs.blockTypeId(prefix+"_wall_banner"))return color.ordinal();
        }
        return -1;
    }
    private record BannerName(Tag value){}
    private BannerName literalBannerName(Work current,int bx,int by,int bz){
        // Current FULL, not the original loaded document or a separate
        // storage read. Native absent block entity gives an absent name.
        Tag entries=current.full.document().tag().children().get("block_entities");
        CompoundTag found=null;
        if(entries!=null){
            if(!(entries instanceof ListTag rows)||!rows.elements().isEmpty()&&rows.elementType()!=10)return null;
            for(var raw:rows.elements()){
                if(!(raw instanceof CompoundTag row))return null;
                var fields=row.children();
                if(!(fields.get("x") instanceof IntTag x)||!(fields.get("y") instanceof IntTag y)||
                        !(fields.get("z") instanceof IntTag z))return null;
                if(x.value()!=bx||y.value()!=by||z.value()!=bz)continue;
                if(found!=null||!new StringTag("minecraft:banner").equals(fields.get("id")))return null;
                found=row;
            }
        }
        Tag name=found==null?null:found.children().get("CustomName");
        return name==null||name instanceof StringTag text&&text.value().length()<=16384?new BannerName(name):null;
    }

    /** Exact item-use receipt from the existing current FULL holder,
     * rechecking the clicked state's identity; no alternate lookup. */
    StockDryMapRaster.Banner stockMapBannerAt(calcite.game.BlockPos at,int expectedState){
        check();int dye=stockBannerDye(expectedState);if(dye<0)return null;
        var p=new ChunkPos(at.x()>>4,at.z()>>4);var current=sendable(p);
        if(current==null||current.full.document()==null)return null;
        var held=lighting.column(p).orElse(null);
        if(held==null||at.y()<held.world().minY()||at.y()>=held.world().maxYExclusive()||
                held.world().block(at.x()&15,at.y(),at.z()&15)!=expectedState)return null;
        var name=literalBannerName(current,at.x(),at.y(),at.z());if(name==null)return null;
        return new StockDryMapRaster.Banner("banner-"+at.x()+","+at.y()+","+at.z(),at.x(),at.y(),at.z(),dye,name.value());
    }

    /** The native ceiling noise still requires the current published
     * FULL body at this global pixel origin. It needs no terrain reads. */
    Optional<calcite.world.WorldChunk.DryMapPixel> stockCeilingMapPixel(int x,int z,int scale){
        check();var pos=new ChunkPos(x>>4,z>>4);var current=sendable(pos);
        if(current==null||current.full.document()==null)return Optional.empty();
        return lighting.column(pos).flatMap(held->held.world().stockCeilingMapPixel(x,z,scale));
    }

    /** Mutable world data belongs to the tick owner and is retired with its ticket. */
    Optional<SavedChunkFeed.LoadedChunk> editable(ChunkPos position)throws IOException {
        check();drainPeriodicAt(position);drainInhabitedAt(position);
        var current=work.get(position);
        if(current==null||current.full==null||current.readyOrder==0||(!current.pinned&&
                tickets.fullDemand(position.pack()).filter(current.demand::equals).isEmpty()))return Optional.empty();
        if(current.full.document()==null)throw new IOException("stock chunk has no source document");
        return lighting.column(position);
    }

    Optional<calcite.world.StockKnownLocate.Proof> knownLocate(String id,calcite.game.BlockPos at,
            calcite.world.StockKnownLocate.Read read)throws IOException{
        check();
        if(!storage.stockLocateUnkeyed()||!(generate instanceof StockWorldGeneration stock))return Optional.empty();
        return stock.knownLocate(id,at,read);
    }

    /**
     * Snapshot only starts already visible to this owner; the worker may read saved starts
     * through the same storage lease, but cannot inspect a mutable holder or publish a result.
     * Missing/early/unsupported starts remain unknown to the positive-only search.
     */
    Optional<java.util.concurrent.Callable<Optional<calcite.world.StockKnownLocate.Proof>>> detachLocateScan(
            String id,calcite.game.BlockPos from,Map<ChunkPos,java.util.Set<String>> cached)throws IOException{
        check();
        if(!storage.stockLocateUnkeyed()||!(generate instanceof StockWorldGeneration stock)||!stock.knownLocateNames().contains(id))
            return Optional.empty();
        var known=locateSnapshot(cached);
        var snapshot=Map.copyOf(known);var used=new java.util.concurrent.atomic.AtomicBoolean();
        return Optional.of(()->{
            if(Thread.currentThread()==owner||!used.compareAndSet(false,true))
                throw new IllegalStateException("locate scan requires a single detached worker");
            return stock.knownLocate(id,from,at->{
                if(Thread.currentThread().isInterrupted())throw new java.io.InterruptedIOException("locate scan cancelled");
                var starts=snapshot.get(at);
                return starts==null?storage.locateStarts(at):StockLocateStarts.held(at,starts);
            });
        });
    }

    private Map<ChunkPos,java.util.Set<String>> locateSnapshot(Map<ChunkPos,java.util.Set<String>> cached){
        var known=new HashMap<ChunkPos,java.util.Set<String>>();
        cached.forEach((at,names)->known.put(at,java.util.Set.copyOf(names)));
        for(var entry:work.entrySet()){
            var at=entry.getKey();var current=entry.getValue();
            if(current.full==null||current.readyOrder==0||(!current.pinned&&sendable(at)==null)||
                    current.full.document()==null||current.editable==null)continue;
            known.put(at,java.util.Set.copyOf(storage.structureIndex(current.editable.originalDocument()).startNames()));
        }
        for(var at:startsWork.keySet())startsStage(at).ifPresent(doc->known.put(at,storage.structureIndex(doc).startNames()));
        return known;
    }

    /** Detached map-pass input: actual known names take priority, and only a real
     * absent slot or supported physical starts-only row permits generation. */
    Optional<java.util.concurrent.Callable<Optional<calcite.world.StockKnownLocate.MapReadSelection>>> detachMapReads(
            String id,calcite.game.BlockPos from,Map<ChunkPos,java.util.Set<String>> cached)throws IOException{
        check();if(!supportsStartsStage()||!(generate instanceof StockWorldGeneration stock)||
                !stock.knownLocateNames().contains(id))return Optional.empty();
        var snapshot=Map.copyOf(locateSnapshot(cached));var used=new AtomicBoolean();
        return Optional.of(()->{
            if(Thread.currentThread()==owner||!used.compareAndSet(false,true))
                throw new IllegalStateException("map reads require a single detached worker");
            return stock.locateMapReads(id,from,at->{
                if(Thread.currentThread().isInterrupted())throw new java.io.InterruptedIOException("map reads cancelled");
                var held=snapshot.get(at);
                var look=held!=null?StockLocateStarts.held(at,held):storage.locateStarts(at);
                if(look.known().isPresent())return new calcite.world.StockKnownLocate.MapObservation(look,Optional.empty(),false);
                // A mere unknown scan is NOT permission to regenerate a physical/unsupported row.
                var physical=storage.readStartsStage(at);
                boolean load=physical instanceof StartsRead.Loaded doc&&
                        doc.document().status().filter("minecraft:structure_starts"::equals).isPresent()&&look.read().isPresent();
                boolean missing=physical==StartsRead.Empty.MISSING&&look.read().isEmpty();
                if(!load&&!missing)return new calcite.world.StockKnownLocate.MapObservation(look,Optional.empty(),false);
                var generated=stock.freshLocateStarts(at).flatMap(doc->
                        doc.tag().children().get("structures") instanceof CompoundTag tags
                                ?calcite.world.SavedStructureIndex.rawStartNames(tags):Optional.empty());
                return new calcite.world.StockKnownLocate.MapObservation(look,generated,load&&generated.isPresent());
            });
        });
    }
    /** One real detached worker shares its physical look between the native
     * set-probe nearest pass and the separate full-start map-read pass. */
    record LocateTask(CompletableFuture<Optional<calcite.world.StockKnownLocate.NearestSelection>> answer,
                      java.util.concurrent.Callable<Optional<calcite.world.StockKnownLocate.MapReadSelection>> reads){}
    Optional<LocateTask> detachLocateCommand(
            String id,calcite.game.BlockPos from,Map<ChunkPos,java.util.Set<String>> cached)throws IOException{
        check();if(!supportsStartsStage()||!(generate instanceof StockWorldGeneration stock)||
                !stock.knownLocateNames().contains(id))return Optional.empty();
        var snapshot=Map.copyOf(locateSnapshot(cached));var used=new AtomicBoolean();
        var answer=new CompletableFuture<Optional<calcite.world.StockKnownLocate.NearestSelection>>();
        return Optional.of(new LocateTask(answer,()->{
            try{
                if(Thread.currentThread()==owner||!used.compareAndSet(false,true))
                    throw new IllegalStateException("locate command requires a single detached worker");
                record Physical(StockLocateStarts look,boolean permit,boolean load){}
                var seen=new HashMap<ChunkPos,Physical>();
                class Look {
                    Physical at(ChunkPos at)throws IOException{
                        if(Thread.currentThread().isInterrupted())throw new java.io.InterruptedIOException("locate command cancelled");
                        var prior=seen.get(at);
                        if(prior!=null)return new Physical(new StockLocateStarts(at,prior.look().known(),Optional.empty()),prior.permit(),prior.load());
                        var held=snapshot.get(at);var look=held!=null?StockLocateStarts.held(at,held):storage.locateStarts(at);
                        if(look.known().isPresent()){var physical=new Physical(look,false,false);seen.put(at,physical);return physical;}
                        var raw=storage.readStartsStage(at);
                        boolean load=raw instanceof StartsRead.Loaded doc&&
                                doc.document().status().filter("minecraft:structure_starts"::equals).isPresent()&&look.read().isPresent();
                        boolean missing=raw==StartsRead.Empty.MISSING&&look.read().isEmpty();
                        var physical=new Physical(look,load||missing,load);
                        // SavedLook.at does not keep clean absent slots or emit scans for them.
                        if(!missing)seen.put(at,physical);
                        return physical;
                    }
                }
                var look=new Look();
                var nearest=stock.locateNearestProbe(id,from,at->{
                    var physical=look.at(at);var probed=physical.permit()?stock.probeLocateStarts(at):Optional.<java.util.Set<String>>empty();
                    return new calcite.world.StockKnownLocate.ProbeObservation(physical.look(),probed);
                });
                // Native worker sends the actual nearest result before computing
                // the separate vanilla map reads on this same captured look.
                answer.complete(nearest);
                if(nearest.isEmpty())return Optional.empty();
                return stock.locateMapReads(id,from,at->{
                    var physical=look.at(at);
                    var generated=physical.permit()?stock.freshLocateStarts(at).flatMap(doc->
                            doc.tag().children().get("structures") instanceof CompoundTag tags
                                    ?calcite.world.SavedStructureIndex.rawStartNames(tags):Optional.empty())
                            :Optional.<java.util.Set<String>>empty();
                    return new calcite.world.StockKnownLocate.MapObservation(physical.look(),generated,
                            physical.load()&&generated.isPresent());
                });
            }catch(IOException|RuntimeException|Error failure){
                answer.completeExceptionally(failure);throw failure;
            }
        }));
    }

    boolean startsDeclined(ChunkPos at){
        check();var current=startsWork.get(at);return current!=null&&current.declined;
    }

    java.util.Set<String> knownLocateNames()throws IOException{
        check();
        return storage.stockLocateUnkeyed()&&generate instanceof StockWorldGeneration stock
                ?stock.knownLocateNames():java.util.Set.of();
    }

    StockLocateStarts locateStarts(ChunkPos at,java.util.Set<String> cached)throws IOException {
        return locateStarts(at,cached,true);
    }
    StockLocateStarts locateStarts(ChunkPos at,java.util.Set<String> cached,boolean readDisk)throws IOException {
        check();
        var held=editable(at);
        if(held.isPresent())return StockLocateStarts.held(at,structureIndex(held.get().originalDocument()).startNames());
        var proto=startsStage(at);
        if(proto.isPresent())return StockLocateStarts.held(at,structureIndex(proto.orElseThrow()).startNames());
        if(cached!=null)return StockLocateStarts.held(at,cached);
        return readDisk?storage.locateStarts(at):StockLocateStarts.unknown(at);
    }

    calcite.world.SavedStructureIndex structureIndex(ChunkNbtDocument document) {
        check();return storage.structureIndex(document);
    }
    Optional<calcite.world.SavedStructureIndex> savedStarts(ChunkPos at)throws IOException {
        check();return storage.savedStarts(at);
    }

    void publishLightRegionCut(RegionLayout.Snapshot layout,int dimension){
        check();lighting.publishSourceOwners(layout.playersApart(dimension)?at->layout.owner(dimension,at.x(),at.z()):null,
                java.util.concurrent.ForkJoinPool.commonPool());
    }
    LiveChunkLighting lighting(){check();refreshPregenLight();drainPeriodicUnchecked();drainInhabitedUnchecked();return lighting;}

    private void collectLighting() throws IOException {
        refreshPregenLight();finishInhabited();
        if(!lighting.settledForPeriodicSave())drainPeriodicTerrain();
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

    private boolean groupsLight(Map.Entry<ChunkPos,FreshStockLighting.Full> entry) {
        var current=work.get(entry.getKey());
        if(current==null||current.full==null)return false;
        var before=current.retainedSectionBefore==null?current.full.document():current.retainedSectionBefore;
        return storage.groupsOrdinaryTerrainRegion()
                ?SavedWorldWritePlan.ordinaryTerrainBody(before,entry.getValue().document(),dimension)
                :SavedWorldWritePlan.ordinaryLightBody(before,entry.getValue().document(),dimension);
    }

    private static boolean sameRegion(ChunkPos a,ChunkPos b){
        return a.regionX()==b.regionX()&&a.regionZ()==b.regionZ();
    }
    private static long regionKey(ChunkPos at){return ((long)at.regionX()<<32)|(at.regionZ()&0xffffffffL);}

    private int lightRunEnd(List<Map.Entry<ChunkPos,FreshStockLighting.Full>> writes,int from){
        var first=writes.get(from);var at=first.getKey();int end=from+1;
        // Preserve publication order. Recorded/replay and unsupported
        // bodies remain on the original serial path.
        if(stockReadyTape==null&&storage.groupsOrdinaryLightRegion()&&groupsLight(first))
            while(end<writes.size()&&end-from<Storage.REGION_PASS_LIMIT){
                var next=writes.get(end);
                if(!sameRegion(at,next.getKey())||!groupsLight(next))break;
                end++;
            }
        return end;
    }

    private List<OwnedSave> captureLightPass(List<Map.Entry<ChunkPos,FreshStockLighting.Full>> writes,int from,int end)
            throws IOException{
        long time=gameTime.getAsLong();
        var captures=new java.util.ArrayList<OwnedSave>(end-from);
        for(int j=from;j<end;j++){
            var row=writes.get(j);captures.add(prepareOwned(row.getKey(),row.getValue(),time));
        }
        return List.copyOf(captures);
    }

    private void acceptLightPass(List<OwnedSave> captures)throws IOException{
        // Validate the whole holder cut before publishing any member.
        for(var capture:captures)requireOwned(capture,false);
        for(var capture:captures)acceptOwned(capture);
        for(var capture:captures)lightWrites.remove(capture.position);
    }

    private record QueuedRegionPass(List<OwnedSave> captures,Storage.RegionSave receipt){}
    private static Throwable receiptFailure(Throwable first,Throwable next){
        if(next==null||first==next)return first;
        if(first==null)return next;
        // Collect every admitted receipt, but a later fatal error cannot
        // be disguised as a recoverable earlier I/O refusal.
        if(next instanceof Error&&!(first instanceof Error)){next.addSuppressed(first);return next;}
        first.addSuppressed(next);return first;
    }
    private static final int ORDINARY_REGION_QUEUE_LIMIT=8; // the stock region lane's capture bound

    /** Submit consecutive disjoint ordinary region runs before waiting. A
     * refused stage is still pre-publication: drain earlier work before
     * its original serial fallback. A clean refusal of an already queued
     * pass with successors cannot be retried out of source order: retain
     * its pending light, collect all admitted receipts and report failure.
     * No outward light notification crosses an unresolved publication. */
    private int pipelineLight(List<Map.Entry<ChunkPos,FreshStockLighting.Full>> writes,int from,int firstEnd)
            throws IOException{
        if(!storage.pipelinesOrdinaryLightRegion()||firstEnd-from<2||firstEnd>=writes.size()||lightRunEnd(writes,firstEnd)-firstEnd<2
                ||sameRegion(writes.get(from).getKey(),writes.get(firstEnd).getKey()))return from;
        var accepted=new java.util.ArrayList<QueuedRegionPass>();
        var regions=new java.util.HashSet<Long>();
        int cursor=from;
        Throwable stageFailure=null;
        while(cursor<writes.size()&&accepted.size()<ORDINARY_REGION_QUEUE_LIMIT)try{
            int end=cursor==from?firstEnd:lightRunEnd(writes,cursor);
            if(end-cursor<2||!regions.add(regionKey(writes.get(cursor).getKey())))break;
            var captures=captureLightPass(writes,cursor,end);
            var receipt=storage.beginOrdinaryRegion(captures.stream().map(OwnedSave::request).toList()).orElse(null);
            if(receipt==null)break;
            accepted.add(new QueuedRegionPass(captures,receipt));cursor=end;
        }catch(IOException|RuntimeException|Error refused){
            stageFailure=refused;break;
        }
        Throwable failure=null;
        for(var pass:accepted)try{
            if(!pass.receipt.await()){
                // With one receipt and no later submission, the original
                // clean-refusal fallback can still be executed in order.
                if(accepted.size()==1&&stageFailure==null)return from;
                throw new IOException("stock light region pass superseded in ordered queue");
            }
            acceptLightPass(pass.captures);
        }catch(IOException|RuntimeException|Error refused){
            failure=receiptFailure(failure,refused);
        }
        failure=receiptFailure(failure,stageFailure);
        if(failure instanceof IOException e)throw e;
        if(failure instanceof RuntimeException e)throw e;
        if(failure instanceof Error e)throw e;
        return cursor;
    }

    private void flushLighting() throws IOException {
        if(!lightWrites.isEmpty()){drainPeriodicTerrain();finishInhabited();}
        var writes=lightWrites.entrySet().stream().map(row->Map.entry(row.getKey(),row.getValue())).toList();
        for(int i=0;i<writes.size();){
            int end=lightRunEnd(writes,i);
            if(end-i>1){
                int submitted=pipelineLight(writes,i,end);
                if(submitted>i){i=submitted;continue;}
            }
            boolean grouped=false;
            if(end-i>1){
                var captures=captureLightPass(writes,i,end);
                grouped=storage.saveOrdinaryRegion(captures.stream().map(OwnedSave::request).toList());
                if(grouped)acceptLightPass(captures);
            }
            if(!grouped)for(int j=i;j<end;j++){
                var entry=writes.get(j);
                saveLightingOwned(entry.getKey(),entry.getValue());
                lightWrites.remove(entry.getKey());
            }
            i=end;
        }
        while(!lightPublications.isEmpty())lightPublished.accept(lightPublications.removeFirst());
        // A saved full column can wait for its 3×3 neighborhood to initialize. Publish only
        // after the light engine has finished and all resulting document writes have succeeded.
        if(stockReadyTape!=null&&stockReadyTape.mode()==ReplayInputTape.Mode.REPLAY){
            if(closingStockReplay)return; // teardown must not consume an unexecuted recorded publication
            // Hold early completions invisible. A recorded late completion remains pending
            // until ordinary owner work admits it; leaving the tick with that receipt fails closed.
            while(true){
                var expected=stockReadyTape.peekStockReady(stockReadyDimension);
                if(expected.isEmpty())return;
                var receipt=expected.orElseThrow();var at=receipt.position();var current=work.get(at);
                if(current==null||!canPublish(at,current))return;
                if(!publication(at,current).equals(receipt))
                    throw new calcite.wire.ProtocolException("different stock FULL holder or order: "+receipt);
                publishFull(at,current);
            }
        }
        for(var entry:java.util.List.copyOf(work.entrySet()))
            if(canPublish(entry.getKey(),entry.getValue()))publishFull(entry.getKey(),entry.getValue());
    }

    private boolean canPublish(ChunkPos at,Work current){
        return current.demand!=null&&tickets.fullDemand(at.pack()).filter(current.demand::equals).isPresent()
                &&current.full!=null&&(current.full.document()==null||current.editable!=null)
                &&current.readyOrder==0&&!lighting.isAwaitingLight(at);
    }
    private StockReadyReceipt publication(ChunkPos at,Work current){
        return new StockReadyReceipt(stockReadyDimension,at,current.demand.holderSerial(),
                current.demand.epoch(),Math.incrementExact(lastReadyOrder));
    }
    private void publishFull(ChunkPos at,Work current)throws IOException{
        if(current.full.document()!=null&&current.editable!=null){
            var typed=calcite.world.SavedPendingBlockEntity.normalizeActive(current.full.document(),current.editable.world());
            if(typed.isPresent()){
                // Ordinary containers expose only their type/position; other supported
                // block entities expose saved fields. Publish their canonical public view with the durable body.
                var document=typed.orElseThrow();
                var packet=calcite.world.SavedPendingBlockEntity.projectNormalizedActive(
                        current.full.packet(),current.full.document(),document);
                saveOwned(at,new FreshStockLighting.Full(packet,current.full.ticks(),document));
            }
        }
        // Validate the live holder and its normalized, successfully written body before committing
        // the receipt. No packet or saved document comes from the recording.
        if(stockReadyTape!=null){
            if(current.full.document()==null||current.editable==null)
                throw new calcite.wire.ProtocolException("stock FULL audit requires a durable admitted document");
            var receipt=publication(at,current);
            if(stockReadyTape.mode()==ReplayInputTape.Mode.REPLAY)stockReadyTape.acceptStockReady(receipt);
            else stockReadyTape.stockReady(receipt);
        }
        current.returningFull=current.beenFull;
        current.readyOrder=++lastReadyOrder;
        current.halo=Map.of();current.missingHalo=Set.of();current.haloNeedsRead=false;
        becameFull.accept(at);
        if(!current.beenFull){
            current.beenFull=true;
            if(current.generated!=null)notice(at,current,current.generated);
        }
    }

    /** Shape edits use the existing light owner. Clear the marks only after its writes succeed. */
    void postProcess(ChunkPos at,boolean chestCenter)throws IOException {
        drainPeriodicTerrain();finishInhabited();
        check();
        if(!lightWrites.isEmpty())flushLighting();
        var full=full(at).orElseThrow();var column=editable(at).orElseThrow();
        var doc=full.document();var world=column.world();
        if(calcite.world.SavedPostProcessing.hasMarks(doc)){
            var pass=calcite.world.SavedPostProcessing.prepare(doc,world);
            if(pass.isEmpty())return;
            var changes=pass.get().changes();
            for(var change:changes)if(!LiveChunkEditor.canReplace(column,change.position(),change.state()))return;
            if(!changes.isEmpty()){
                for(var change:changes)lighting.editBlock(change.position(),change.state());
                // Flag 276 excludes a client block update and drops, but light still propagates.
                collectLighting();
                flushLighting();
                full=full(at).orElseThrow();
            }
            doc=calcite.world.SavedPostProcessing.clear(full.document(),world);
        }
        var after=calcite.world.SavedPendingBlockEntity.afterMarks(doc,world).orElse(doc);
        if(after!=full.document())save(at,new FreshStockLighting.Full(full.packet(),full.ticks(),after));
        applyDryUpgrade(at,chestCenter);
    }

    /** Native stock dry upgrade: one center writes, the exact held 3x3 is
     * read-only. Unknown input stays pending; only the player-free proved
     * same-center chest pair may swap canonical Items. No drops, ticks,
     * provider or replay authority. Flags 18 publish only after durability. */
    private void applyDryUpgrade(ChunkPos at,boolean chestCenter)throws IOException{
        var full=full(at).orElseThrow();var doc=full.document();
        if(!calcite.world.SavedDryUpgrade.pending(doc)||stockReadyTape!=null||
                !calcite.world.SavedDryUpgrade.source(doc,dimension,chestCenter))return;
        var sources=new java.util.ArrayList<ChunkNbtDocument>(9);
        var worlds=new LinkedHashMap<ChunkPos,calcite.world.WorldChunk>();
        var holders=new LinkedHashMap<ChunkPos,SavedChunkFeed.LoadedChunk>();
        for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++){
            var pos=new ChunkPos(at.x()+dx,at.z()+dz);
            var held=editable(pos);var body=full(pos);
            if(held.isEmpty()||body.isEmpty()||body.get().document()==null||
                    held.get().originalDocument()!=body.get().document()||pos.equals(at)&&body.get().document()!=doc||
                    !calcite.world.SavedDryUpgrade.source(body.get().document(),dimension,chestCenter&&pos.equals(at)))return;
            sources.add(body.get().document());worlds.put(pos,held.get().world());holders.put(pos,held.get());
        }
        var pass=calcite.world.SavedDryUpgrade.prepare(doc,dimension,worlds,chestCenter);
        if(pass.isEmpty())return;
        var changes=pass.get().changes();var center=holders.get(at);
        for(var change:changes)if(!LiveChunkEditor.canReplace(center,change.position(),change.after()))return;
        boolean pairedSource=pass.get().chestRows()!=null;
        if(!sameUpgradeChestProjection(full.packet(),pass.get(),at)||!storage.proveDryUpgrade(at,sources,pairedSource))return;
        if(changes.isEmpty()){
            save(at,new FreshStockLighting.Full(full.packet(),full.ticks(),calcite.world.SavedDryUpgrade.clear(doc,pass.get())));
            return;
        }
        for(var change:changes)if(lighting.editBlock(change.position(),change.after())!=change.before())
            throw new IOException("held dry upgrade state changed after its proof");
        collectLighting();
        // Accept the marker removal in the same physical center write as
        // its changed terrain. No intermediate marked changed center save.
        var updated=lightWrites.get(at);
        if(updated==null||!sameUpgradeChestProjection(updated.packet(),pass.get(),at))
            throw new IOException("dry upgrade lost its center light write/projection");
        lightWrites.put(at,new FreshStockLighting.Full(updated.packet(),updated.ticks(),
                calcite.world.SavedDryUpgrade.clear(updated.document(),pass.get())));
        flushLighting();
        for(var change:changes)lightPublished.accept(new LiveChunkEditor.Edit(
                new calcite.wire.PlayBlockActionPackets.Update(change.position().pack(),change.after()),List.of()));
    }

    /** Native chest's client tag has no Items. A pair never publishes an
     * invented inventory packet, changes row identity or gains a menu. */
    private static boolean sameUpgradeChestProjection(ChunkPacket packet,calcite.world.SavedDryUpgrade.Pass pass,ChunkPos at){
        if(pass.chestRows()==null)return true;
        var projected=new java.util.ArrayList<ChunkPacket.BlockEntity>();
        for(var raw:pass.chestRows().elements()){
            if(!(raw instanceof CompoundTag row))return false;
            var item=FreshStockLighting.project(at,row);if(item.isEmpty())return false;
            projected.add(item.get());
        }
        return projected.equals(packet.blockEntities());
    }

    /** Accept a native-shaped receipt only for the very same currently
     * held old FULL physical body. This never marks it dirty, loads a
     * chunk, sends a packet or mutates the existing full document. */
    private void retainBlending(List<LegacyTerrainBlender.PackedReceipt> receipts){
        if(stockReadyTape!=null||!(generate instanceof StockWorldGeneration))return;
        for(var receipt:receipts){
            var at=receipt.position();var held=work.get(at);
            if(held==null||held.blendingSeen||held.full==null||held.full.document()==null||held.editable==null||held.readyOrder==0||
                    !held.permitted.get()||(!held.pinned&&!held.demand.equals(tickets.fullDemand(at.pack()).orElse(null)))||
                    held.editable.originalDocument()!=held.full.document()||lightWrites.containsKey(at))continue;
            var source=held.full.document();
            if(!LegacyTerrainBlender.heldPackedSource(source,dimension))continue;
            try{
                if(!receipt.matches(source)||!storage.proveHeldBlending(source))continue;
            }catch(IOException unavailable){
                // This is optional retained metadata. Failure to prove it
                // cannot revoke the new center's already-durable publication.
                continue;
            }
            held.blendingSeen=true;
            var original=(CompoundTag)source.tag().children().get("blending_data");
            if(!original.equals(receipt.packed()))held.blending=new HeldBlending(original,receipt.packed());
        }
    }

    /** Publish an edited document and packet after the storage comparison succeeds. */
    void save(ChunkPos position,FreshStockLighting.Full updated)throws IOException {
        check();save(position,updated,gameTime.getAsLong());
    }
    void save(ChunkPos position,FreshStockLighting.Full updated,long saveTime)throws IOException {
        check();var current=work.get(position);
        if(current==null||current.full==null||current.readyOrder==0||(!current.pinned&&
                !current.demand.equals(tickets.fullDemand(position.pack()).orElse(null))))
            throw new IOException("stock chunk is no longer held by its ticket");
        saveOwned(position,updated,saveTime);
    }

    boolean stockPendingChestSequenceReady()throws IOException{check();return storage.stockPendingChestSequenceReady();}
    boolean saveStockPendingChestSequence(ChunkPos position,FreshStockLighting.Full updated,long time,
            StockPendingChestSequenceCut cut)throws IOException{
        check();drainPeriodicTerrain();finishInhabited();
        var current=work.get(position);
        if(current==null||!current.pinned||current.readyOrder==0||current.retainedSectionBefore!=null||
                current.editable==null||current.blending!=null||!current.passiveTimers.isEmpty())return false;
        var ready=prepareOwned(position,updated,time);
        if(!cut.matches(ready.request())||!storage.saveStockPendingChestSequence(ready.request(),cut))return false;
        acceptOwned(ready);return true;
    }

    boolean stockPendingChestColumnsReady(boolean sequence)throws IOException{check();return storage.stockPendingChestColumnsReady(sequence);}
    boolean saveStockPendingChestColumns(Map<ChunkPos,FreshStockLighting.Full> updated,long time,StockPendingChestSequenceCut cut)throws IOException{
        check();if(updated.size()<2||updated.size()>3)return false;
        drainPeriodicTerrain();finishInhabited();
        var captures=new java.util.ArrayList<OwnedSave>();
        var first=updated.keySet().iterator().next();
        for(var entry:updated.entrySet()){
            var position=entry.getKey();var current=work.get(position);
            if(position.regionX()!=first.regionX()||position.regionZ()!=first.regionZ()||
                    current==null||!current.pinned||current.readyOrder==0||current.retainedSectionBefore!=null||
                    current.editable==null||current.blending!=null||!current.passiveTimers.isEmpty())return false;
            captures.add(prepareOwned(position,entry.getValue(),time));
        }
        var requests=captures.stream().map(OwnedSave::request).toList();
        if(!cut.matches(requests))return false;
        for(var capture:captures)requireOwned(capture,false);
        if(!storage.saveStockPendingChestColumns(requests,cut))return false;
        // No holder is acknowledged until every member's one physical
        // region/optional RNG receipt is definitive.
        for(var capture:captures)requireOwned(capture,false);
        for(var capture:captures)acceptOwned(capture);
        return true;
    }

    private static long inhabited(ChunkNbtDocument doc){return doc.inhabitedTime();}
    private static ChunkNbtDocument passiveTimerView(ChunkNbtDocument doc,Map<calcite.game.BlockPos,PassiveTimerChange> passiveTimers,boolean removed)throws IOException{
        if(passiveTimers.isEmpty())return doc;
        var rows=doc.tag().children().get("block_entities");
        if(!(rows instanceof ListTag list)){
            if(removed&&rows==null)return doc;
            throw new IOException("held timer lost its row list");
        }
        var changes=new java.util.ArrayList<Tag>(list.elements());boolean changed=false;
        var seen=new java.util.HashSet<calcite.game.BlockPos>();
        for(int i=0;i<changes.size();i++)if(changes.get(i) instanceof CompoundTag row){
            var f=row.children();
            if(!(f.get("x") instanceof IntTag x)||!(f.get("y") instanceof IntTag y)||!(f.get("z") instanceof IntTag z))continue;
            var p=new calcite.game.BlockPos(x.value(),y.value(),z.value());var h=passiveTimers.get(p);if(h==null)continue;
            if(!seen.add(p))throw new IOException("duplicate held timer row");
            if(row.equals(h.before())){changes.set(i,h.after());changed=true;}
            else if(!row.equals(h.after()))throw new IOException("held timer row changed outside its timer owner");
        }
        if(!removed&&seen.size()!=passiveTimers.size())throw new IOException("held timer row missing");
        if(!changed)return doc;
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("block_entities",new ListTag(10,changes));
        return doc.withTag(new CompoundTag(fields));
    }
    /** Gateway Age is part of its existing stock chunk projection. Hive
     * clocks are not sent in the update tag. No new packet or recipient. */
    private static ChunkPacket passiveTimerPacket(ChunkPacket packet,ChunkNbtDocument document,
            Map<calcite.game.BlockPos,PassiveTimerChange> timers)throws IOException{
        List<ChunkPacket.BlockEntity> projected=null;
        for(var entry:timers.entrySet()){
            var change=entry.getValue();if(!change.gateway())continue;var p=entry.getKey();
            CompoundTag row=null;
            if(document.tag().children().get("block_entities") instanceof ListTag list)
                for(var raw:list.elements())if(raw instanceof CompoundTag r&&LiveStockHiveTimers.at(p,r)){row=r;break;}
            var prior=FreshStockLighting.project(packet.position(),change.before()).orElseThrow();
            var desired=row==null?null:FreshStockLighting.project(packet.position(),row).orElseThrow();
            var values=projected==null?packet.blockEntities():projected;int found=-1;
            for(int i=0;i<values.size();i++){
                var be=values.get(i);if(be.packedXz()!=prior.packedXz()||be.y()!=prior.y())continue;
                if(found!=-1)throw new IOException("duplicate passive timer packet row");found=i;
            }
            if(desired==null){
                if(found!=-1)throw new IOException("removed gateway retained its packet row");continue;
            }
            if(found==-1)throw new IOException("gateway lost its existing packet row");
            var old=values.get(found);
            if(old.equals(desired))continue;
            if(!old.equals(prior))throw new IOException("gateway packet row changed outside its timer owner");
            if(projected==null)projected=new java.util.ArrayList<>(values);
            projected.set(found,desired);
        }
        return projected==null?packet:new ChunkPacket(packet.position(),packet.heightmaps(),packet.sections(),projected,packet.light());
    }
    private static ChunkPacket livePassiveTimerPacket(Work current){
        // With only hive clocks, the ordinary ready packet is unchanged.
        for(var change:current.passiveTimers.values())if(change.gateway())return livePassiveTimerView(current).packet();
        return current.full.packet();
    }
    private static FreshStockLighting.Full livePassiveTimerView(Work current){
        if(current.passiveTimers.isEmpty())return current.full;
        if(current.passiveTimerView==null)try{
            var doc=passiveTimerView(current.full.document(),current.passiveTimers,false);
            var packet=passiveTimerPacket(current.full.packet(),doc,current.passiveTimers);
            current.passiveTimerView=new FreshStockLighting.Full(packet,current.full.ticks(),doc,current.full.handoff());
        }catch(IOException failure){throw new UncheckedIOException(failure);}
        return current.passiveTimerView;
    }
    boolean deferStockHiveTurn(calcite.game.BlockPos pos,CompoundTag expected)throws IOException{
        return passiveTimerTurn(pos,expected,false,true);
    }
    boolean canStockGatewayTurn(calcite.game.BlockPos pos,CompoundTag expected)throws IOException{
        return passiveTimerTurn(pos,expected,true,false);
    }
    boolean deferStockGatewayTurn(calcite.game.BlockPos pos,CompoundTag expected)throws IOException{
        return passiveTimerTurn(pos,expected,true,true);
    }
    /** Only native canonical hive clocks and passive gateway Age. No general
     * dirty block-entity mutator; actual physical before-image remains separate. */
    private boolean passiveTimerTurn(calcite.game.BlockPos pos,CompoundTag expected,boolean gateway,boolean apply)throws IOException{
        check();var at=new ChunkPos(pos.x()>>4,pos.z()>>4);
        // Active station row reads drain any overlapping immutable physical cut.
        var full=full(at).orElse(null);var current=work.get(at);
        if(full==null||current==null||!current.pinned||!current.permitted.get()||current.editable==null)return false;
        var terrain=current.editable.world();
        if(pos.y()<terrain.minY()||pos.y()>=terrain.maxYExclusive())return false;
        int state=terrain.block(pos.x()&15,pos.y(),pos.z()&15);
        if(gateway?!LiveStockGatewayTimers.isGateway(state):!LiveStockHiveTimers.isHive(state))return false;
        var next=gateway?LiveStockGatewayTimers.advance(pos,expected):LiveStockHiveTimers.advance(pos,expected);
        if(next==null)return false;
        if(!(full.document().tag().children().get("block_entities") instanceof ListTag list))return false;
        int found=0;for(Tag raw:list.elements())if(raw instanceof CompoundTag row&&LiveStockHiveTimers.at(pos,row)){
            if(!expected.equals(row))return false;found++;
        }
        if(found!=1)return false;
        var originalProjection=FreshStockLighting.project(at,expected);
        if(gateway){
            var original=originalProjection.orElse(null);if(original==null)return false;
            int matching=0;for(var packet:full.packet().blockEntities())if(packet.packedXz()==original.packedXz()&&packet.y()==original.y()){
                if(!packet.equals(original))return false;matching++;
            }
            if(matching!=1)return false;
        }else if(!originalProjection.equals(FreshStockLighting.project(at,next)))return false;
        var before=current.passiveTimers.get(pos);if(before!=null&&(before.gateway()!=gateway||!before.after().equals(expected)))return false;
        if(!apply)return true;
        var changes=new LinkedHashMap<>(current.passiveTimers);changes.put(pos,new PassiveTimerChange(before==null?expected:before.before(),next,gateway));
        current.passiveTimers=Map.copyOf(changes);current.passiveTimerView=null;
        inhabitedDirty.add(at);
        if(pendingInhabited!=null)pendingInhabited.nextDirty.add(at);
        if(pendingTerrain!=null)pendingTerrain.nextDirty.add(at);
        return true;
    }
    void inhabit(ChunkPos at)throws IOException{
        check();var body=sendable(at);
        if(body==null||body.full.document()==null||!body.permitted.get())
            throw new IOException("inhabited column is no longer a held FULL body");
        body.inhabitedDelta++;inhabitedDirty.add(at);
        if(pendingInhabited!=null)pendingInhabited.nextDirty.add(at);
        if(pendingTerrain!=null)pendingTerrain.nextDirty.add(at);
    }
    OptionalLong inhabitedTime(ChunkPos at){
        check();var body=sendable(at);
        return body==null||body.full.document()==null?OptionalLong.empty():OptionalLong.of(inhabited(body.full.document())+body.inhabitedDelta);
    }
    private ChunkNbtDocument withLiveInhabited(ChunkPos at,ChunkNbtDocument snapshot){
        if(snapshot==null||!inhabitedDirty.contains(at))return snapshot;
        var body=work.get(at);
        try{snapshot=passiveTimerView(snapshot,body.passiveTimers,false);}catch(IOException failure){throw new UncheckedIOException(failure);}
        if(body.inhabitedDelta==0)return snapshot;
        var fields=new LinkedHashMap<>(snapshot.tag().children());
        fields.put("InhabitedTime",new LongTag(inhabited(body.full.document())+body.inhabitedDelta));
        return snapshot.withTag(new CompoundTag(fields));
    }
    Optional<ChunkNbtDocument> liveSnapshot(ChunkPos at){
        check();var body=sendable(at);
        if(body==null)return Optional.empty();
        return lighting.snapshot(at).or(()->Optional.ofNullable(body.full.document())).map(doc->withLiveInhabited(at,doc));
    }
    private void saveOwned(ChunkPos position,FreshStockLighting.Full updated)throws IOException{
        saveOwned(position,updated,gameTime.getAsLong());
    }
    private record OwnedSave(ChunkPos position,Work current,FreshStockLighting.Full before,
            FreshStockLighting.Full updated,boolean dirty,long delta,SavedChunkFeed.LoadedChunk decoded,
            Storage.SaveRequest request,HeldBlending blending,Map<calcite.game.BlockPos,PassiveTimerChange> passiveTimers) {}

    private OwnedSave prepareOwned(ChunkPos position,FreshStockLighting.Full updated,long saveTime)throws IOException{
        var current=work.get(position);
        if(current==null||current.full==null)throw new IOException("stock chunk is no longer owned");
        var before=current.full.document();var after=updated.document();
        if(before==null||after==null||!position.equals(updated.packet().position())||!position.equals(after.position()))
            throw new IOException("edited stock chunk lacks a matching document");
        if(!current.permitted.get())throw new IOException("stock save permit withdrawn");
        boolean dirty=inhabitedDirty.contains(position);
        var passiveTimers=current.passiveTimers;
        if(!passiveTimers.isEmpty()){
            // An ordinary terrain replacement may have removed the source.
            // Never reinsert that row or silently overwrite a different row.
            var withTimers=passiveTimerView(after,passiveTimers,true);
            var projected=passiveTimerPacket(updated.packet(),withTimers,passiveTimers);
            if(withTimers!=after||projected!=updated.packet()){
                after=withTimers;updated=new FreshStockLighting.Full(projected,updated.ticks(),after,updated.handoff());
            }
        }
        // Native Level's saved Whole always supplies its game time and
        // current inhabited value, not the possibly stale/raw NBT tags that
        // an edit or light snapshot carried from loading the source column.
        var wanted=new LongTag(inhabited(before)+(dirty?current.inhabitedDelta:0));
        var time=new LongTag(saveTime);
        if(!Objects.equals(after.tag().children().get("InhabitedTime"),wanted)
                ||!Objects.equals(after.tag().children().get("LastUpdate"),time)){
            var fields=new LinkedHashMap<>(after.tag().children());
            fields.put("InhabitedTime",wanted);fields.put("LastUpdate",time);
            after=after.withTag(new CompoundTag(fields));updated=new FreshStockLighting.Full(updated.packet(),updated.ticks(),after);
        }
        var blend=current.blending;
        if(blend!=null&&Objects.equals(before.tag().children().get("blending_data"),blend.original())&&
                Objects.equals(after.tag().children().get("blending_data"),blend.original())){
            var fields=new LinkedHashMap<>(after.tag().children());fields.put("blending_data",blend.packed());
            after=after.withTag(new CompoundTag(fields));updated=new FreshStockLighting.Full(updated.packet(),updated.ticks(),after);
        }else blend=null;
        SavedChunkFeed.LoadedChunk decoded=null;
        if(current.editable!=null)decoded=SavedChunkFeed.decodeStock(after,dimension);
        if(!passiveTimers.isEmpty()){
            // A missing timer row is acceptable only alongside a physical
            // source replacement, never a lost timer in an unchanged block.
            if(decoded==null)throw new IOException("held timer lost its editable source");
            var rows=after.tag().children().get("block_entities");
            for(var pos:passiveTimers.keySet()){
                boolean found=false;
                if(rows instanceof ListTag list)for(var raw:list.elements())if(raw instanceof CompoundTag r&&LiveStockHiveTimers.at(pos,r)){found=true;break;}
                if(!found){
                    int state=decoded.world().block(pos.x()&15,pos.y(),pos.z()&15);
                    if(passiveTimers.get(pos).gateway()?LiveStockGatewayTimers.isGateway(state):LiveStockHiveTimers.isHive(state))
                        throw new IOException("held passive timer omitted from its unchanged block");
                }
            }
        }
        return new OwnedSave(position,current,current.full,updated,dirty,current.inhabitedDelta,decoded,
                new Storage.SaveRequest(position,current.retainedSectionBefore==null?before:current.retainedSectionBefore,after,current.permitted),blend,passiveTimers);
    }

    private void requireOwned(OwnedSave ready,boolean accrued)throws IOException{
        var position=ready.position;var current=ready.current;
        if(work.get(position)!=current||current.full!=ready.before||(!accrued&&current.inhabitedDelta!=ready.delta)
                ||inhabitedDirty.contains(position)!=ready.dirty||!current.passiveTimers.equals(ready.passiveTimers)||!current.permitted.get())
            throw new IOException("stock save owner changed during commit");
    }

    private void acceptOwned(OwnedSave ready)throws IOException{acceptOwned(ready,false);}
    private void acceptOwned(OwnedSave ready,boolean accrued)throws IOException{
        var position=ready.position;var current=ready.current;var updated=ready.updated;var decoded=ready.decoded;
        requireOwned(ready,accrued);
        recordWrite(position);
        current.full=updated;current.retainedSectionBefore=null;current.passiveTimers=Map.of();current.passiveTimerView=null;
        if(ready.blending()!=null&&current.blending==ready.blending())current.blending=null;
        if(ready.dirty){
            current.inhabitedDelta-=ready.delta;
            if(current.inhabitedDelta==0)inhabitedDirty.remove(position);
        }
        if(decoded!=null){
            var prior=current.editable;
            current.editable=new SavedChunkFeed.LoadedChunk(position,prior.world(),decoded.sky(),decoded.block(),
                    decoded.projected(),decoded.entityPositions(),updated.document(),null);
            lighting.rebase(current.editable);
        }
    }

    private record InhabitedPass(List<OwnedSave> captures,Storage.RegionSave receipt,LinkedHashSet<ChunkPos> nextDirty) {}
    private OwnedSave pendingCapture(ChunkPos at){
        if(pendingInhabited!=null)for(var capture:pendingInhabited.captures)if(capture.position.equals(at))return capture;
        return null;
    }
    private boolean startInhabited(List<OwnedSave> captures)throws IOException{
        if(pendingInhabited!=null)throw new IOException("stock inhabited pass already in flight");
        var immutable=List.copyOf(captures);
        var receipt=storage.beginOrdinaryRegion(immutable.stream().map(OwnedSave::request).toList()).orElse(null);
        if(receipt==null)return false;
        // If this cut commits, newly dirtied positions follow older
        // uncaptured holders in the order their next increments arrive.
        var nextDirty=new LinkedHashSet<>(inhabitedDirty);
        for(var capture:immutable)nextDirty.remove(capture.position);
        pendingInhabited=new InhabitedPass(immutable,receipt,nextDirty);return true;
    }
    private boolean finishInhabited()throws IOException{
        var held=pendingInhabited;if(held==null)return false;
        try{
            if(!held.receipt.await())return false;
            // Validate the whole owner cut before accepting any of its members.
            for(var capture:held.captures){
                var current=capture.current;var at=capture.position;
                if(work.get(at)!=current||current.full!=capture.before||!current.permitted.get()||!inhabitedDirty.contains(at))
                    throw new IOException("stock inhabited receipt no longer belongs to its holder");
            }
            for(var capture:held.captures)acceptOwned(capture,true);
            held.nextDirty.retainAll(inhabitedDirty);
            inhabitedDirty.clear();inhabitedDirty.addAll(held.nextDirty);
            return true;
        }finally{pendingInhabited=null;}
    }
    /** One bounded ordinary region capture can be submitted before waiting.
     * The periodic replay/level metadata barrier still uses the blocking
     * checkpoint below, and may not overtake this receipt. */
    boolean beginInhabitedCheckpoint(long time)throws IOException{
        check();
        if(stockReadyTape!=null||pendingInhabited!=null||!storage.groupsOrdinaryRegion())return false;
        flushLighting();
        var ordered=List.copyOf(inhabitedDirty);
        if(ordered.size()<2)return false;
        var first=ordered.getFirst();var captures=new java.util.ArrayList<OwnedSave>();
        for(var at:ordered){
            if(captures.size()>=Storage.REGION_PASS_LIMIT||at.regionX()!=first.regionX()||at.regionZ()!=first.regionZ())break;
            var current=work.get(at);
            if(current==null||current.full==null||current.editable==null||current.readyOrder==0)return false;
            captures.add(prepareOwned(at,current.full,time));
        }
        return captures.size()>1&&startInhabited(captures);
    }
    /** Does not wait for a slow worker. A clean refusal keeps the dirty
     * delta for the next serial CAS. A failure cannot acknowledge the cut. */
    boolean pollInhabitedCheckpoint()throws IOException{
        check();if(pendingInhabited==null)return true;
        if(!pendingInhabited.receipt.done())return false;
        finishInhabited();return true;
    }
    private void drainInhabitedAt(ChunkPos at)throws IOException{
        if(pendingCapture(at)!=null)finishInhabited();
    }
    private void drainInhabitedUnchecked(){
        try{finishInhabited();}catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    private void saveOwned(ChunkPos position,FreshStockLighting.Full updated,long saveTime)throws IOException{
        // Resolve the earlier owner cut before constructing the next exact
        // before-image. Both metadata fields below come from the live holder,
        // even if the edit/light document was made before that earlier save.
        drainPeriodicTerrain();finishInhabited();
        var ready=prepareOwned(position,updated,saveTime);var request=ready.request;
        storage.save(request.position(),request.expected(),request.updated(),request.permit());
        acceptOwned(ready);
    }

    private void saveLightingOwned(ChunkPos position,FreshStockLighting.Full updated)throws IOException{
        drainPeriodicTerrain();finishInhabited();var ready=prepareOwned(position,updated,gameTime.getAsLong());var request=ready.request;
        storage.saveLighting(request.position(),request.expected(),request.updated(),request.permit());acceptOwned(ready);
    }
    boolean groupsPeriodicQueueRegion(){check();return stockReadyTape==null&&storage.groupsPeriodicQueueRegion();}
    boolean groupsMixedRosterTerrain(SavedWorldStart.MixedPlayerRoster roster){
        check();return stockReadyTape==null&&storage.groupsMixedRosterTerrain(roster);
    }
    private OwnedSave captureQueue(TicketedStockSimulation.QueueSnapshot row,long time,SavedChunkTicks codec)throws IOException{
        var at=new ChunkPos(row.position().x(),row.position().z());var current=work.get(at);
        if(current==null||current.full==null||current.readyOrder==0||!current.pinned)
            throw new IOException("periodic tick column is no longer held");
        var before=current.full;var tags=new LinkedHashMap<>(before.document().tag().children());
        tags.putAll(codec.pack(time,row.queues()).children());
        return prepareOwned(at,new FreshStockLighting.Full(before.packet(),row.queues(),
                before.document().withTag(new CompoundTag(tags))),time);
    }
    record PeriodicTerrain(List<OwnedSave> captures,int queues,Storage.PeriodicReceipt receipt,
            LinkedHashSet<ChunkPos> earlierDirty,LinkedHashSet<ChunkPos> nextDirty,
            java.util.function.Consumer<ChunkPos> invalidate,
            java.util.function.Consumer<calcite.game.BlockPos.ChunkPos> accepted){}
    boolean periodicTerrainWork(){
        check();return !inhabitedDirty.isEmpty()||pendingInhabited!=null||pendingTerrain!=null
                ||!lightWrites.isEmpty()||!lightPublications.isEmpty()||!lighting.settledForPeriodicSave();
    }
    Optional<PeriodicTerrain> stagePeriodicTerrain(List<TicketedStockSimulation.QueueSnapshot> snapshots,long time,SavedChunkTicks codec,
            int remainingRows,long remainingBytes,java.util.function.Consumer<ChunkPos> invalidate,
            java.util.function.Consumer<calcite.game.BlockPos.ChunkPos> accepted)throws IOException{
        return stagePeriodicTerrain(snapshots,time,codec,remainingRows,remainingBytes,invalidate,accepted,false,null);
    }
    Optional<PeriodicTerrain> stagePeriodicTerrain(List<TicketedStockSimulation.QueueSnapshot> snapshots,long time,SavedChunkTicks codec,
            int remainingRows,long remainingBytes,java.util.function.Consumer<ChunkPos> invalidate,
            java.util.function.Consumer<calcite.game.BlockPos.ChunkPos> accepted,boolean mixed,SavedWorldStart.MixedPlayerRoster roster)throws IOException{
        check();
        if(remainingRows<=0||remainingBytes<=0||stockReadyTape!=null||pendingInhabited!=null||pendingTerrain!=null||
                !(mixed?storage.groupsMixedRosterTerrain(roster):storage.groupsPeriodicQueueRegion())
                ||!lightWrites.isEmpty()||!lightPublications.isEmpty()||!lighting.settledForPeriodicSave())return Optional.empty();
        var captures=new java.util.ArrayList<OwnedSave>();
        var requests=new java.util.ArrayList<Storage.PeriodicSave>();
        var selected=new java.util.HashSet<ChunkPos>();var oldDirty=new LinkedHashSet<>(inhabitedDirty);
        for(var row:snapshots){
            if(captures.size()>=remainingRows)return Optional.empty();
            var capture=captureQueue(row,time,codec);
            if(!selected.add(capture.position)||capture.current.editable==null||capture.current.blending!=null||
                    !lighting.settledForResend(capture.position))return Optional.empty();
            captures.add(capture);requests.add(new Storage.PeriodicSave(capture.request,true));
        }
        int queues=captures.size();
        for(var at:oldDirty)if(selected.add(at)){
            if(captures.size()>=remainingRows)return Optional.empty();
            var current=work.get(at);
            if(current==null||current.full==null||current.editable==null||current.readyOrder==0||current.blending!=null||
                    !lighting.settledForResend(at))return Optional.empty();
            var capture=prepareOwned(at,current.full,time);
            captures.add(capture);requests.add(new Storage.PeriodicSave(capture.request,false));
        }
        if(captures.isEmpty())return Optional.empty();
        var receipt=(mixed?storage.stageMixedTerrain(List.copyOf(requests),remainingRows,remainingBytes,roster):
                storage.stagePeriodicTerrain(List.copyOf(requests),remainingRows,remainingBytes)).orElse(null);
        if(receipt==null)return Optional.empty();
        return Optional.of(new PeriodicTerrain(List.copyOf(captures),queues,receipt,oldDirty,new LinkedHashSet<>(),invalidate,accepted));
    }
    boolean mixedTerrainCurrent(PeriodicTerrain cut){
        check();
        if(pendingTerrain!=null||pendingInhabited!=null||!inhabitedDirty.equals(cut.earlierDirty)||
                !lightWrites.isEmpty()||!lightPublications.isEmpty()||!lighting.settledForPeriodicSave())return false;
        try{for(var row:cut.captures)requirePeriodic(row);return true;}
        catch(IOException changed){return false;}
    }
    void activatePeriodicTerrain(PeriodicTerrain cut){
        check();
        // Register every live holder before the world seals the physical
        // group. An aborted stage has not changed any dirty holder.
        if(pendingTerrain!=null)throw new IllegalStateException("periodic terrain already handed");
        pendingTerrain=cut;
    }
    void discardPeriodicTerrain(PeriodicTerrain cut){
        check();
        if(pendingTerrain!=cut)throw new IllegalStateException("foreign periodic terrain stage");
        pendingTerrain=null;
    }
    boolean hasPeriodicTerrain(){check();return pendingTerrain!=null;}
    private void requirePeriodic(OwnedSave row)throws IOException{
        var current=row.current;
        if(work.get(row.position)!=current||current.full!=row.before||!current.permitted.get()||
                current.inhabitedDelta<row.delta||!current.passiveTimers.equals(row.passiveTimers)||row.dirty&&!inhabitedDirty.contains(row.position))
            throw new IOException("periodic terrain receipt lost its live holder");
    }
    private void acceptPeriodic(OwnedSave row)throws IOException{
        requirePeriodic(row);
        // A formerly clean captured queue row can become inhabited while
        // the earlier physical immutable cut is outstanding.
        recordWrite(row.position);var current=row.current;current.full=row.updated;current.retainedSectionBefore=null;current.passiveTimers=Map.of();current.passiveTimerView=null;
        if(row.dirty){
            current.inhabitedDelta-=row.delta;
            if(current.inhabitedDelta==0)inhabitedDirty.remove(row.position);
        }
        if(row.decoded!=null){
            var prior=current.editable;var decoded=row.decoded;
            current.editable=new SavedChunkFeed.LoadedChunk(row.position,prior.world(),decoded.sky(),decoded.block(),
                    decoded.projected(),decoded.entityPositions(),row.updated.document(),null);
            lighting.rebase(current.editable);
        }
    }
    boolean collectPeriodicTerrain(boolean wait)throws IOException{
        check();var held=pendingTerrain;
        if(held==null)return true;
        if(!wait&&!held.receipt.done())return false;
        var result=held.receipt.await();boolean liveAccepted=false;
        try{
            for(var row:held.captures)if(result.accepted().contains(row.request))requirePeriodic(row);
            var earlier=new LinkedHashSet<ChunkPos>();
            for(int i=0;i<held.captures.size();i++){
                var row=held.captures.get(i);
                if(result.accepted().contains(row.request)){
                    acceptPeriodic(row);
                    if(i<held.queues){
                        held.invalidate.accept(row.position);
                        held.accepted.accept(new calcite.game.BlockPos.ChunkPos(row.position.x(),row.position.z()));
                    }
                }else if(row.dirty)earlier.add(row.position);
            }
            var retained=new LinkedHashSet<ChunkPos>();
            for(var at:held.earlierDirty)if(earlier.contains(at)&&inhabitedDirty.contains(at))retained.add(at);
            held.nextDirty.retainAll(inhabitedDirty);
            retained.addAll(held.nextDirty);retained.addAll(inhabitedDirty);
            inhabitedDirty.clear();inhabitedDirty.addAll(retained);
            liveAccepted=true;
        }finally{try{held.receipt.finish(liveAccepted);}finally{pendingTerrain=null;}}
        var failure=result.failure();
        if(failure instanceof IOException e)throw e;if(failure instanceof RuntimeException e)throw e;if(failure instanceof Error e)throw e;
        if(failure!=null)throw new IOException("periodic terrain worker failed",failure);
        return true;
    }
    private void drainPeriodicTerrain()throws IOException{collectPeriodicTerrain(true);}
    private void drainPeriodicUnchecked(){
        try{drainPeriodicTerrain();}catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    private void drainPeriodicAt(ChunkPos at)throws IOException{
        if(pendingTerrain!=null)for(var row:pendingTerrain.captures)if(row.position.equals(at)){drainPeriodicTerrain();return;}
    }

    private static int queueRunEnd(List<TicketedStockSimulation.QueueSnapshot> snapshots,int from){
        var first=snapshots.get(from).position();int end=from+1;
        while(end<snapshots.size()&&end-from<Storage.REGION_PASS_LIMIT){
            var next=snapshots.get(end).position();
            if((first.x()>>5)!=(next.x()>>5)||(first.z()>>5)!=(next.z()>>5))break;
            end++;
        }
        return end;
    }
    private List<OwnedSave> captureQueueRun(List<TicketedStockSimulation.QueueSnapshot> snapshots,int from,int end,
            long time,SavedChunkTicks codec)throws IOException{
        var captures=new java.util.ArrayList<OwnedSave>(end-from);
        for(int i=from;i<end;i++)captures.add(captureQueue(snapshots.get(i),time,codec));
        return List.copyOf(captures);
    }
    private void acceptQueueRun(List<OwnedSave> captures,java.util.function.Consumer<ChunkPos> invalidate,
            java.util.function.Consumer<calcite.game.BlockPos.ChunkPos> accepted)throws IOException{
        for(var capture:captures)requireOwned(capture,false);
        for(var capture:captures){
            acceptOwned(capture);invalidate.accept(capture.position);
            accepted.accept(new calcite.game.BlockPos.ChunkPos(capture.position.x(),capture.position.z()));
        }
    }
    private static long queueRegion(TicketedStockSimulation.QueueSnapshot snapshot){
        var at=snapshot.position();return ((long)(at.x()>>5)<<32)|((at.z()>>5)&0xffffffffL);
    }

    /** Like native D2679, hand bounded disjoint runs before the first wait.
     * A later read can now follow its earlier region and precede the next.
     * The original periodic gate and contiguous dirty order are unchanged.
     * A clean refused queued predecessor with durable successors cannot be
     * retried out of source order; retire every actual accepted receipt and
     * report the refusal, leaving the failed live queue for its next cut. */
    private int pipelineQueues(List<TicketedStockSimulation.QueueSnapshot> snapshots,int from,int firstEnd,
            long time,SavedChunkTicks codec,java.util.function.Consumer<ChunkPos> invalidate,
            java.util.function.Consumer<calcite.game.BlockPos.ChunkPos> accepted)throws IOException{
        if(firstEnd-from<2||firstEnd>=snapshots.size()||queueRunEnd(snapshots,firstEnd)-firstEnd<2
                ||queueRegion(snapshots.get(from))==queueRegion(snapshots.get(firstEnd)))return from;
        var passes=new java.util.ArrayList<QueuedRegionPass>();
        var regions=new java.util.HashSet<Long>();
        int cursor=from;Throwable stageFailure=null;
        while(cursor<snapshots.size()&&passes.size()<ORDINARY_REGION_QUEUE_LIMIT)try{
            int end=cursor==from?firstEnd:queueRunEnd(snapshots,cursor);
            if(end-cursor<2||!regions.add(queueRegion(snapshots.get(cursor))))break;
            var captures=captureQueueRun(snapshots,cursor,end,time,codec);
            var receipt=storage.beginPeriodicQueueRegion(captures.stream().map(OwnedSave::request).toList()).orElse(null);
            if(receipt==null)break;
            passes.add(new QueuedRegionPass(captures,receipt));cursor=end;
        }catch(IOException|RuntimeException|Error refused){stageFailure=refused;break;}
        Throwable failure=null;
        for(var pass:passes)try{
            if(!pass.receipt.await()){
                if(passes.size()==1&&stageFailure==null)return from;
                throw new IOException("stock periodic queue region superseded in ordered queue");
            }
            acceptQueueRun(pass.captures,invalidate,accepted);
        }catch(IOException|RuntimeException|Error refused){failure=receiptFailure(failure,refused);}
        failure=receiptFailure(failure,stageFailure);
        if(failure instanceof IOException e)throw e;
        if(failure instanceof RuntimeException e)throw e;
        if(failure instanceof Error e)throw e;
        return cursor;
    }

    /** Preserve native scheduled container order, then let the existing
     * inhabited pass handle the uncaptured dirty tail. A queue-bearing save
     * includes that holder's exact current inhabited delta, as before. */
    void checkpointQueueRegions(List<TicketedStockSimulation.QueueSnapshot> snapshots,long time,SavedChunkTicks codec,
            java.util.function.Consumer<ChunkPos> invalidate,
            java.util.function.Consumer<calcite.game.BlockPos.ChunkPos> accepted)throws IOException{
        check();drainPeriodicTerrain();finishInhabited();
        for(int from=0;from<snapshots.size();){
            int end=queueRunEnd(snapshots,from);
            if(end-from>1){
                int next=pipelineQueues(snapshots,from,end,time,codec,invalidate,accepted);
                if(next>from){from=next;continue;}
            }
            var captures=captureQueueRun(snapshots,from,end,time,codec);
            boolean grouped=false;
            if(captures.size()>1){
                grouped=storage.savePeriodicQueueRegion(captures.stream().map(OwnedSave::request).toList());
            }
            if(grouped)acceptQueueRun(captures,invalidate,accepted);
            else for(int i=from;i<end;i++){
                var capture=captures.get(i-from);var req=capture.request;
                try{storage.save(req.position(),req.expected(),req.updated(),req.permit());acceptOwned(capture);}
                finally{invalidate.accept(capture.position());}
                accepted.accept(snapshots.get(i).position());
            }
            from=end;
        }
    }

    private void persistInhabited(ChunkPos at,long time)throws IOException{
        if(!inhabitedDirty.contains(at))return;
        var body=work.get(at);
        if(body==null||body.full==null)throw new IOException("inhabited holder lost before save");
        saveOwned(at,body.full,time);
    }
    private int inhabitedRunEnd(List<ChunkPos> ordered,int from){
        var at=ordered.get(from);int end=from+1;
        if(storage.groupsOrdinaryRegion())while(end<ordered.size()&&end-from<Storage.REGION_PASS_LIMIT){
            if(!sameRegion(at,ordered.get(end)))break;
            end++;
        }
        return end;
    }

    private List<OwnedSave> captureInhabitedPass(List<ChunkPos> ordered,int from,int end,long time)throws IOException{
        var captures=new java.util.ArrayList<OwnedSave>(end-from);
        for(int j=from;j<end;j++){
            var position=ordered.get(j);var body=work.get(position);
            if(body==null||body.full==null||!inhabitedDirty.contains(position))
                throw new IOException("inhabited holder lost before region save");
            captures.add(prepareOwned(position,body.full,time));
        }
        return List.copyOf(captures);
    }

    private record InhabitedQueue(int next,Throwable failure){}

    /** The periodic checkpoint owns the ticket thread throughout capture
     * and collection, unlike the explicitly asynchronous single-pass API.
     * Admit bounded disjoint FIFO runs before waiting. A clean refusal
     * with queued successors retains that delta for the next checkpoint
     * instead of retrying it after a younger accepted durable write. A
     * failed stage still leaves healthy later runs eligible, as in the
     * original per-pass checkpoint. */
    private InhabitedQueue pipelineInhabited(List<ChunkPos> ordered,int from,int firstEnd,long time){
        if(stockReadyTape!=null||!storage.pipelinesOrdinaryInhabitedRegion()||firstEnd-from<2
                ||firstEnd>=ordered.size()||inhabitedRunEnd(ordered,firstEnd)-firstEnd<2
                ||sameRegion(ordered.get(from),ordered.get(firstEnd)))return new InhabitedQueue(from,null);
        var accepted=new java.util.ArrayList<QueuedRegionPass>();
        var regions=new java.util.HashSet<Long>();
        int cursor=from,failedThrough=from;
        Throwable stageFailure=null;
        while(cursor<ordered.size()&&accepted.size()<ORDINARY_REGION_QUEUE_LIMIT){
            int end=cursor+1;
            try{
                end=cursor==from?firstEnd:inhabitedRunEnd(ordered,cursor);
                if(end-cursor<2||!regions.add(regionKey(ordered.get(cursor))))break;
                var captures=captureInhabitedPass(ordered,cursor,end,time);
                var receipt=storage.beginOrdinaryRegion(captures.stream().map(OwnedSave::request).toList()).orElse(null);
                if(receipt==null)break;
                accepted.add(new QueuedRegionPass(captures,receipt));cursor=end;
            }catch(IOException|RuntimeException|Error refused){
                stageFailure=refused;failedThrough=end;break;
            }
        }
        Throwable failure=null;
        for(var pass:accepted)try{
            if(!pass.receipt.await()){
                if(accepted.size()==1&&stageFailure==null)return new InhabitedQueue(from,null);
                throw new IOException("stock inhabited region pass superseded in ordered queue");
            }
            for(var capture:pass.captures)requireOwned(capture,false);
            for(var capture:pass.captures)acceptOwned(capture);
        }catch(IOException|RuntimeException|Error refused){
            failure=receiptFailure(failure,refused);
        }
        failure=receiptFailure(failure,stageFailure);
        return new InhabitedQueue(Math.max(cursor,failedThrough),failure);
    }

    void checkpointInhabited(long time)throws IOException{
        check();drainPeriodicTerrain();finishInhabited();flushLighting();Exception first=null;
        var ordered=List.copyOf(inhabitedDirty);
        for(int i=0;i<ordered.size();){
            int end=inhabitedRunEnd(ordered,i);
            var pipeline=pipelineInhabited(ordered,i,end,time);
            if(pipeline.failure instanceof Error fatal)throw fatal; // all submitted receipts were collected
            if(pipeline.failure instanceof Exception problem){
                if(first==null)first=problem;else if(first!=problem)first.addSuppressed(problem);
            }
            if(pipeline.next>i){i=pipeline.next;continue;}
            boolean grouped=false,failed=false;
            if(end-i>1)try{
                var captures=captureInhabitedPass(ordered,i,end,time);
                if(startInhabited(captures))grouped=finishInhabited();
                else {
                    grouped=storage.saveOrdinaryRegion(captures.stream().map(OwnedSave::request).toList());
                    if(grouped)for(var capture:captures)acceptOwned(capture);
                }
            }catch(IOException|RuntimeException error){
                failed=true;if(first==null)first=error;else if(first!=error)first.addSuppressed(error);
            }
            if(!grouped&&!failed)for(int j=i;j<end;j++)try{persistInhabited(ordered.get(j),time);}
            catch(IOException|RuntimeException error){if(first==null)first=error;else if(first!=error)first.addSuppressed(error);}
            i=end;
        }
        if(first instanceof IOException e)throw e;
        if(first instanceof RuntimeException e)throw e;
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

    private void beforeEviction(ChunkPos at,Work current) {
        if(current.beenFull) {
            current.beenFull=false;
            notice(at,current,null);
        }
    }

    private void retire(ChunkPos position,Work current){
        drainPeriodicUnchecked();drainInhabitedUnchecked();
        if(current.editable!=null){
            try {
                flushLighting();
                // A ready FULL body must be lit/saved before taking away its
                // initialized halo, even if a preceding bounded 64-column
                // step left it pending. Preserve light owner's existing order.
                // Incomplete 3x3 halos don't become runnable (CAL-2659).
                while(lighting.readyLightDependsOn(position)){
                    collectLighting();
                    flushLighting();
                }
                persistInhabited(position,gameTime.getAsLong());
                beforeEviction(position,current);
                lighting.withdraw(position);
                collectLighting();
                flushLighting();
            }catch(IOException failure){throw new UncheckedIOException(failure);}
        } else {
            if(inhabitedDirty.contains(position))throw new IllegalStateException("inhabited holder lost its editable body");
            beforeEviction(position,current);
        }
        cancelHaloRead(current);
        decorations.withdrawUnstarted(current.permitted);
        cancelRetainedCenter(current);
        // A queued fresh pass with no dispatched CPU work has returned.
        // Granted/running work must still finish before replacement.
        if(work.remove(position,current)&&!observedDone(current.job))withdrawing.put(position,current.job);
    }
    private void check(){
        if(Thread.currentThread()!=owner||closed)throw new IllegalStateException("chunk frontier requires its live owner");
    }
    @Override public void close(){
        check();RuntimeException failure=null;
        try {
            closingStockReplay=true;cancelRetainedJobs();
            // A parked starts error must not skip the established FULL metadata drain.
            for(var entry:List.copyOf(startsWork.entrySet()))try{retireStarts(entry.getKey(),entry.getValue());}
            catch(RuntimeException error){if(failure==null)failure=error;else if(failure!=error)failure.addSuppressed(error);}
            try{
                checkpointInhabited(gameTime.getAsLong());
                for(var slot:List.copyOf(work.entrySet()))beforeEviction(slot.getKey(),slot.getValue());
            }catch(IOException io){
                var error=new UncheckedIOException(io);
                if(failure==null)failure=error;else failure.addSuppressed(error);
            }catch(RuntimeException error){if(failure==null)failure=error;else if(failure!=error)failure.addSuppressed(error);}
        }finally {
            closed=true;
            for(var current:work.values())current.permitted.set(false);
            for(var border:borders.values())border.permit.set(false);
            for(var stage:startsWork.values())stage.permitted.set(false);
            startsWork.clear();borders.clear();deferredBorders.clear();work.clear();withdrawing.clear();retainedSetsWaiting.clear();cancelRetainedJobs();retainedRuns.clear();retainedDeclined.clear();inhabitedDirty.clear();
        }
        if(failure!=null)throw failure;
    }

}
