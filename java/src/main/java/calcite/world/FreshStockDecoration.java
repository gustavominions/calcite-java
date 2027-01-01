package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Finite fresh-world stock feature cohort. Work is owner-confined and
 * can be advanced one terrain or decoration job at a time. No columns are published to a world.
 */
public final class FreshStockDecoration implements StockWorldGeneration.Cohort {
    private static final CompoundTag EMPTY_STRUCTURES=emptyStructures();
    private static CompoundTag emptyStructures(){
        // Native make_empty_structures_tag inserts into JavaHashMap,
        // whose serialized order is References then starts. Map.of
        // randomizes iteration order across JVMs even for these two keys.
        var ordered=new LinkedHashMap<String,calcite.wire.NbtCodec.Tag>();
        var empty=new CompoundTag(Map.of());
        ordered.put("References",empty);
        ordered.put("starts",empty);
        return new CompoundTag(ordered);
    }

    // Serialization provenance only: bound to the actual fresh structured
    // terrain and structures, never a grant of generation/storage authority.
    private record NativeStructuredOrder(TerrainHandoff.Unlit terrain,CompoundTag structures,List<CompoundTag> blockEntities,
                                         FeatureRegion.NativeDungeonFullOrder dungeon){}
    public record Column(TerrainHandoff.Unlit terrain,SavedChunkTicks.Queues ticks,
                         calcite.wire.NbtCodec.CompoundTag structures,
                         List<calcite.wire.NbtCodec.CompoundTag> blockEntities,
                         List<calcite.wire.NbtCodec.CompoundTag> entities,
                         Map<Integer,PoiChunkData.Section> pois,NativeStructuredOrder nativeOrder) {
        public Column {
            blockEntities=List.copyOf(blockEntities);entities=List.copyOf(entities);pois=Map.copyOf(pois);
            if(nativeOrder!=null&&(nativeOrder.terrain()!=terrain||nativeOrder.structures()!=structures
                    ||nativeOrder.blockEntities()!=blockEntities))
                throw new IllegalArgumentException("ordinary structured FULL order source changed");
        }
        public Column(TerrainHandoff.Unlit terrain,SavedChunkTicks.Queues ticks,CompoundTag structures,
                      List<CompoundTag> blockEntities,List<CompoundTag> entities,Map<Integer,PoiChunkData.Section> pois){
            this(terrain,ticks,structures,blockEntities,entities,pois,null);
        }
        boolean nativeStructuredFullOrder(){return nativeOrder!=null&&nativeOrder.dungeon()==null;}
        boolean nativeUnstructuredFullOrder(){return nativeOrder!=null&&nativeOrder.dungeon()!=null;}
        boolean nativeOrdinaryFullOrder(){return nativeOrder!=null;}
        List<CompoundTag> nativeFreshSavedEntities(){
            return nativeUnstructuredFullOrder()?nativeOrder.dungeon().saved():blockEntities;
        }
        List<CompoundTag> nativeFreshPacketEntities(){
            return nativeUnstructuredFullOrder()?nativeOrder.dungeon().packet():blockEntities;
        }
        private Column withNativeStructuredFullOrder(){
            return new Column(terrain,ticks,structures,blockEntities,entities,pois,new NativeStructuredOrder(terrain,structures,blockEntities,null));
        }
        private Column withNativeUnstructuredFullOrder(FeatureRegion.NativeDungeonFullOrder dungeon){
            return new Column(terrain,ticks,structures,blockEntities,entities,pois,new NativeStructuredOrder(terrain,structures,blockEntities,dungeon));
        }
        public Column(TerrainHandoff.Unlit terrain,SavedChunkTicks.Queues ticks,calcite.wire.NbtCodec.CompoundTag structures,
                      List<calcite.wire.NbtCodec.CompoundTag> blockEntities,List<calcite.wire.NbtCodec.CompoundTag> entities) {
            this(terrain,ticks,structures,blockEntities,entities,Map.of());
        }
        public Column(TerrainHandoff.Unlit terrain,SavedChunkTicks.Queues ticks,calcite.wire.NbtCodec.CompoundTag structures,
                      List<calcite.wire.NbtCodec.CompoundTag> blockEntities) {
            this(terrain,ticks,structures,blockEntities,List.of());
        }
        public Column(TerrainHandoff.Unlit terrain,SavedChunkTicks.Queues ticks,calcite.wire.NbtCodec.CompoundTag structures) {
            this(terrain,ticks,structures,List.of());
        }
        public Column(TerrainHandoff.Unlit terrain,SavedChunkTicks.Queues ticks) {
            this(terrain,ticks,EMPTY_STRUCTURES);
        }
        Column withEntities(List<calcite.wire.NbtCodec.CompoundTag> entities) {
            return new Column(terrain,ticks,structures,blockEntities,entities,pois,nativeOrder);
        }
        Column withPois(Map<Integer,PoiChunkData.Section> pois) {
            return new Column(terrain,ticks,structures,blockEntities,entities,pois,nativeOrder);
        }
    }

    private final ChunkPos center;
    private final long seed;
    private final NoiseTerrain.Level level;
    private final SurfaceAssets surfaces;
    private final SurfaceAssets.Settings settings;
    private final FeatureFacts facts;
    private final CarverTerrain terrain;
    private final FreshWorldTerrain structureCheck;
    private final StockStructureTemplates templates;
    private final ClimateBiomeSource.Resolver biomes;
    private final StockDecorator decorator;
    private final List<ChunkPos> terrainPlan, decorationPlan, outputPositions;
    private final boolean sharedFresh,narrowFreshBodies,nativeStructuredFullOrder,nativeCanonicalUnstructured;
    private boolean nativeUnstructuredFullOrder;
    private record SharedBasis(List<ChunkPos> centers,ClimateBiomeSource source,CarverAssets carvers,
                             StockWorldGeneration.Structures assets,boolean structures,boolean positiveStructures){}
    private final SharedBasis sharedBasis;
    // These values are detached immutable NoiseTerrain.Chunk snapshots. FeatureRegion.Chunk
    // always constructs its own dense mutable states and post lists from them.
    private record BaseSnapshot(NoiseTerrain.Chunk terrain,FreshWorldTerrain.StructureProof structureProof){}
    private final Map<ChunkPos,BaseSnapshot> suppliedBases;
    private final Map<ChunkPos,BaseSnapshot> sharedBases;
    private final Map<ChunkPos,FeatureRegion.Chunk> chunks=new HashMap<>();
    private final Map<ChunkPos,List<RuntimePalette>> quarts=new HashMap<>();
    // The explicit native block comparison owns its exact first-touch jobs.
    // Default ordinary, retained, structured and provider paths never acquire it.
    private StockBiomeDemandOwner stockBiomeJobs;
    private boolean stageStockBiomeJobs;
    private int stagedBiomeBlocks,stagedBiomeScalars;
    // Cold stock schedule confined to this admitted cohort. Its aligned
    // immutable quart rows never authorize an additional terrain body.
    private List<NativeStockBiomeSchedule.Job> nativeBiomeSchedule;
    private boolean liveNativeBiomeSchedule,liveNativeStarts;
    private Map<Integer,List<ChunkPos>> nativeBiomeRelease=Map.of();
    private final List<StockWorldGeneration.RetainedDecorationSets> retainedChanges=new ArrayList<>();
    private boolean retainedStreaming;
    private StockWorldGeneration.RetainedDecorationSets retainedCompleted;
    private Map<ChunkPos,RetainedStockWhole> retainedReads=Map.of();
    private NativeStockBiomeSchedule.RetainedPlan retainedPlan;
    private final Map<ChunkPos,List<RuntimePalette>> readReady=new HashMap<>();
    private int nativeBiomeNext,nativeBiomeBlocks,nativeStartBlocks;
    private StockWorldGeneration ordinarySource;
    private FreshStockBiomeDependencies.Lease biomeLease;
    private FreshStockBiomeDependencies.Claim biomeClaim;
    private boolean biomeDirect;
    private FreshStockRingDependencies.Lease ringLease;
    private FreshStockRingDependencies.Claim ringClaim;
    private boolean ringDirect;

    private StructurePlacements.RingStages roomRings,scheduledRings;
    private boolean scheduledRingRoomStaged;
    private final Map<ChunkPos,ChunkNbtDocument> saved;
    private final boolean savedTerrain, savedRetroDecorated;
    private final java.util.Set<ChunkPos> lateInputs, retainedDecoratedInputs, ordinaryFullInputs;
    private final boolean strictFullHalo,positiveGap;
    private List<StockWorldGeneration.LateDecoration> late=List.of();
    private final LegacyTerrainBlender.Region blendRegion;
    private int terrainNext, decorationNext,generatedTerrain,provedStructureBases,adaptedBases,verifiedStructureBases;
    private boolean failed, taken,sharedWriteRefused;

    /** Open a fresh cohort using verified local feature facts and surface and carver assets. */
    public static FreshStockDecoration withoutStructures(ChunkPos center,String settings,long seed,
            NoiseTerrain.Level level,ClimateBiomeSource source,SurfaceAssets surfaces,CarverAssets carvers,
            Path featureFacts) throws IOException {
        return withoutStructures(center,settings,seed,level,source,surfaces,carvers,featureFacts,null);
    }
    public static FreshStockDecoration withoutStructures(ChunkPos center,String settings,long seed,
            NoiseTerrain.Level level,ClimateBiomeSource source,SurfaceAssets surfaces,CarverAssets carvers,
            Path featureFacts,StockStructureTemplates templates) throws IOException {
        return new FreshStockDecoration(center,settings,seed,level,source,surfaces,carvers,FeatureFacts.open(featureFacts),null,templates);
    }

    /** Explicit comparison owner for ordinary fresh structure-free stock
     * biome jobs. The public generation path stays per chunk; only this
     * independent lane may dispatch native-shaped complete biome blocks. */
    static FreshStockDecoration withStockBiomeBlocks(ChunkPos center,String name,long seed,NoiseTerrain.Level level,
            ClimateBiomeSource source,SurfaceAssets surfaces,CarverAssets carvers,Path facts,StockStructureTemplates templates)throws IOException {
        var cohort=withoutStructures(center,name,seed,level,source,surfaces,carvers,facts,templates);
        if(!cohort.biomes.stockBlockEligible())
            throw new UnsupportedOperationException("native stock biome block source required");
        cohort.stockBiomeJobs=new StockBiomeDemandOwner(cohort.terrainPlan,cohort.quarts,cohort.biomes,level);
        return cohort;
    }

    /** Isolate the native-shaped block handoff from DECORATE without
     * prefetching earlier than the existing comparison owner's first touch.
     * Not selected by the public/default generation path. */
    static FreshStockDecoration withStagedStockBiomeBlocks(ChunkPos center,String name,long seed,NoiseTerrain.Level level,
            ClimateBiomeSource source,SurfaceAssets surfaces,CarverAssets carvers,Path facts,StockStructureTemplates templates)throws IOException{
        var cohort=withStockBiomeBlocks(center,name,seed,level,source,surfaces,carvers,facts,templates);
        cohort.stageStockBiomeJobs=cohort.stockBiomeJobs.hasBlocks();
        return cohort;
    }

    /** Cold structure-free mathematical reference: native BIOMES jobs in
     * exact scheduler order, before each dependent terrain's surface.
     * The admitted TERRAIN and DECORATE sets cannot change. No public
     * runtime, retained/saved, provider or ticket path selects this lane. */
    static FreshStockDecoration withNativeStockBiomeSchedule(ChunkPos center,String name,long seed,NoiseTerrain.Level level,
            ClimateBiomeSource source,SurfaceAssets surfaces,CarverAssets carvers,Path facts,StockStructureTemplates templates)throws IOException{
        var cohort=withoutStructures(center,name,seed,level,source,surfaces,carvers,facts,templates);
        if(!cohort.narrowFreshBodies||!cohort.biomes.stockBlockEligible())
            throw new UnsupportedOperationException("native stock cold biome schedule required");
        cohort.nativeBiomeSchedule=NativeStockBiomeSchedule.plan(center,cohort.terrainPlan,cohort.decorationPlan);
        return cohort;
    }
    /** The canonical fresh structure-free stock factory has already
     * admitted the mutable dependency cut. Reuse the exact cold schedule
     * inside its ordinary worker, not a second scheduler or shared cache.
     * Other biome sources and stock-edge cuts preserve their old owner. */
    static FreshStockDecoration scheduledWithoutStructures(ChunkPos center,String name,long seed,NoiseTerrain.Level level,
            ClimateBiomeSource source,SurfaceAssets surfaces,CarverAssets carvers,Path facts,StockStructureTemplates templates)throws IOException{
        var cohort=withoutStructures(center,name,seed,level,source,surfaces,carvers,facts,templates);
        if(!cohort.narrowFreshBodies||!cohort.biomes.stockBlockEligible()||!NativeStockBiomeSchedule.blockBounds(cohort.terrainPlan))
            return cohort;
        cohort.nativeBiomeSchedule=NativeStockBiomeSchedule.plan(center,cohort.terrainPlan,cohort.decorationPlan);
        cohort.nativeBiomeRelease=NativeStockBiomeSchedule.pureHaloRelease(cohort.nativeBiomeSchedule,cohort.terrainPlan);
        cohort.liveNativeBiomeSchedule=true;
        cohort.skipEmptyNativeMarkers();
        return cohort;
    }

    void streamRetainedDecorations(){
        if(retainedReads.isEmpty()||retainedStreaming||terrainNext!=0||!retainedChanges.isEmpty()||!readReady.isEmpty())
            throw new IllegalStateException("retained streaming requires the untouched read schedule");
        retainedStreaming=true;
    }
    StockWorldGeneration.RetainedDecorationSets takeRetainedDecorationCompletion(){
        var complete=retainedCompleted;retainedCompleted=null;return complete;
    }
    Optional<Map<ChunkPos,Column>> takeStreamedRetainedColumns(){
        if(!retainedStreaming||retainedCompleted!=null||!retainedChanges.isEmpty())return Optional.empty();
        return take(false,null).map(columns->{readReady.clear();return columns;});
    }

    /** The caller already holds these physical FULL inputs, outside the final
     * publication halo. A READ binds saved quarts before adjacent TERRAIN;
     * the same bounded terrain uses the saved blocks and pending BE rows. */
    boolean scheduleRetainedWholes(){
        if(saved.isEmpty()||saved.size()>terrainPlan.size()-outputPositions.size()||structureCheck!=null||!biomes.stockBlockEligible()||!NativeStockBiomeSchedule.blockBounds(terrainPlan))return false;
        var selected=new HashMap<ChunkPos,RetainedStockWhole>();
        for(var entry:saved.entrySet()){
            if(outputPositions.contains(entry.getKey())||!terrainPlan.contains(entry.getKey()))return false;
            var whole=RetainedStockWhole.read(entry.getValue(),level);
            if(whole==null)return false;
            selected.put(entry.getKey(),whole);
        }
        NativeStockBiomeSchedule.RetainedPlan plan;
        try{plan=NativeStockBiomeSchedule.retainedPlan(center,terrainPlan,decorationPlan,selected.keySet());}
        catch(UnsupportedOperationException otherCut){return false;}
        retainedReads=Map.copyOf(selected);retainedPlan=plan;nativeBiomeSchedule=plan.jobs();
        nativeBiomeRelease=NativeStockBiomeSchedule.pureHaloRelease(plan.jobs(),List.copyOf(plan.terrain()));
        liveNativeBiomeSchedule=true;nativeUnstructuredFullOrder=true;
        // Only actual native mutable work counts. A FULL can complete its
        // own decoration and prune its predecessors without running either.
        skipEmptyNativeMarkers();
        return true;
    }
    Map<ChunkPos,StockWorldGeneration.RetainedUse> retainedUses(){return retainedPlan==null?Map.of():retainedPlan.uses();}
    private int expectedTerrain(){return retainedPlan==null?terrainPlan.size():retainedPlan.terrain().size();}
    private int expectedDecorations(){return retainedPlan==null?decorationPlan.size():retainedPlan.decorate().size();}

    /** The ordinary canonical all-fresh structured cohort already
     * owns its geometry and mutable dependency cut. Schedule the existing
     * independent STARTS or actual overlapping ring waits; edge/unsupported
     * cuts preserve the original owner. */
    static FreshStockDecoration scheduledWithStructures(ChunkPos center,String name,long seed,NoiseTerrain.Level level,
            ClimateBiomeSource source,SurfaceAssets surfaces,CarverAssets carvers,Path facts,
            StructureAssets assets,JigsawPools pools,StockStructureTemplates templates)throws IOException{
        var cohort=withStructures(center,name,seed,level,source,surfaces,carvers,facts,assets,pools,templates);
        if(!cohort.narrowFreshBodies||!cohort.biomes.stockBlockEligible()||!NativeStockBiomeSchedule.blockBounds(cohort.terrainPlan))
            return cohort;
        var plan=NativeStockBiomeSchedule.plan(center,cohort.terrainPlan,cohort.decorationPlan);
        var starts=NativeStockBiomeSchedule.startBlocks(plan);
        if(!NativeStockBiomeSchedule.startBlockBounds(starts))return cohort;
        if(cohort.structureCheck.independentColdStartBlocks(starts))cohort.structureCheck.beginScheduledStarts(starts);
        else{
            var rings=cohort.structureCheck.prepareStockRingStages();
            if(rings==null)return cohort;
            var ordered=NativeStockBiomeSchedule.plan(center,cohort.terrainPlan,cohort.decorationPlan,rings);
            // Only the actual overlapping cut extends the proven owner;
            // previously declined non-overlap/edge cuts keep generic behavior.
            long count=ordered.stream().filter(j->j.kind()==NativeStockBiomeSchedule.Kind.RING).count();
            if(count==0||count>=rings.count())return cohort;
            if(!Set.copyOf(starts).equals(Set.copyOf(NativeStockBiomeSchedule.startBlocks(ordered))))
                throw new IllegalStateException("ring waits changed admitted STARTS closure");
            cohort.structureCheck.beginScheduledStarts(NativeStockBiomeSchedule.startBlocks(ordered),rings);
            cohort.scheduledRings=rings;plan=ordered;
        }
        cohort.nativeBiomeSchedule=plan;
        cohort.nativeBiomeRelease=NativeStockBiomeSchedule.pureHaloRelease(plan,cohort.terrainPlan);
        cohort.liveNativeBiomeSchedule=true;cohort.liveNativeStarts=true;
        cohort.skipEmptyNativeMarkers();
        return cohort;
    }

    /** Direct ordinary/reference and scheduled factory only. The saved
     * neighbor/replay overload explicitly retains historical serialization. */
    FreshStockDecoration ordinaryUnstructuredFullOrder(boolean ordinary){
        nativeUnstructuredFullOrder=ordinary&&nativeCanonicalUnstructured;
        return this;
    }

    FreshStockDecoration ordinarySource(StockWorldGeneration source){
        if(ordinarySource!=null)throw new IllegalStateException("fresh source already bound");
        ordinarySource=Objects.requireNonNull(source);
        return this;
    }

    /** Ordinary worker binds only an already-admitted canonical fresh plan.
     * Generic, replay, retained, edge and direct callers have no lease. */
    public boolean admitSharedStockBiomes(FreshStockBiomeDependencies pool,java.util.concurrent.atomic.AtomicBoolean permit){
        if(ordinarySource==null||!liveNativeBiomeSchedule||nativeBiomeNext!=0||failed||taken||biomeLease!=null)return false;
        var blocks=nativeBiomeSchedule.stream().filter(j->j.kind()==NativeStockBiomeSchedule.Kind.BIOMES)
                .map(NativeStockBiomeSchedule.Job::pos).toList();
        biomeLease=pool.admit(ordinarySource,permit,blocks);
        return biomeLease!=null;
    }

    /** Suspend an already admitted consumer, not a worker or mutable pass.
     * An unissued producer withdrawal may release this exact reservation
     * for the original local route. No retry of a failed calculation. */
    public java.util.concurrent.CompletableFuture<?> waitSharedStockBiome(){
        if(biomeLease==null||biomeDirect||roomRings!=null&&roomRings.pending())return null;
        var job=nextNativeBiomeJob();
        if(job==null||job.kind()!=NativeStockBiomeSchedule.Kind.BIOMES)return null;
        for(;;){
            if(biomeClaim==null){
                biomeClaim=biomeLease.next(job.pos(),biomes.stockLeaf());
                if(biomeClaim==null){biomeDirect=true;return null;}
            }
            if(biomeClaim.producer())return null;
            var wait=biomeClaim.waiting();
            if(wait!=null)return wait;
            if(biomeClaim.receipt()!=null)return null;
            // The elected producer never issued this computation.
            biomeClaim=null;
        }
    }

    /** Only after the worker future is terminal; withdrawal revokes the
     * frontier lease immediately but does not touch a running local cursor. */
    public void finishSharedStockBiomes(){
        biomeLease=null;biomeClaim=null;biomeDirect=false;
    }

    private boolean makeSharedBiomeBlock(ChunkPos block){
        var claim=biomeClaim;
        if(claim==null){
            NativeStockBiomeSchedule.fillBlock(biomes,level,quarts,block);
            biomeDirect=false;
            return true;
        }
        biomeClaim=null;
        if(!claim.producer()){
            var result=claim.receipt();
            if(result==null)throw new IllegalStateException("withdrawn biome claim reached worker");
            var rows=result.replay(biomes);
            NativeStockBiomeSchedule.installBlock(level,quarts,block,rows);
            claim.used();
            return true;
        }
        if(!claim.start())return false;
        try{
            var before=biomes.stockLeaf();
            var rows=NativeStockBiomeSchedule.makeBlock(biomes,level,block);
            var receipt=new FreshStockBiomeDependencies.Receipt(before,biomes.stockLeaf(),rows);
            NativeStockBiomeSchedule.installBlock(level,quarts,block,rows);
            claim.made(receipt);
            return true;
        }catch(RuntimeException|Error failure){claim.failed(failure);throw failure;}
    }

    /** Only the already scheduled partial stronghold searches. The full
     * ring-list route, foreign and retained cohorts never enter this owner. */
    public boolean admitSharedStockRings(FreshStockRingDependencies pool,java.util.concurrent.atomic.AtomicBoolean permit){
        if(ordinarySource==null||!liveNativeStarts||scheduledRings==null||!scheduledRings.shareable()
                ||nativeBiomeNext!=0||failed||taken||ringLease!=null)return false;
        var requests=nativeBiomeSchedule.stream().filter(j->j.kind()==NativeStockBiomeSchedule.Kind.RING)
                .map(j->scheduledRings.request(j.ringIndex())).toList();
        if(requests.isEmpty())return false;
        ringLease=pool.admit(ordinarySource,permit,requests);
        return ringLease!=null;
    }
    public java.util.concurrent.CompletableFuture<?> waitSharedStockRing(){
        if(ringLease==null||ringDirect)return null;
        var job=nextNativeBiomeJob();
        if(job==null||job.kind()!=NativeStockBiomeSchedule.Kind.RING)return null;
        for(;;){
            if(ringClaim==null){
                ringClaim=ringLease.next(scheduledRings.request(job.ringIndex()),scheduledRings.leaf());
                if(ringClaim==null){ringDirect=true;return null;}
            }
            if(ringClaim.producer())return null;
            var wait=ringClaim.waiting();
            if(wait!=null)return wait;
            if(ringClaim.receipt()!=null)return null;
            // Unissued producer withdrew; re-elect only this existing job.
            ringClaim=null;
        }
    }
    public void finishSharedStockRings(){ringLease=null;ringClaim=null;ringDirect=false;}
    private boolean makeSharedRing(int index){
        var claim=ringClaim;ringClaim=null;
        if(claim==null){scheduledRings.advance(index);ringDirect=false;return true;}
        if(!claim.producer()){
            var receipt=claim.receipt();
            if(receipt==null)throw new IllegalStateException("withdrawn ring claim reached worker");
            scheduledRings.useReceipt(index,receipt);claim.used();return true;
        }
        if(!claim.start())return false;
        try{
            var receipt=scheduledRings.makeReceipt(index);
            claim.made(receipt);return true;
        }catch(RuntimeException|Error failure){claim.failed(failure);throw failure;}
    }

    private void skipEmptyNativeMarkers(){
        if(!liveNativeBiomeSchedule)return;
        while(nativeBiomeNext<nativeBiomeSchedule.size()){
            var k=nativeBiomeSchedule.get(nativeBiomeNext).kind();
            if(k!=NativeStockBiomeSchedule.Kind.FINISH&&(k!=NativeStockBiomeSchedule.Kind.STARTS||liveNativeStarts))break;
            // Only absent structure work is a marker; actual FINISH is performed
            // by the existing caller after take. Never time empty markers.
            nativeBiomeNext++;
        }
    }

    private void nativeBiomeStepDone(){
        if(liveNativeBiomeSchedule){
            var release=nativeBiomeRelease.get(nativeBiomeNext);
            if(release!=null)for(var p:release)if(quarts.remove(p)==null)
                throw new IllegalStateException("native pure biome halo released before creation");
        }
        nativeBiomeNext++;
        skipEmptyNativeMarkers();
    }

    List<NativeStockBiomeSchedule.Job> nativeBiomeOrder(){
        return nativeBiomeSchedule==null?List.of():nativeBiomeSchedule;
    }
    NativeStockBiomeSchedule.Job nextNativeBiomeJob(){
        return nativeBiomeSchedule==null||failed||taken||nativeBiomeNext>=nativeBiomeSchedule.size()
                ?null:nativeBiomeSchedule.get(nativeBiomeNext);
    }
    int nativeBiomeBlocks(){return nativeBiomeBlocks;}
    int nativeStartBlocks(){return nativeStartBlocks;}
    ChunkPos scheduledRingResult(int index){
        if(scheduledRings==null)throw new IllegalStateException("no scheduled ring owner");
        return scheduledRings.resolved(index);
    }
    List<List<StructureStarts.Start>> scheduledStartRows(ChunkPos block){
        if(!liveNativeStarts)throw new IllegalStateException("not structured scheduled owner");
        return structureCheck.scheduledStartRows(block);
    }
    int retainedNativeBiomeRows(){return nativeBiomeSchedule==null?0:quarts.size();}

    int stockBiomeBlockSteps(){return stockBiomeJobs==null?0:stockBiomeJobs.blocksDone();}
    int stagedBiomeBlocks(){return stagedBiomeBlocks;}
    int stagedBiomeScalars(){return stagedBiomeScalars;}
    List<StockBiomeDemandOwner.Job> stockBiomeHistory(){return stockBiomeJobs==null?List.of():stockBiomeJobs.history();}

    /** Next real local request in the old Z-major nine-neighbor order.
     * Already retained rows never become jobs; no later decoration is
     * inspected and no outside column is requested. */
    private ChunkPos nextStagedBiomeDemand(){
        if(!stageStockBiomeJobs||failed||taken||terrainNext<terrainPlan.size()||decorationNext>=decorationPlan.size())return null;
        return stockBiomeJobs.nextMissing(FeatureDependencyPlan.window(decorationPlan.get(decorationNext),1));
    }

    /** Comparison lane: independently owned scratch for the ordinary fresh dependency closure.
     * Cold cohort timings do not justify switching the public default. */
    static FreshStockDecoration withOwnedDensityScratch(ChunkPos center,String name,long seed,NoiseTerrain.Level level,
            ClimateBiomeSource source,SurfaceAssets surfaces,CarverAssets carvers,Path facts,StockStructureTemplates templates)throws IOException {
        return new FreshStockDecoration(center,name,seed,level,source,surfaces,carvers,FeatureFacts.open(facts),
                null,templates,List.of(),List.of(center),null,Map.of(),false,null,false,new NoiseTerrain.FillScratch());
    }

    /** Same ordinary structure-free dependency closure, with a locally
     * retained stock CPU CornerFaces owner. No buffer-reuse change. */
    static FreshStockDecoration withOwnedCornerFaces(ChunkPos center,String name,long seed,NoiseTerrain.Level level,
            ClimateBiomeSource source,SurfaceAssets surfaces,CarverAssets carvers,Path facts,StockStructureTemplates templates,StockCornerFaces faces)throws IOException {
        return new FreshStockDecoration(center,name,seed,level,source,surfaces,carvers,FeatureFacts.open(facts),
                null,templates,List.of(),List.of(center),null,Map.of(),false,null,false,NoiseTerrain.FillScratch.faces(faces));
    }

    /** Enable stock structure checks and decline the cohort if any required column has a structure. */
    public static FreshStockDecoration withStructuresIfAbsent(ChunkPos center,String settings,long seed,
            NoiseTerrain.Level level,ClimateBiomeSource source,SurfaceAssets surfaces,CarverAssets carvers,
            Path featureFacts,StructureAssets structures,JigsawPools pools) throws IOException {
        var check=FreshWorldTerrain.withStructures(settings,seed,level,source,surfaces,carvers,structures,pools);
        return new FreshStockDecoration(center,settings,seed,level,source,surfaces,carvers,FeatureFacts.open(featureFacts),check,null);
    }

    /** Place supported stock jigsaw templates before each step's features. */
    public static FreshStockDecoration withStructures(ChunkPos center,String settings,long seed,
            NoiseTerrain.Level level,ClimateBiomeSource source,SurfaceAssets surfaces,CarverAssets carvers,
            Path featureFacts,StructureAssets structures,JigsawPools pools,StockStructureTemplates templates) throws IOException {
        var world=FreshWorldTerrain.withStructures(settings,seed,level,source,surfaces,carvers,structures,pools);
        return new FreshStockDecoration(center,settings,seed,level,source,surfaces,carvers,FeatureFacts.open(featureFacts),
                world,Objects.requireNonNull(templates));
    }

    static FreshStockDecoration open(ChunkPos center,String name,long seed,NoiseTerrain.Level level,
            ClimateBiomeSource source,SurfaceAssets surfaces,CarverAssets carvers,Path facts,
            StockWorldGeneration.Structures structures,boolean placeStructures,Collection<ChunkNbtDocument> documents) throws IOException {
        var world=placeStructures?FreshWorldTerrain.withStructures(name,seed,level,source,surfaces,carvers,
                structures.assets(),structures.pools()):null;
        return new FreshStockDecoration(center,name,seed,level,source,surfaces,carvers,FeatureFacts.open(facts),
                world,structures==null?null:structures.templates(),documents);
    }

    /** The actual stock starts/ref engine plus all physical source slots in
     * the native 8-chunk reference window must prove empty influence. This
     * adds no structure placement or authority to acquire missing columns. */
    static FreshStockDecoration zeroStructureRetrogen(ChunkPos center,String name,long seed,NoiseTerrain.Level level,
            ClimateBiomeSource source,SurfaceAssets surfaces,CarverAssets carvers,Path facts,
            StockWorldGeneration.Structures assets,Collection<ChunkNbtDocument> documents)throws IOException{
        var proof=proveZeroStructureRetrogen(center,name,seed,level,source,surfaces,carvers,assets,documents,false);
        return new FreshStockDecoration(center,name,seed,level,source,surfaces,carvers,FeatureFacts.open(facts),
                null,null,documents,List.of(center),null,Map.of(),false,proof);
    }

    // Terminal saved sources matter only for a direct already-decorated
    // light read. Active terrain keeps its original complete FULL proof.
    static FreshWorldTerrain.StructureProof proveZeroStructureRetrogen(ChunkPos center,String name,long seed,
            NoiseTerrain.Level level,ClimateBiomeSource source,SurfaceAssets surfaces,CarverAssets carvers,
            StockWorldGeneration.Structures assets,Collection<ChunkNbtDocument> documents,boolean lightOnly)throws IOException{
        var byPosition=new HashMap<ChunkPos,ChunkNbtDocument>();
        for(var doc:documents)if(byPosition.putIfAbsent(doc.position(),doc)!=null)
            throw new UnsupportedOperationException("duplicate structure proof source");
        var bounds=new SavedChunkFeed.Dimension(level.minY(),level.height()/16,true);
        if(lightOnly&&(byPosition.get(center)==null||!LegacyProtoCompletion.retainedLegacyLightingCenter(
                byPosition.get(center),bounds,LegacyProtoCompletion.initialStockSpawnEmpty(seed,center))))
            throw new UnsupportedOperationException("zero-structure light proof requires an already decorated center");
        int limit=30_000_000>>4;
        if(center.x()<-limit+8||center.x()>=limit-8||center.z()<-limit+8||center.z()>=limit-8)
            throw new UnsupportedOperationException("structure proof crosses world boundary");
        boolean explicitEmptyWindow=true;
        for(int z=center.z()-8;z<=center.z()+8;z++)for(int x=center.x()-8;x<=center.x()+8;x++){
            var pos=new ChunkPos(x,z);var doc=byPosition.get(pos);
            if(doc==null||!new calcite.wire.NbtCodec.IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1)
                    .equals(doc.tag().children().get("DataVersion"))
                    ||!(doc.tag().children().get("structures") instanceof CompoundTag tags)||!LegacyProtoCompletion.emptyStructures(tags)
                    ||(pos.equals(center)?!LegacyProtoCompletion.zeroStructureRetrogenSource(doc,level.minY(),level.height()/16)
                        :!SavedTerrainColumns.full(doc)&&(!lightOnly||!LegacyProtoCompletion.structuredFields(tags)
                            ||!LegacyProtoCompletion.retainedLightingDependency(doc,bounds))))
                throw new UnsupportedOperationException("structure proof needs an empty physical 17x17 slot at "+pos);
            explicitEmptyWindow&=LegacyProtoCompletion.structuredFields(tags);
        }
        // First retain the existing zero-fresh proof. An actual canonical
        // old preterrain input with explicitly empty saved start maps can
        // also follow native retro_starts + in_fresh_order. This is not
        // permission to discard a new wholly-below-zero fresh start.
        var actual=FreshWorldTerrain.withStructures(name,seed,level,source,surfaces,carvers,assets.assets(),assets.pools());
        var proof=actual.structureProof(center);
        if(!LegacyProtoCompletion.emptyStructures(proof.structures())||proof.adapted()){
            var old=byPosition.get(center);
            boolean pastSpawnPreTerrain=LegacyProtoCompletion.strictLegacyBorderInput(old,level.minY(),level.height()/16)
                    ||LegacyProtoCompletion.guardedPreTerrainInput(old,level.minY(),level.height()/16)
                    &&!LegacyProtoCompletion.parkedNeedsSpawnProof(old);
            if(!explicitEmptyWindow||!pastSpawnPreTerrain)
                throw new UnsupportedOperationException("retrogen has nonzero fresh structure influence without explicit old start receipt");
            proof=actual.emptyRetainedRetrogenProof(center).orElseThrow(()->
                    new UnsupportedOperationException("retrogen has nonzero fresh structure influence: native below-zero start requires placement"));
        }
        return proof;
    }

    static FreshStockDecoration positiveGapRetrogen(ChunkPos center,String name,long seed,NoiseTerrain.Level level,
            ClimateBiomeSource source,SurfaceAssets surfaces,CarverAssets carvers,Path facts,FreshWorldTerrain world,
            FreshWorldTerrain.StructureProof proof,Collection<ChunkNbtDocument> documents)throws IOException{
        return new FreshStockDecoration(center,name,seed,level,source,surfaces,carvers,FeatureFacts.open(facts),
                world,null,documents,List.of(center),null,Map.of(),false,proof);
    }

    /** Whether the existing active cut includes an ordinary finalized
     * FULL candidate. Other indexed old sources do not select this mode. */
    static boolean hasFinalizedPlainInput(ChunkPos center,Collection<ChunkNbtDocument> documents){
        var required=FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(center,1));
        return documents.stream().anyMatch(doc->!doc.position().equals(center)&&required.contains(doc.position())
                &&LegacyProtoCompletion.finalizedFullWithoutNoise(doc));
    }

    /** Explicit current structure-disabled source receipt. This is never
     * selected by the legacy generic resume/fresh fallback. */
    static FreshStockDecoration finalizedPlainRetrogen(ChunkPos center,String name,long seed,NoiseTerrain.Level level,
            ClimateBiomeSource source,SurfaceAssets surfaces,CarverAssets carvers,Path facts,
            Collection<ChunkNbtDocument> documents,boolean strictLegacyBorder)throws IOException{
        return new FreshStockDecoration(center,name,seed,level,source,surfaces,carvers,FeatureFacts.open(facts),
                null,null,documents,List.of(center),null,Map.of(),strictLegacyBorder,null,true,null);
    }

    static FreshStockDecoration strictLegacyBorder(ChunkPos center,String name,long seed,NoiseTerrain.Level level,
            ClimateBiomeSource source,SurfaceAssets surfaces,CarverAssets carvers,Path facts,Collection<ChunkNbtDocument> documents)throws IOException{
        return new FreshStockDecoration(center,name,seed,level,source,surfaces,carvers,FeatureFacts.open(facts),
                null,null,documents,List.of(center),null,Map.of(),true);
    }

    private FreshStockDecoration(ChunkPos center,String name,long seed,NoiseTerrain.Level level,
            ClimateBiomeSource source,SurfaceAssets surfaces,CarverAssets carvers,FeatureFacts facts,
            FreshWorldTerrain structureCheck,StockStructureTemplates templates) {
        this(center,name,seed,level,source,surfaces,carvers,facts,structureCheck,templates,List.of());
    }

    /** The detached checker may request a single shared closure for an adjacent
     * pair. A positive stock structure requires exact per-position terrain
     * proofs and independent mutable feature ownership. This path is detached. */
    static Optional<FreshStockDecoration> sharedPair(List<ChunkPos> centers,String name,long seed,NoiseTerrain.Level level,
            ClimateBiomeSource source,SurfaceAssets surfaces,CarverAssets carvers,Path facts,
            StockWorldGeneration.Structures assets,boolean structures)throws IOException{
        if(centers.size()!=2)throw new IllegalArgumentException("expected two centers");
        var a=centers.getFirst();var b=centers.getLast();
        if(Math.abs((long)a.x()-b.x())+Math.abs((long)a.z()-b.z())!=1)return Optional.empty();
        return sharedCenters(centers,name,seed,level,source,surfaces,carvers,facts,assets,structures);
    }

    static Optional<FreshStockDecoration> sharedSquare(List<ChunkPos> centers,String name,long seed,NoiseTerrain.Level level,
            ClimateBiomeSource source,SurfaceAssets surfaces,CarverAssets carvers,Path facts,
            StockWorldGeneration.Structures assets,boolean structures)throws IOException{
        if(!FeatureDependencyPlan.compactSquare(centers))return Optional.empty();
        return sharedCenters(centers,name,seed,level,source,surfaces,carvers,facts,assets,structures);
    }

    private static Optional<FreshStockDecoration> sharedCenters(List<ChunkPos> centers,String name,long seed,NoiseTerrain.Level level,
            ClimateBiomeSource source,SurfaceAssets surfaces,CarverAssets carvers,Path facts,
            StockWorldGeneration.Structures assets,boolean structures)throws IOException{
        var a=centers.getFirst();
        var check=structures?FreshWorldTerrain.withStructures(name,seed,level,source,surfaces,carvers,assets.assets(),assets.pools()):null;
        var required=FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(centers,1));
        int limit=30_000_000>>4;
        for(var pos:required)if(pos.x() < -limit+8 || pos.x() >= limit-8 || pos.z() < -limit+8 || pos.z() >= limit-8)
            return Optional.empty();
        boolean positive=false;
        if(check!=null)for(var pos:required.stream().sorted(Comparator.comparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z)).toList())
            if(check.hasStructureInfluence(pos)){positive=true;break;}
        if(positive&&(assets==null||assets.templates()==null))return Optional.empty();
        return Optional.of(new FreshStockDecoration(a,name,seed,level,source,surfaces,carvers,FeatureFacts.open(facts),
                check,assets==null?null:assets.templates(),List.of(),centers,
                new SharedBasis(List.copyOf(centers),source,carvers,assets,structures,positive),Map.of()));
    }

    private FreshStockDecoration(ChunkPos center,String name,long seed,NoiseTerrain.Level level,
            ClimateBiomeSource source,SurfaceAssets surfaces,CarverAssets carvers,FeatureFacts facts,
            FreshWorldTerrain structureCheck,StockStructureTemplates templates,Collection<ChunkNbtDocument> documents) {
        this(center,name,seed,level,source,surfaces,carvers,facts,structureCheck,templates,documents,List.of(center),null,Map.of());
    }

    private FreshStockDecoration(ChunkPos center,String name,long seed,NoiseTerrain.Level level,
            ClimateBiomeSource source,SurfaceAssets surfaces,CarverAssets carvers,FeatureFacts facts,
            FreshWorldTerrain structureCheck,StockStructureTemplates templates,Collection<ChunkNbtDocument> documents,
            List<ChunkPos> centers,SharedBasis sharedBasis,Map<ChunkPos,BaseSnapshot> suppliedBases) {
        this(center,name,seed,level,source,surfaces,carvers,facts,structureCheck,templates,documents,centers,sharedBasis,suppliedBases,false);
    }

    private FreshStockDecoration(ChunkPos center,String name,long seed,NoiseTerrain.Level level,
            ClimateBiomeSource source,SurfaceAssets surfaces,CarverAssets carvers,FeatureFacts facts,
            FreshWorldTerrain structureCheck,StockStructureTemplates templates,Collection<ChunkNbtDocument> documents,
            List<ChunkPos> centers,SharedBasis sharedBasis,Map<ChunkPos,BaseSnapshot> suppliedBases,boolean strictLegacyBorder) {
        this(center,name,seed,level,source,surfaces,carvers,facts,structureCheck,templates,documents,centers,sharedBasis,suppliedBases,
                strictLegacyBorder,null);
    }

    private FreshStockDecoration(ChunkPos center,String name,long seed,NoiseTerrain.Level level,
            ClimateBiomeSource source,SurfaceAssets surfaces,CarverAssets carvers,FeatureFacts facts,
            FreshWorldTerrain structureCheck,StockStructureTemplates templates,Collection<ChunkNbtDocument> documents,
            List<ChunkPos> centers,SharedBasis sharedBasis,Map<ChunkPos,BaseSnapshot> suppliedBases,boolean strictLegacyBorder,
            FreshWorldTerrain.StructureProof structureReceipt) {
        this(center,name,seed,level,source,surfaces,carvers,facts,structureCheck,templates,documents,centers,sharedBasis,suppliedBases,
                strictLegacyBorder,structureReceipt,false,null);
    }

    private FreshStockDecoration(ChunkPos center,String name,long seed,NoiseTerrain.Level level,
            ClimateBiomeSource source,SurfaceAssets surfaces,CarverAssets carvers,FeatureFacts facts,
            FreshWorldTerrain structureCheck,StockStructureTemplates templates,Collection<ChunkNbtDocument> documents,
            List<ChunkPos> centers,SharedBasis sharedBasis,Map<ChunkPos,BaseSnapshot> suppliedBases,boolean strictLegacyBorder,
            FreshWorldTerrain.StructureProof structureReceipt,boolean finalizedPlainRetrogen,NoiseTerrain.FillScratch scratch) {
        this.center=Objects.requireNonNull(center);
        sharedFresh=centers.size()>1;
        sharedBases=sharedFresh?new HashMap<>():Map.of();
        this.sharedBasis=sharedBasis;this.suppliedBases=suppliedBases;
        if(!suppliedBases.isEmpty()&&(sharedFresh||!documents.isEmpty()))
            throw new IllegalArgumentException("immutable fresh bases cannot carry saved or shared mutable jobs");
        if(sharedFresh&&!documents.isEmpty())throw new IllegalArgumentException("fresh shared closure cannot carry saved inputs");
        var output=new java.util.LinkedHashSet<ChunkPos>();
        for(var at:centers)output.addAll(FeatureDependencyPlan.window(at,1));
        outputPositions=List.copyOf(output);
        var byPosition=new HashMap<ChunkPos,ChunkNbtDocument>();
        for(var document:documents) if(byPosition.putIfAbsent(document.position(),document)!=null)
            throw new IllegalArgumentException("duplicate saved generation neighbor");
        saved=Map.copyOf(byPosition);
        var centerInput=saved.get(center);
        positiveGap=structureReceipt!=null&&structureReceipt.activeGap();
        savedTerrain=centerInput!=null&&(LegacyProtoCompletion.savedPrefix(centerInput,level.minY(),level.height()/16)
                ||positiveGap&&LegacyProtoCompletion.structuredGapTerrainSource(centerInput,level.minY(),level.height()/16));
        boolean guardedPreTerrain=centerInput!=null&&(LegacyProtoCompletion.guardedPreTerrainInput(centerInput,level.minY(),level.height()/16)
                ||positiveGap&&LegacyProtoCompletion.structuredGapPreTerrainSource(centerInput,level.minY(),level.height()/16));
        boolean reachedTerrain=savedTerrain&&LegacyProtoCompletion.reachedLegacyTerrain(centerInput,level.minY(),level.height()/16);
        boolean reachedOrdinary=savedTerrain&&LegacyProtoCompletion.ordinaryDecoratedDependency(centerInput,level.minY(),level.height()/16);
        if(strictLegacyBorder&&(centerInput==null||structureCheck!=null||!name.equals("minecraft:overworld")
                ||!LegacyProtoCompletion.strictLegacyBorderInput(centerInput,level.minY(),level.height()/16)))
            throw new UnsupportedOperationException("strict legacy border requires its complete stock saved source");
        if(positiveGap&&(centerInput==null||structureCheck==null||templates!=null||!name.equals("minecraft:overworld")
                ||!LegacyProtoCompletion.structuredGapSource(centerInput,level.minY(),level.height()/16)
                ||!structureReceipt.structures().equals(centerInput.tag().children().get("structures"))
                ||!structureCheck.acceptsStructureProof(center,structureReceipt)))
            throw new UnsupportedOperationException("wrong positive village gap retrogen receipt");
        if(!positiveGap&&structureReceipt!=null&&(centerInput==null||structureCheck!=null||!name.equals("minecraft:overworld")
                ||!LegacyProtoCompletion.zeroStructureRetrogenSource(centerInput,level.minY(),level.height()/16)
                ||structureReceipt.seed()!=seed||!name.equals(structureReceipt.noise())||!level.equals(structureReceipt.level())
                ||structureReceipt.source()!=source||!center.equals(structureReceipt.position())
                ||!LegacyProtoCompletion.emptyStructures(structureReceipt.structures())||structureReceipt.adapted()))
            throw new UnsupportedOperationException("wrong zero-structure retrogen receipt");
        if(finalizedPlainRetrogen&&(centerInput==null||structureReceipt!=null||structureCheck!=null||templates!=null||sharedFresh
                ||!name.equals("minecraft:overworld")||!LegacyProtoCompletion.activeEmptyStructureTerrainSource(centerInput,level.minY(),level.height()/16)))
            throw new UnsupportedOperationException("wrong finalized plain retrogen receipt");
        strictFullHalo=structureReceipt!=null||strictLegacyBorder||finalizedPlainRetrogen||reachedTerrain||reachedOrdinary
                ||guardedPreTerrain&&LegacyProtoCompletion.preFeaturesTargetRetrogen(centerInput);
        boolean reached=reachedTerrain||reachedOrdinary||savedTerrain&&LegacyProtoCompletion.reachedLegacyDecoration(centerInput,level.minY(),level.height()/16);
        if(reached&&structureCheck!=null)throw new UnsupportedOperationException("marker-free legacy terrain/decoration needs unstructured stock generation");
        if(savedTerrain&&(LegacyProtoCompletion.parkedNeedsSpawnProof(centerInput)||reached)
                &&(!name.equals("minecraft:overworld")||!LegacyProtoCompletion.initialStockSpawnEmpty(seed,center)))
            throw new UnsupportedOperationException("parked retrogen still requires an initial-mob generation step");
        savedRetroDecorated=savedTerrain&&decoratedStatus(centerInput);
        blendRegion=new LegacyTerrainBlender.Region(saved.values(),level);
        this.seed=seed;
        this.level=Objects.requireNonNull(level);
        this.surfaces=Objects.requireNonNull(surfaces);
        this.facts=facts;
        this.structureCheck=structureCheck;
        this.templates=templates;
        settings=surfaces.readSettings(name);
        boolean stockLevel=switch(settings.name()){
            case "minecraft:overworld","minecraft:amplified","minecraft:large_biomes","minecraft:caves","minecraft:floating_islands" -> level.minY()==-64&&level.height()==384;
            case "minecraft:nether","minecraft:end" -> level.minY()==0&&level.height()==256;
            default -> false;
        };
        narrowFreshBodies=stockLevel&&saved.isEmpty()&&!sharedFresh&&!positiveGap&&!strictFullHalo&&suppliedBases.isEmpty()
                &&scratch==null&&source.stockDecorationScheduleEligible();
        boolean canonicalFresh=narrowFreshBodies&&settings.name().equals("minecraft:overworld")
                &&source.stockNearestSource(settings.name());
        nativeStructuredFullOrder=canonicalFresh&&structureCheck!=null&&templates!=null;
        nativeCanonicalUnstructured=canonicalFresh&&structureCheck==null;
        var router=new ClimateRouter(name,seed);
        biomes=Objects.requireNonNull(source).resolver(router);
        terrain=new CarverTerrain(surfaces,Objects.requireNonNull(carvers),name,seed,source,null,null,scratch);
        decorator=new StockDecorator(facts,source,router,new CarverProviders.Bounds(settings.minY(),settings.height(),settings.sea()),templates);
        // Finish the center and its eight neighbors so the caller can initialize fresh light.
        decorationPlan=FeatureDependencyPlan.passes(centers,1);
        var required=FeatureDependencyPlan.terrainFor(decorationPlan);
        // The native center still owns exactly its independent 17x17
        // start/ref proof. Read-only actual FULL bodies have no transient
        // noise_biomes. Existing legacy two-palette inputs and terminal
        // dependencies retain their original owners.
        var structuredFull=new java.util.HashSet<ChunkPos>();
        boolean activeZero=structureReceipt!=null&&!positiveGap
                &&LegacyProtoCompletion.activeEmptyStructureTerrainSource(centerInput,level.minY(),level.height()/16);
        if(positiveGap||activeZero||finalizedPlainRetrogen){
            var bounds=new SavedChunkFeed.Dimension(level.minY(),level.height()/16,true);
            for(var pos:required)if(!pos.equals(center)){
                var doc=saved.get(pos);
                boolean outer=Math.abs((long)pos.x()-center.x())>8||Math.abs((long)pos.z()-center.z())>8;
                boolean finalized=LegacyProtoCompletion.finalizedFullWithoutNoise(doc);
                if(!finalized&&!finalizedPlainRetrogen&&!(positiveGap&&outer))continue;
                if(!finalized||!LegacyProtoCompletion.ordinaryStructuredFullDependency(doc,bounds)
                        ||(activeZero||finalizedPlainRetrogen)&&!LegacyProtoCompletion.emptyStructures(doc.tag().children().get("structures")))
                    throw new UnsupportedOperationException((positiveGap?"village gap":activeZero?"zero-structure retrogen":"finalized plain retrogen")
                            +" needs a complete "+(outer?"outer ":"")+"physical FULL dependency at "+pos);
                structuredFull.add(pos);
            }
        }
        ordinaryFullInputs=Set.copyOf(structuredFull);
        for(var pos:required){
            var doc=saved.get(pos);
            if(doc!=null&&LegacyProtoCompletion.preTerrainStage(doc)
                    &&doc.tag().children().get("retrogen") instanceof CompoundTag marker
                    &&marker.children().get("has_below_zero_retrogen") instanceof calcite.wire.NbtCodec.ByteTag flag&&flag.value()!=0
                    &&(LegacyProtoCompletion.parkedNeedsSpawnProof(doc)||!LegacyProtoCompletion.supported(doc))
                    &&(!pos.equals(center)||!guardedPreTerrain||structureCheck!=null&&!positiveGap||!name.equals("minecraft:overworld")
                    ||LegacyProtoCompletion.parkedNeedsSpawnProof(doc)&&!LegacyProtoCompletion.initialStockSpawnEmpty(seed,center)))
                throw new UnsupportedOperationException("pre-terrain retrogen still requires its stock initial-mob generation proof or admitted source");
        }
        if(!suppliedBases.isEmpty()&&!suppliedBases.keySet().containsAll(required))
            throw new IllegalArgumentException("incomplete immutable terrain base receipt");
        if(guardedPreTerrain||strictFullHalo)for(var pos:required)if(!pos.equals(center)){
            var doc=saved.get(pos);
            if(doc==null||!SavedTerrainColumns.full(doc)
                    ||!positiveGap&&!LegacyProtoCompletion.emptyStructures(doc.tag().children().get("structures"))
                    ||doc.tag().children().get("block_entities")!=null
                    &&!(doc.tag().children().get("block_entities") instanceof calcite.wire.NbtCodec.ListTag list&&list.elements().isEmpty()))
                throw new UnsupportedOperationException("guarded retrogen needs a plain FULL dependency at "+pos);
        }
        var writable=new java.util.HashSet<ChunkPos>();
        if(!savedTerrain&&!saved.containsKey(center)&&structureCheck==null) {
            var bounds=new SavedChunkFeed.Dimension(level.minY(),level.height()/16,false);
            for(var pos:required){
                var doc=saved.get(pos);
                if(doc!=null&&LegacyProtoCompletion.lateWritable(doc,bounds)
                        &&(!doc.tag().children().containsKey("retrogen")||name.equals("minecraft:overworld")
                            &&Math.abs((long)pos.x()-center.x())<=1&&Math.abs((long)pos.z()-center.z())<=1))
                    writable.add(pos);
            }
        }
        lateInputs=java.util.Set.copyOf(writable);
        var retained=new java.util.HashSet<ChunkPos>();
        if(savedTerrain){
            // Native carries the starts/references of the existing terrain, not new ones.
            // The current Java resume owner has no saved-structure placement handoff. Accept
            // this path only if the detached region contains no such metadata and the
            // generator's stock starts/references confirm there is no placement for center.
            if(!positiveGap&&structureCheck!=null&&saved.values().stream().anyMatch(doc->
                    !LegacyProtoCompletion.emptyStructures(doc.tag().children().get("structures"))))
                throw new UnsupportedOperationException("saved terrain has structure metadata requiring placement handoff");
            for(var pos:required)if(!pos.equals(center)){
                var doc=saved.get(pos);
                if(doc==null||!SavedTerrainColumns.full(doc)){
                    // Native SAVED_DECORATED needs only its saved terrain, not
                    // another feature job. Keep this dependency read-only since
                    // the current saved center is also already decorated. The neighbor's
                    // own initial-mob step may still be due (e.g. LIGHT target): this
                    // receipt gives no authority to advance or publish that neighbor.
                    if(doc==null||!savedRetroDecorated||!name.equals("minecraft:overworld")
                            ||!decoratedStatus(doc)||!(LegacyProtoCompletion.parkedRetrogen(doc,level.minY(),level.height()/16)
                            ||structureCheck==null&&(LegacyProtoCompletion.reachedLegacyDecoration(doc,level.minY(),level.height()/16)
                            ||LegacyProtoCompletion.ordinaryDecoratedDependency(doc,level.minY(),level.height()/16))))
                        throw new UnsupportedOperationException("saved terrain needs FULL dependency at "+pos);
                    retained.add(pos);
                }
                var be=doc.tag().children().get("block_entities");
                if(be!=null&&!(be instanceof calcite.wire.NbtCodec.ListTag list&&list.elements().isEmpty()))
                    throw new UnsupportedOperationException("saved terrain needs an imposter block-entity handoff at "+pos);
            }
        }
        retainedDecoratedInputs=Set.copyOf(retained);
        int limit=30_000_000>>4;
        for(var pos:required) if(pos.x() < -limit+1 || pos.x() >= limit-1 || pos.z() < -limit+1 || pos.z() >= limit-1)
            throw new IllegalArgumentException("feature cohort crosses the world boundary");
        if(structureCheck!=null) for(var pos:required)
            if(pos.x() < -limit+8 || pos.x() >= limit-8 || pos.z() < -limit+8 || pos.z() >= limit-8)
                throw new IllegalArgumentException("structure neighborhood crosses the world boundary");
        if(!positiveGap&&savedTerrain&&structureCheck!=null&&structureCheck.hasStructureInfluence(center))
            throw new UnsupportedOperationException("saved terrain needs a structure placement handoff");
        var ordered=new ArrayList<>(required);
        ordered.sort(Comparator.comparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z));
        terrainPlan=List.copyOf(ordered);
    }

    private static boolean decoratedStatus(ChunkNbtDocument doc){
        return doc.status().map(s->s.replace("minecraft:",""))
                .filter(s->s.equals("features")||s.equals("initialize_light")).isPresent();
    }

    private boolean placesStructures() {
        return structureCheck!=null&&templates!=null&&!savedTerrain;
    }

    @Override public ChunkPos nextDecoration(){
        if(nativeBiomeSchedule!=null){
            var job=nextNativeBiomeJob();
            return job!=null&&job.kind()==NativeStockBiomeSchedule.Kind.DECORATE?job.pos():null;
        }
        if(failed||taken||terrainNext<terrainPlan.size()||decorationNext>=decorationPlan.size()||nextStagedBiomeDemand()!=null)return null;
        var pos=decorationPlan.get(decorationNext);
        var prior=saved.get(pos);
        return alreadyDecorated(pos,prior)?null:pos;
    }

    private boolean alreadyDecorated(ChunkPos pos,ChunkNbtDocument prior){
        return prior!=null&&(SavedTerrainColumns.full(prior)||lateInputs.contains(pos)||retainedDecoratedInputs.contains(pos)
                ||savedRetroDecorated&&center.equals(pos));
    }

    /** Split only the actual fresh stock ring owner before its first terrain job.
     * No other generator, legacy completion or comparison lane is changed. */
    public void stageCpuRings(){
        if(!narrowFreshBodies||!placesStructures())return;
        // Ring overlap already has the exact existing partial search jobs in
        // its native order. Never eagerly drain the unrelated full list.
        if(scheduledRings!=null){
            if(failed||taken||nativeBiomeNext!=0||scheduledRingRoomStaged)
                throw new IllegalStateException("ring stages require an untouched cohort");
            scheduledRingRoomStaged=true;
            return;
        }
        if(failed||taken||terrainNext!=0||decorationNext!=0||roomRings!=null)
            throw new IllegalStateException("ring stages require an untouched cohort");
        roomRings=structureCheck.prepareStockRingStages();
    }

    /** Read by the owning worker only; a retained pass is still a real cursor step. */
    public boolean hasPendingStage(){
        if(nativeBiomeSchedule!=null)return nextNativeBiomeJob()!=null;
        return !failed&&!taken&&(terrainNext<terrainPlan.size()||decorationNext<decorationPlan.size());
    }

    /** Execute one job. A failed job permanently closes this cohort because it may have written blocks. */
    public boolean advance() {
        if(failed||taken) return false;
        if(retainedCompleted!=null)throw new IllegalStateException("unhanded retained decoration completion");
        try {
            if(roomRings!=null&&roomRings.pending()){roomRings.advance();return true;}
            var nativeJob=nextNativeBiomeJob();
            if(nativeBiomeSchedule!=null){
                if(nativeJob==null)return false;
                switch(nativeJob.kind()){
                    case RING -> {
                        if(scheduledRings==null)throw new IllegalStateException("ring escaped its owner");
                        if(!makeSharedRing(nativeJob.ringIndex()))return false;
                        nativeBiomeStepDone();
                        return true;
                    }
                    case STARTS -> {
                        if(liveNativeStarts){
                            structureCheck.advanceScheduledStarts(nativeJob.pos());
                            nativeStartBlocks++;
                            nativeBiomeStepDone();
                        }else nativeBiomeNext++;
                        return true;
                    }
                    case FINISH -> { // final readiness, never actual publication
                        nativeBiomeNext++;
                        return true;
                    }
                    case BIOMES -> {
                        if(!makeSharedBiomeBlock(nativeJob.pos()))return false;
                        nativeBiomeBlocks++;
                        nativeBiomeStepDone();
                        return true;
                    }
                    case READ -> {
                        var whole=retainedReads.get(nativeJob.pos());
                        if(whole==null||readReady.putIfAbsent(nativeJob.pos(),SavedTerrainColumns.quarts(whole.doc,level))!=null)
                            throw new IllegalStateException("invalid retained read");
                        nativeBiomeStepDone();return true;
                    }
                    case PEEK -> throw new IllegalStateException("mathematical peek escaped planning");
                    default -> {}
                }
            }
            if(nativeJob!=null?nativeJob.kind()==NativeStockBiomeSchedule.Kind.TERRAIN:terrainNext<terrainPlan.size()) {
                var pos=nativeJob==null?terrainPlan.get(terrainNext):nativeJob.pos();
                if(nativeJob!=null){
                    // Before the first surface lookup, every native 3x3
                    // input table must already have been handed over.
                    for(var near:FeatureDependencyPlan.window(pos,1))quart(near);
                }
                if(!positiveGap&&structureCheck!=null&&templates==null&&structureCheck.hasStructureInfluence(pos))
                    throw new UnsupportedOperationException("structure placement is required at "+pos);
                var document=saved.get(pos);
                requireSupportedSaved(document);
                NoiseTerrain.Chunk base;
                FreshWorldTerrain.StructureProof structureProof=null;
                if(!suppliedBases.isEmpty()){
                    var admitted=Objects.requireNonNull(suppliedBases.get(pos));
                    if(admitted.structureProof()!=null){
                        if(structureCheck==null||!structureCheck.acceptsStructureProof(pos,admitted.structureProof()))
                            throw new UnsupportedOperationException("shared structure terrain proof changed at "+pos);
                        verifiedStructureBases++;
                    }
                    base=admitted.terrain();
                }else if(savedTerrain||document!=null&&(SavedTerrainColumns.full(document)||lateInputs.contains(pos))) {
                    base=SavedTerrainColumns.terrain(document,level);
                } else if(saved.isEmpty()||!retainedReads.isEmpty()) {
                    if(sharedFresh&&sharedBasis.positiveStructures()){
                        var proven=structureCheck.provenTerrain(pos);base=proven.terrain();structureProof=proven.proof();
                        provedStructureBases++;if(structureProof.adapted())adaptedBases++;
                    }else if(placesStructures()) base=nativeJob==null?structureCheck.filteredTerrain(pos,null)
                            :structureCheck.decorationTerrain(pos,this::biome);
                    else if(nativeJob!=null)base=terrain.decorationChunk(pos.x(),pos.z(),level,null,this::biome);
                    else base=terrain.chunk(pos.x(),pos.z(),level);
                } else {
                    var old=neighbors(pos);
                    var filter=old.isEmpty()?null:LegacyCarvingFilter.fromDocuments(pos,old);
                    var blender=blender(pos);
                    var retro=retrogen(document)?ChunkRetrogen.read(document,level):null;
                    if(placesStructures()||positiveGap&&center.equals(pos)) base=structureCheck.filteredTerrain(pos,filter,blender,this::biome,retro);
                    else if(retro!=null) base=terrain.blendedRetrogen(pos.x(),pos.z(),level,retro,null,filter,blender,this::biome);
                    else base=terrain.blendedChunk(pos.x(),pos.z(),level,null,filter,blender,this::biome);
                }
                if(suppliedBases.isEmpty())generatedTerrain++;
                if(sharedFresh)sharedBases.put(pos,new BaseSnapshot(base,structureProof));
                var body=narrowFreshBodies&&(nativeJob==null||liveNativeBiomeSchedule)
                        &&(stockBiomeJobs==null||!stockBiomeJobs.hasBlocks())?FeatureRegion.Chunk.freshStock(base):new FeatureRegion.Chunk(base);
                if(retainedReads.containsKey(pos))retainedReads.get(pos).install(body);
                else if(ordinaryFullInputs.contains(pos))
                    body.restoreStructuredFullImposter(document);
                else if(savedTerrain)body.restoreSaved(document,!pos.equals(center));
                else if(strictFullHalo&&!pos.equals(center))body.restoreSaved(document,true);
                else if(lateInputs.contains(pos))body.restoreSaved(document,false);
                chunks.put(pos,body);
                terrainNext++;
                if(nativeJob!=null)nativeBiomeStepDone();
                return true;
            }
            if(nativeJob!=null?nativeJob.kind()==NativeStockBiomeSchedule.Kind.DECORATE:decorationNext<decorationPlan.size()) {
                // Native block work leaves neither a mutable region claim nor
                // a partially handed-over row. Preserve the old scalar edge
                // prefix before the next aligned job, one demand per turn.
                var demand=nextStagedBiomeDemand();
                if(demand!=null){
                    int before=stockBiomeBlockSteps();
                    quart(demand);
                    if(stockBiomeBlockSteps()!=before)stagedBiomeBlocks++;
                    else stagedBiomeScalars++;
                    return true;
                }
                // A known positive structure never enters the observational
                // union. Its mutable placement/feature cuts are independent.
                if(sharedFresh&&sharedBasis.positiveStructures())throw new FeatureRegion.SharedWriteRequired();
                var pos=nativeJob==null?decorationPlan.get(decorationNext):nativeJob.pos();
                var prior=saved.get(pos);
                if(alreadyDecorated(pos,prior)) {
                    decorationNext++;
                    return true;
                }
                var neighbors=FeatureDependencyPlan.window(pos,1);
                var local=neighbors.stream().map(chunks::get).toList();
                var region=FeatureRegion.withRetainedBiomes(pos.x(),pos.z(),facts,local,seed,this::biome,
                        surfaces,settings.sea(),settings.height(),settings.legacy()).withSkyLight(!settings.name().equals("minecraft:nether")
                                &&!settings.name().equals("minecraft:end"));
                // A past-features retrogen has already decorated its old terrain.
                // Vanilla's WorldGenRegion permits writes only from -64 to -1.
                if(retrogen(prior)&&!LegacyProtoCompletion.preFeaturesTargetRetrogen(prior))region.withBelowZeroWrites();
                if(strictFullHalo)region.withStrictImposterWrites();
                var gathered=retainedReads.isEmpty()?null:new ArrayList<StockWorldGeneration.RetainedSectionSet>();
                if(gathered!=null)region.collectRetainedSets(gathered);
                if(sharedFresh)region.withSharedReadOnly();
                var placement=placesStructures()?structureCheck.placement(pos,templates,facts,region,decorator.catalog()):null;
                var localQuarts=neighbors.stream().map(this::quart).toList();
                java.util.function.IntConsumer stepOwner=step->{if(placement!=null)placement.step(step);};
                if(saved.isEmpty()&&!sharedFresh&&!positiveGap&&!strictFullHalo)
                    decorator.decorateFresh(region,pos.x(),pos.z(),seed,localQuarts,stepOwner);
                else decorator.decorateRetained(region,pos.x(),pos.z(),seed,localQuarts,stepOwner);
                decorationNext++;
                if(nativeJob!=null)nativeBiomeStepDone();
                if(gathered!=null&&(retainedStreaming||!gathered.isEmpty())){
                    var done=new StockWorldGeneration.RetainedDecorationSets(pos,gathered);
                    // The actual completed DECORATE, not nextDecoration()
                    // or a terminal FINISH observation. Empty rows retain
                    // their place in the native worker completion order.
                    if(retainedStreaming)retainedCompleted=done;
                    else if(!gathered.isEmpty())retainedChanges.add(done);
                }
                return true;
            }
            return false;
        } catch(RuntimeException error) {
            failed=true;
            sharedWriteRefused=error instanceof FeatureRegion.SharedWriteRequired;
            throw error;
        }
    }

    int generatedTerrainSteps(){return generatedTerrain;}
    int provedStructureBases(){return provedStructureBases;}
    int adaptedBases(){return adaptedBases;}
    int verifiedStructureBases(){return verifiedStructureBases;}
    int requiredTerrainSteps(){return expectedTerrain();}

    /** A read-only union refuses known structures or an actual feature write.
     * Keep only immutable pre-decoration terrain and return independent normal owners.
     * No mutable union chunk, feature caches, marks or queues survive the fork. */
    List<FreshStockDecoration> forkAfterWrite(){
        if(!sharedFresh||!sharedWriteRefused||taken||sharedBasis==null
                ||terrainNext!=terrainPlan.size()||sharedBases.size()!=terrainPlan.size()
                ||sharedBasis.positiveStructures()&&sharedBases.values().stream().anyMatch(base->base.structureProof()==null))
            throw new IllegalStateException("no complete refused shared terrain receipt");
        var bases=Map.copyOf(sharedBases);
        chunks.clear();quarts.clear();sharedBases.clear();taken=true;
        var result=new ArrayList<FreshStockDecoration>();
        for(var pos:sharedBasis.centers()){
            var check=sharedBasis.structures()?FreshWorldTerrain.withStructures(settings.name(),seed,level,sharedBasis.source(),
                    surfaces,sharedBasis.carvers(),sharedBasis.assets().assets(),sharedBasis.assets().pools()):null;
            result.add(new FreshStockDecoration(pos,settings.name(),seed,level,sharedBasis.source(),surfaces,sharedBasis.carvers(),facts,
                    check,templates,List.of(),List.of(pos),null,bases));
        }
        return List.copyOf(result);
    }

    /** Obtain the center 3×3 once every dependency has decorated. */
    public Optional<Map<ChunkPos,Column>> take() {
        if(!retainedReads.isEmpty())return Optional.empty(); // never drop outstanding live section edits
        return take(false,null);
    }
    Optional<StockWorldGeneration.DetachedRetained> takeRetained(){
        if(retainedReads.size()!=1||retainedStreaming)return Optional.empty();
        return take(false,null).map(columns->{
            var source=retainedReads.values().iterator().next().doc;
            var result=new StockWorldGeneration.DetachedRetained(ordinarySource,source,columns,retainedChanges);
            retainedChanges.clear();readReady.clear();return result;
        });
    }
    /** Private managed cold PREGEN: return actual raw proto rows rather than the
     * final LevelChunk projection. No saved/foreign input or structure owner. */
    Optional<Map<ChunkPos,Column>> takeManagedPartWay(){return takeManaged(false);}
    /** D2648: one genuinely finished generated center, with its real FULL save
     * block-entity projection, while the eight surrounding proto rows remain raw. */
    Optional<Map<ChunkPos,Column>> takeManagedGeneratedFull(){return takeManaged(true);}
    private Optional<Map<ChunkPos,Column>> takeManaged(boolean finished){
        if(!saved.isEmpty()||placesStructures()||sharedFresh||positiveGap)throw new IllegalStateException("managed partial requires actual fresh structure-free owner");
        return take(true,finished?center:null);
    }
    private Optional<Map<ChunkPos,Column>> take(boolean managedPartWay,ChunkPos fullCenter) {
        if(failed||taken||terrainNext!=expectedTerrain()||decorationNext!=expectedDecorations()
                ||nativeBiomeSchedule!=null&&nativeBiomeNext!=nativeBiomeSchedule.size()) return Optional.empty();
        try {
            for(var chunk:chunks.values()) if(templates==null&&chunk.hasRealBlockEntities()
                    ||(sharedFresh||positiveGap)&&(!chunk.blockEntities.isEmpty()||!chunk.entities.isEmpty()||!chunk.savedPois().isEmpty())) {
                failed=true;
                return Optional.empty();
            }
            var changed=new ArrayList<StockWorldGeneration.LateDecoration>();
            for(var pos:lateInputs.stream().sorted(Comparator.comparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z)).toList())
                LateProtoDecoration.merge(saved.get(pos),chunks.get(pos)).ifPresent(changed::add);
            late=List.copyOf(changed);
            var result=new LinkedHashMap<ChunkPos,Column>();
            for(var pos:outputPositions) {
                var neighbors=new LinkedHashMap<ChunkPos,List<RuntimePalette>>();
                for(var near:FeatureDependencyPlan.window(pos,1)) neighbors.put(near,quart(near));
                var chunk=chunks.get(pos);
                var body=FeatureRegion.handoffPrepared(pos,chunk,seed,neighbors);
                var saved=placesStructures()?structureCheck.savedStructures(pos):EMPTY_STRUCTURES;
                var column=new Column(body.terrain(),body.ticks(),saved,managedPartWay&&!pos.equals(fullCenter)?FeatureRegion.partWayBlockEntityTags(chunk):FeatureRegion.blockEntityTags(chunk));
                if(!managedPartWay){
                    if(nativeStructuredFullOrder&&placesStructures())column=column.withNativeStructuredFullOrder();
                    else if(nativeUnstructuredFullOrder&&!placesStructures()){
                        var order=FeatureRegion.nativeDungeonFullOrder(chunk,column.blockEntities());
                        if(order!=null)column=column.withNativeUnstructuredFullOrder(order);
                    }
                }
                result.put(pos,column.withEntities(FeatureRegion.entityTags(pos,chunk))
                        .withPois(chunk.savedPois()));
            }
            taken=true;
            chunks.clear();
            quarts.clear();
            if(sharedFresh)sharedBases.clear();
            return Optional.of(Map.copyOf(result));
        } catch(RuntimeException error) {
            failed=true;
            throw error;
        }
    }

    @Override public List<StockWorldGeneration.LateDecoration> lateDecorations(){return late;}
    @Override public List<LegacyTerrainBlender.PackedReceipt> blended(){return taken?blendRegion.packedReceipts():List.of();}

    public List<ChunkPos> decorationOrder() {
        if(nativeBiomeSchedule!=null)return nativeBiomeSchedule.stream()
                .filter(j->j.kind()==NativeStockBiomeSchedule.Kind.DECORATE)
                .map(NativeStockBiomeSchedule.Job::pos).toList();
        return decorationPlan;
    }

    private List<ChunkNbtDocument> neighbors(ChunkPos pos) {
        if(saved.isEmpty()) return List.of();
        var out=new ArrayList<ChunkNbtDocument>();
        for(int dz=-7;dz<=7;dz++) for(int dx=-7;dx<=7;dx++) {
            var doc=saved.get(new ChunkPos(pos.x()+dx,pos.z()+dz));
            if(doc!=null) out.add(doc);
        }
        return List.copyOf(out);
    }

    private static final java.util.Set<String> RETRO_CAVES=java.util.Set.of(
            "minecraft:lush_caves","minecraft:dripstone_caves","minecraft:deep_dark",
            "minecraft:sulfur_caves","minecraft:ice_caves");

    List<RuntimePalette> quart(ChunkPos pos) {
        if(nativeBiomeSchedule!=null){
            if(!readReady.isEmpty()){var retained=readReady.get(pos);if(retained!=null)return retained;}
            var row=quarts.get(pos);
            if(row==null)throw new IllegalStateException("native biome input was not ready: "+pos);
            return row;
        }
        return stockBiomeJobs==null?scalarQuart(pos):stockBiomeJobs.request(pos,this::scalarQuart);
    }

    private List<RuntimePalette> scalarQuart(ChunkPos pos) {
        return quarts.computeIfAbsent(pos,p->{
            var doc=saved.get(p);
            requireSupportedSaved(doc);
            if(doc!=null&&(SavedTerrainColumns.full(doc)||savedTerrain&&p.equals(center)||lateInputs.contains(p)||retainedDecoratedInputs.contains(p)))return SavedTerrainColumns.quarts(doc,level);
            var blender=blender(p);
            // old_chunk_of has no entry for 5013 lost terrain without
            // blending. Native BIOMES uses the fresh (neighbor-blended) grid.
            boolean retro=retrogen(doc)&&!LegacyProtoCompletion.lostTerrainRetrogenInput(doc,level.minY(),level.height()/16);
            if(retro&&(!rerunsBiomes(doc)||doc.tag().children().get("blending_data") instanceof CompoundTag
                    &&Set.of("noise_biomes","biomes").contains(doc.status().orElse("").replace("minecraft:",""))))
                return SavedTerrainColumns.quarts(doc,level);
            if(blender.empty()&&!retro) return biomes.quartPalettes(p,level.minY(),level.height());
            var registry=VanillaWorldRegistries.v26_4_1().biomes();
            var oldQuarts=retro?SavedTerrainColumns.quarts(doc,level):null;
            var out=new ArrayList<RuntimePalette>();
            for(int section=0;section<level.height()/16;section++) {
                var palette=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,registry.size(),0);
                for(int x=0;x<4;x++) for(int y=0;y<4;y++) for(int z=0;z<4;z++) {
                    String biome=blender.biomeAtQuart((p.x()<<2)+x,(level.minY()>>2)+section*4+y,(p.z()<<2)+z,biomes);
                    int id=registry.decode(new StringTag(biome));
                    if(retro&&level.minY()<=0&&level.topExclusive()>0) {
                        int qy=(level.minY()>>2)+section*4+y;
                        if(qy>=0) id=oldQuarts.get(section).get(x,y,z);
                        else if(!RETRO_CAVES.contains(biome)) id=oldQuarts.get((-level.minY())>>4).get(x,0,z);
                    }
                    palette.set(x,y,z,id);
                }
                out.add(palette);
            }
            return List.copyOf(out);
        });
    }

    private LegacyTerrainBlender blender(ChunkPos pos) {
        return blendRegion.at(pos);
    }

    private static boolean retrogen(ChunkNbtDocument document) {
        if(document==null||!(document.tag().children().get("retrogen") instanceof CompoundTag retro)
                ||!(retro.children().get("has_below_zero_retrogen") instanceof calcite.wire.NbtCodec.ByteTag flag)
                ||flag.value()==0) return false;
        if(!(retro.children().get("target_status") instanceof StringTag target)) return false;
        String status=target.value().replace("minecraft:","");
        if(status.equals("spawn")||status.equals("full"))return true;
        // Pre-SPAWN targets still had features in their original chunk.
        // The constructor separately admits early pre-terrain inputs only with
        // the stock original-mob proof; the new decoration is below zero.
        return Set.of("biomes","terrain","features","initialize_light","light").contains(status)
                &&(LegacyProtoCompletion.preTerrainStage(document)||document.status().map(s->s.replace("minecraft:",""))
                .filter(s->Set.of("terrain","features","initialize_light").contains(s)).isPresent());
    }

    private static boolean rerunsBiomes(ChunkNbtDocument document) {
        var retro=(CompoundTag)document.tag().children().get("retrogen");
        if(!(retro.children().get("statuses_to_rerun") instanceof calcite.wire.NbtCodec.ListTag list)) return false;
        for(var status:list.elements()) if(status instanceof StringTag s && s.value().replace("minecraft:","").equals("biomes")) return true;
        return false;
    }

    private void requireSupportedSaved(ChunkNbtDocument document) {
        if(document==null||SavedTerrainColumns.full(document)||lateInputs.contains(document.position())||retainedDecoratedInputs.contains(document.position())
                ||savedTerrain&&center.equals(document.position()))return;
        String status=document.status().orElse("").replace("minecraft:","");
        // A parked retrogen must never enter the fresh negative-Y regeneration path.
        // Unsupported saved prefixes (including those outside the center) fail closed.
        if(!java.util.Set.of("empty","structure_starts","structure_references","biomes","noise_biomes").contains(status))
            throw new UnsupportedOperationException("saved terrain requires an unsupported generation status at "+document.position()+": "+status);
    }

    private String biome(int x,int y,int z) {
        var section=quart(new ChunkPos(x>>2,z>>2)).get((y-(level.minY()>>2))>>2);
        int id=section.get(x&3,y&3,z&3);
        return ((StringTag)VanillaWorldRegistries.v26_4_1().biomes().encode(id)).value();
    }
}
