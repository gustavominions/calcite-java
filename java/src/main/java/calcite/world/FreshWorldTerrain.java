package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.Tag;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Objects;

/** Fresh stock terrain through the carving stage. Each instance belongs to one generation worker. */
public final class FreshWorldTerrain {
    /** Terrain is unlit and undecorated. Structures contain starts and references for this column. */
    public record Column(ChunkPos position, NoiseTerrain.Chunk terrain, List<RuntimePalette> noiseBiomes,
                         CompoundTag structures) {
        public Column { noiseBiomes=List.copyOf(noiseBiomes); }
    }

    /** An ordinary unlit body and its structure metadata, ready for subsequent generation stages. */
    public record Assembled(TerrainHandoff.Unlit terrain, CompoundTag structures) {}

    private static final int WORLD_CHUNKS=30_000_000>>4;
    private final long seed;
    private final String noiseName;
    private final ClimateBiomeSource sourceDefinition;
    private final NoiseTerrain.Level level;
    private final ClimateBiomeSource.Resolver biomes;
    private final CarverTerrain terrain;
    private final StructureAssets assets;
    private final StructureStarts starts;
    private final boolean oldMineshaftGapOwner;
    private final boolean freshStructureOwner;

    /** Fresh terrain with structure generation explicitly disabled. */
    public static FreshWorldTerrain withoutStructures(String settings,long seed,NoiseTerrain.Level level,
                                                       ClimateBiomeSource source,SurfaceAssets surfaces,CarverAssets carvers) {
        return new FreshWorldTerrain(settings,seed,level,source,surfaces,carvers,null,null);
    }

    /** Use the complete verified stock jigsaw projection when structures are enabled. */
    public static FreshWorldTerrain withStructures(String settings,long seed,NoiseTerrain.Level level,
                                                    ClimateBiomeSource source,SurfaceAssets surfaces,CarverAssets carvers,
                                                    StructureAssets structures,JigsawPools pools) {
        Objects.requireNonNull(structures,"structure assets");
        if(!Objects.requireNonNull(pools,"jigsaw pools").completeStock())
            throw new IllegalArgumentException("fresh stock structures require the complete stock jigsaw projection");
        return new FreshWorldTerrain(settings,seed,level,source,surfaces,carvers,structures,pools);
    }

    private FreshWorldTerrain(String settings,long seed,NoiseTerrain.Level level,ClimateBiomeSource source,
                              SurfaceAssets surfaces,CarverAssets carvers,StructureAssets assets,JigsawPools pools) {
        this.seed=seed;
        this.noiseName=ClimateRouter.qualified(settings);
        this.level=Objects.requireNonNull(level,"level");
        this.sourceDefinition=Objects.requireNonNull(source,"biome source");
        Objects.requireNonNull(surfaces,"surface assets");
        terrain=new CarverTerrain(surfaces,Objects.requireNonNull(carvers,"carver assets"),settings,seed,source,null,null);
        biomes=source.resolver(new ClimateRouter(settings,seed));
        this.assets=assets;
        oldMineshaftGapOwner=false;
        freshStructureOwner=assets!=null;
        starts=assets==null?null:new StructureStarts(surfaces,assets,new StructurePlacements(assets,settings,seed,source),
                seed,settings,level,source,pools);
    }

    StructurePlacements.RingStages prepareStockRingStages(){
        return freshStructureOwner&&starts!=null?starts.prepareStockRingStages():null;
    }

    boolean independentColdStartBlocks(List<ChunkPos> blocks){
        return freshStructureOwner&&starts!=null&&starts.independentColdStartBlocks(blocks);
    }
    void beginScheduledStarts(List<ChunkPos> blocks){
        if(!independentColdStartBlocks(blocks))throw new IllegalStateException("requires independent fresh structure owner");
        starts.beginScheduledBlocks(blocks);
    }
    void beginScheduledStarts(List<ChunkPos> blocks,StructurePlacements.RingStages rings){
        if(!freshStructureOwner||starts==null)throw new IllegalStateException("requires fresh structured owner");
        starts.beginScheduledBlocks(blocks,rings);
    }
    void advanceScheduledStarts(ChunkPos block){starts.advanceScheduledBlock(block);}
    List<List<StructureStarts.Start>> scheduledStartRows(ChunkPos block){return starts.scheduledBlockRows(block);}

    /** Generate starts and references before applying their density contribution to the surface and carvers. */
    public Column generate(ChunkPos position) {
        requireBounds(position);
        var quarts=biomes.quartPalettes(position,level.minY(),level.height());
        return generate(position,quarts);
    }

    /** Explicit offline D2619 CPU reference through the ordinary stock
     * surface/carver pipeline. Does not change generation defaults. */
    public Column generateCpuReference(ChunkPos position) {
        requireBounds(position);
        return generate(position,biomes.quartPalettes(position,level.minY(),level.height()),true);
    }

    private Column generate(ChunkPos position,List<RuntimePalette> quarts) {
        return generate(position,quarts,false);
    }

    private Column generate(ChunkPos position,List<RuntimePalette> quarts,boolean reference) {
        return generate(position,quarts,reference,false);
    }

    /** Exact native bulk beardifier source for controlled fresh-stock
     * reference checks only. Ordinary generation remains scalar. */
    Column generateBulkBeardReference(ChunkPos position){
        requireBounds(position);
        if(!freshStructureOwner)throw new IllegalArgumentException("expected verified fresh stock structures");
        return generate(position,biomes.quartPalettes(position,level.minY(),level.height()),false,true);
    }

    private Column generate(ChunkPos position,List<RuntimePalette> quarts,boolean reference,boolean bulkBeardReference) {
        StructureReferences refs=starts==null?null:new StructureReferences(assets,starts,position.x(),position.z());
        var filled=terrain(position,refs,reference,bulkBeardReference);
        var structures=new LinkedHashMap<String,Tag>();
        structures.put("starts",starts==null?new CompoundTag(Map.of()):StructureStarts.keyedTags(starts.startsAt(position.x(),position.z())));
        structures.put("References",refs==null?new CompoundTag(Map.of()):refs.saved());
        return new Column(position,filled,quarts,new CompoundTag(structures));
    }

    NoiseTerrain.Chunk decorationTerrain(ChunkPos position,SurfaceTerrain.QuartLookup quartLookup) {
        requireBounds(position);
        var adjustment=starts==null?null:new StructureReferences(assets,starts,position.x(),position.z()).adjustment();
        NoiseTerrain.DensityAdjustment density=adjustment==null||adjustment.affected()==null?null:adjustment::value;
        if(quartLookup==null)return terrain.chunk(position.x(),position.z(),level,density);
        return terrain.decorationChunk(position.x(),position.z(),level,density,quartLookup);
    }

    /** One private worldgen owner over the actual retained old start view.
     * It retains the current seed/terrain/biome owner; only its start graph
     * changes. No placement caller receives the original fresh start map. */
    private FreshWorldTerrain(FreshWorldTerrain base,StructureStarts retained){
        this(base,retained,false);
    }
    private FreshWorldTerrain(FreshWorldTerrain base,StructureStarts retained,boolean oldMineshaftGapOwner){
        seed=base.seed;noiseName=base.noiseName;sourceDefinition=base.sourceDefinition;level=base.level;
        biomes=base.biomes;terrain=base.terrain;assets=base.assets;starts=retained;
        this.oldMineshaftGapOwner=oldMineshaftGapOwner;
        freshStructureOwner=false;
    }

    /** Detached checker terrain receipt: the exact starts/references and ordered
     * density inputs used to generate this position's immutable base. */
    enum GapKind { VILLAGE, MINESHAFT_NONE }
    record StructureProof(long seed,String noise,NoiseTerrain.Level level,ClimateBiomeSource source,ChunkPos position,
                          CompoundTag structures,StructureBeardifier.Input density,GapKind gapKind) {
        StructureProof(long seed,String noise,NoiseTerrain.Level level,ClimateBiomeSource source,ChunkPos position,
                       CompoundTag structures,StructureBeardifier.Input density){
            this(seed,noise,level,source,position,structures,density,null);
        }
        boolean adapted(){return density.adapted();}
        boolean activeGap(){
            if(gapKind==null||!terminalPositive())return false;
            var names=((CompoundTag)structures.children().get("References")).children().keySet();
            return gapKind==GapKind.VILLAGE?adapted()&&LegacyProtoCompletion.stockVillageGapReferences(names)
                    :!adapted()&&LegacyProtoCompletion.stockMineshaftGapReferences(names);
        }
        private StructureProof admitted(GapKind kind){return new StructureProof(seed,noise,level,source,position,structures,density,kind);}
        /** A terminal structure receipt can own saved starts and references
         * without any density adjustment (native adaptation NONE). */
        boolean terminalPositive(){return LegacyProtoCompletion.structuredFields(structures)
                &&!LegacyProtoCompletion.emptyStructures(structures);}
    }
    record ProvenBase(NoiseTerrain.Chunk terrain,StructureProof proof){}
    private record TerrainInputs(StructureBeardifier adjustment,StructureProof proof){}

    private TerrainInputs structureInputs(ChunkPos position){return structureInputs(position,starts);}

    private TerrainInputs structureInputs(ChunkPos position,StructureStarts owner){
        requireBounds(position);
        if(owner==null)throw new IllegalStateException("proof requires the actual stock structure owner");
        var refs=new StructureReferences(assets,owner,position.x(),position.z());
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("starts",StructureStarts.keyedTags(owner.startsAt(position.x(),position.z())));
        fields.put("References",refs.saved());
        var adjustment=refs.adjustment();
        return new TerrainInputs(adjustment,new StructureProof(seed,noiseName,level,sourceDefinition,position,new CompoundTag(fields),adjustment.input()));
    }

    StructureProof structureProof(ChunkPos position){return structureInputs(position).proof();}
    /** Effective native retrogen start/ref proof for an explicitly empty
     * saved center and all 288 FULL neighbors. The caller owns the entire
     * physical receipt; an actually qualifying below-zero fresh start is
     * a placement/source gap, never silently removed. */
    java.util.Optional<StructureProof> emptyRetainedRetrogenProof(ChunkPos center){
        requireBounds(center);
        if(starts==null)throw new IllegalStateException("proof requires the actual stock structure owner");
        if(starts.retrogenAddsBelowZeroStart(center))return java.util.Optional.empty();
        var proof=structureInputs(center,starts.retainedEmptyRetrogenWindow(center)).proof();
        if(proof.adapted()||!LegacyProtoCompletion.emptyStructures(proof.structures()))
            throw new IllegalStateException("retained empty start window produced influence");
        return java.util.Optional.of(proof);
    }

    /** Recompute the actual reference and density cut over the exact
     * saved counters and otherwise identical verified fresh start geometry. */
    StructureProof retainedStructureCountProof(ChunkPos center,Map<ChunkPos,CompoundTag> physicalStarts){
        requireBounds(center);
        if(starts==null)throw new IllegalStateException("proof requires the actual stock structure owner");
        var view=starts.retainedReferenceCountWindow(center,physicalStarts);
        return structureInputs(center,view).proof();
    }

    /** The native saved-start loader has proved these physical immutable
     * stock jigsaws, not a prediction of current generation. Build the
     * actual reference index and exact density receipt over that saved cut. */
    StructureProof retainedSavedJigsawProof(ChunkPos center,Map<ChunkPos,CompoundTag> physicalStarts,
                                        SavedTemplateGeometry geometry,StockStructureTemplates templates,FeatureFacts facts){
        return retainedSavedJigsawView(center,physicalStarts,geometry,templates,facts).proof();
    }

    record RetainedSavedJigsawView(FreshWorldTerrain world,StructureProof proof){}
    RetainedSavedJigsawView retainedSavedJigsawView(ChunkPos center,Map<ChunkPos,CompoundTag> physicalStarts,
                                        SavedTemplateGeometry geometry,StockStructureTemplates templates,FeatureFacts facts){
        return retainedSavedJigsawView(center,physicalStarts,geometry,templates,facts,false);
    }
    RetainedSavedJigsawView retainedSavedJigsawView(ChunkPos center,Map<ChunkPos,CompoundTag> physicalStarts,
                          SavedTemplateGeometry geometry,StockStructureTemplates templates,FeatureFacts facts,boolean allowTerminalTemplates){
        requireBounds(center);
        if(starts==null)throw new IllegalStateException("proof requires the actual stock structure owner");
        var retained=new FreshWorldTerrain(this,starts.retainedSavedJigsawWindow(center,physicalStarts,geometry,templates,facts,allowTerminalTemplates));
        return new RetainedSavedJigsawView(retained,retained.structureProof(center));
    }

    boolean freshRetrogenAddsBelowZeroStart(ChunkPos center){
        requireBounds(center);
        if(starts==null)throw new IllegalStateException("proof requires the actual stock structure owner");
        return starts.retrogenAddsBelowZeroStart(center);
    }

    /** The active NONE lane may load only one exact ordinary mineshaft
     * physical start. Terminal template/mixed loaders cannot grant it. */
    RetainedSavedJigsawView retainedMineshaftGapView(ChunkPos center,Map<ChunkPos,CompoundTag> physicalStarts,
                           SavedTemplateGeometry geometry,StockStructureTemplates templates,FeatureFacts facts){
        int positive=0;
        for(var stored:physicalStarts.values())if(!stored.children().isEmpty()){
            if(!stored.children().keySet().equals(Set.of("minecraft:mineshaft")))
                throw new UnsupportedOperationException("non-mineshaft physical start in active NONE gap");
            positive++;
        }
        if(positive!=1)throw new UnsupportedOperationException("active NONE gap requires one old mineshaft start");
        // The existing exact stock mineshaft loader is reached only after
        // narrowing every physical slot to its single allowed family.
        requireBounds(center);
        if(starts==null)throw new IllegalStateException("proof requires the actual stock structure owner");
        var retained=new FreshWorldTerrain(this,starts.retainedSavedJigsawWindow(center,physicalStarts,geometry,templates,facts,true),true);
        return new RetainedSavedJigsawView(retained,retained.structureProof(center));
    }

    StructureProof certifyActiveGap(ChunkPos position,StructureProof proof){
        if(!structureProof(position).equals(proof))throw new UnsupportedOperationException("wrong active structure gap source");
        if(proof.adapted()&&noPlacementVillageGap(position))return proof.admitted(GapKind.VILLAGE);
        if(oldMineshaftGapOwner&&!proof.adapted()&&LegacyProtoCompletion.initialStockSpawnEmpty(seed,position)&&noPlacementMineshaftGap(position))
            return proof.admitted(GapKind.MINESHAFT_NONE);
        throw new UnsupportedOperationException("structured village gap retrogen would require piece placement");
    }

    boolean acceptsStructureProof(ChunkPos position,StructureProof proof){
        if(proof==null||proof.seed()!=seed||!noiseName.equals(proof.noise())||!level.equals(proof.level())
                ||proof.source()!=sourceDefinition||!position.equals(proof.position()))return false;
        var raw=structureProof(position);
        if(proof.gapKind()==null)return proof.equals(raw);
        try{return proof.equals(certifyActiveGap(position,raw));}
        catch(UnsupportedOperationException denied){return false;}
    }
    ProvenBase provenTerrain(ChunkPos position){
        var inputs=structureInputs(position);var adjustment=inputs.adjustment();
        NoiseTerrain.DensityAdjustment density=adjustment.affected()==null?null:adjustment::value;
        return new ProvenBase(terrain.filteredChunk(position.x(),position.z(),level,density,null),inputs.proof());
    }

    NoiseTerrain.Chunk filteredTerrain(ChunkPos position,LegacyCarvingFilter filter) {
        requireBounds(position);
        var adjustment=starts==null?null:new StructureReferences(assets,starts,position.x(),position.z()).adjustment();
        NoiseTerrain.DensityAdjustment density=adjustment==null||adjustment.affected()==null?null:adjustment::value;
        return terrain.filteredChunk(position.x(),position.z(),level,density,filter);
    }

    NoiseTerrain.Chunk filteredTerrain(ChunkPos position,LegacyCarvingFilter filter,LegacyTerrainBlender blender,
            SurfaceTerrain.QuartLookup quartLookup,ChunkRetrogen retrogen) {
        requireBounds(position);
        var adjustment=starts==null?null:new StructureReferences(assets,starts,position.x(),position.z()).adjustment();
        NoiseTerrain.DensityAdjustment density=adjustment==null||adjustment.affected()==null?null:adjustment::value;
        if(retrogen!=null) return terrain.blendedRetrogen(position.x(),position.z(),level,retrogen,density,filter,blender,quartLookup);
        return terrain.blendedChunk(position.x(),position.z(),level,density,filter,blender,quartLookup);
    }

    private NoiseTerrain.Chunk terrain(ChunkPos position,StructureReferences refs,boolean reference,boolean bulkBeardReference) {
        var adjustment=refs==null?null:refs.adjustment();
        NoiseTerrain.DensityAdjustment beard=adjustment==null||adjustment.affected()==null?null:
                bulkBeardReference&&freshStructureOwner&&!reference?adjustment:adjustment::value;
        if(reference)return terrain.chunkWithCpuReference(position.x(),position.z(),level,beard);
        return terrain.chunk(position.x(),position.z(),level,beard);
    }

    /** Whether this column needs structure placement or terrain adaptation in a fresh cohort. */
    boolean hasStructureInfluence(ChunkPos position) {
        requireBounds(position);
        if(starts==null) return false;
        if(!starts.startsAt(position.x(),position.z()).isEmpty()) return true;
        return !new StructureReferences(assets,starts,position.x(),position.z()).saved().children().isEmpty();
    }

    StockStructurePlacement placement(ChunkPos position,StockStructureTemplates templates,FeatureFacts facts,FeatureRegion region) {
        return placement(position,templates,facts,region,null);
    }
    StockStructurePlacement placement(ChunkPos position,StockStructureTemplates templates,FeatureFacts facts,
                                      FeatureRegion region,StockFeatureCatalog catalog) {
        requireBounds(position);
        if(starts==null) throw new IllegalStateException("structure generation is disabled");
        return new StockStructurePlacement(assets,starts,templates,facts,region,position,seed,catalog);
    }

    StockStructurePlacement detachedPlacement(ChunkPos position,StockStructureTemplates templates,FeatureFacts facts,FeatureRegion region) {
        return detachedPlacement(position,templates,facts,region,null);
    }
    StockStructurePlacement detachedPlacement(ChunkPos position,StockStructureTemplates templates,FeatureFacts facts,
                                      FeatureRegion region,StockFeatureCatalog catalog) {
        requireBounds(position);
        if(starts==null) throw new IllegalStateException("structure generation is disabled");
        return new StockStructurePlacement(assets,starts.placementView(),templates,facts,region,position,seed,catalog);
    }

    /** Native placing.calx skips every jigsaw piece outside the center's
     * writable X/Z area. For an old ordinary stock village gap, all pieces are
     * above zero and after_place has no village hook. No placement, entity
     * or mutable structure state can result from that step, even though
     * nearby rigid boxes/junctions still supply the real density adapter. */
    boolean noPlacementVillageGap(ChunkPos pos){
        requireBounds(pos);
        if(starts==null||!starts.startsAt(pos.x(),pos.z()).isEmpty())return false;
        var refs=new StructureReferences(assets,starts,pos.x(),pos.z());
        var names=refs.saved().children().keySet();
        if(!LegacyProtoCompletion.stockVillageGapReferences(names))return false;
        String village=names.iterator().next();
        if(!"minecraft:jigsaw".equals(assets.definition(village).get("type")))return false;
        var found=refs.startsFor(village,starts);
        if(found.isEmpty())return false;
        int x=pos.x()<<4,z=pos.z()<<4;
        for(var start:found){
            if(start.pieces().isEmpty())return false;
            for(var piece:start.pieces()){
                var box=piece.box();
                if(!piece.id().equals("minecraft:jigsaw")||box.minY()<0
                        ||box.maxX()>=x&&box.minX()<=x+15&&box.maxZ()>=z&&box.minZ()<=z+15)return false;
            }
        }
        return true;
    }

    /** Native placing.calx checks each piece against the writable chunk;
     * mineshaft has no after_place hook. In this deliberately narrower
     * ordinary NONE lane no old piece even intersects X/Z at any height. */
    private boolean noPlacementMineshaftGap(ChunkPos pos){
        requireBounds(pos);
        if(starts==null||!starts.startsAt(pos.x(),pos.z()).isEmpty())return false;
        var refs=new StructureReferences(assets,starts,pos.x(),pos.z());
        if(!LegacyProtoCompletion.stockMineshaftGapReferences(refs.saved().children().keySet())
                ||refs.adjustment().input().adapted())return false;
        var mine=assets.definition("minecraft:mineshaft");
        if(!"minecraft:mineshaft".equals(mine.get("type"))||!"normal".equals(mine.get("mineshaft_type")))return false;
        var found=refs.startsFor("minecraft:mineshaft",starts);
        if(found.size()!=1||found.getFirst().pieces().isEmpty())return false;
        int x=pos.x()<<4,z=pos.z()<<4;
        for(var piece:found.getFirst().pieces()){
            if(!Set.of("minecraft:msroom","minecraft:mscorridor","minecraft:mscrossing","minecraft:msstairs").contains(piece.id())
                    ||StructureReferences.touches(piece.box(),x,z,0))return false;
        }
        return true;
    }

    /** The native reference window consults starts owned by each physical slot. */
    CompoundTag savedStarts(ChunkPos position) {
        requireBounds(position);
        if(starts==null)throw new IllegalStateException("structure generation is disabled");
        return StructureStarts.keyedTags(starts.startsAt(position.x(),position.z()));
    }

    CompoundTag savedStructures(ChunkPos position) {
        requireBounds(position);
        if(starts==null) throw new IllegalStateException("structure generation is disabled");
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("starts",StructureStarts.keyedTags(starts.startsAt(position.x(),position.z())));
        fields.put("References",new StructureReferences(assets,starts,position.x(),position.z()).saved());
        return new CompoundTag(fields);
    }

    /** Resolve the nine noise-biome columns required for the block-biome Voronoi handoff. */
    public Map<ChunkPos,List<RuntimePalette>> quartNeighborhood(ChunkPos center) {
        requireBounds(center);
        var result=new LinkedHashMap<ChunkPos,List<RuntimePalette>>();
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
            var pos=new ChunkPos(center.x()+dx,center.z()+dz);
            result.put(pos,biomes.quartPalettes(pos,level.minY(),level.height()));
        }
        return Map.copyOf(result);
    }

    /** Materialize one unlit column, retaining the generated structure metadata separately. */
    public Assembled assemble(ChunkPos center) {
        var neighborhood=quartNeighborhood(center);
        var column=generate(center,neighborhood.get(center));
        return new Assembled(TerrainHandoff.assemble(center,column.terrain(),seed,neighborhood),column.structures());
    }

    private static void requireBounds(ChunkPos pos) {
        Objects.requireNonNull(pos,"position");
        if(pos.x() < -WORLD_CHUNKS+8 || pos.x() >= WORLD_CHUNKS-8
                || pos.z() < -WORLD_CHUNKS+8 || pos.z() >= WORLD_CHUNKS-8)
            throw new IllegalArgumentException("fresh terrain requires an in-bounds structure neighborhood");
    }
}
