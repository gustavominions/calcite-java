package calcite.world;

import calcite.runtime.TicketedStockChunks;
import calcite.wire.NbtCodec.*;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Selects a pinned generator from the saved world-generation settings. */
public final class StockWorldGeneration implements TicketedStockChunks.Generate {
    public interface Cohort {
        /** Center whose 3x3 feature inputs the next advance mutates; terrain and read-only steps return null. */
        default ChunkPos nextDecoration(){return null;}
        boolean advance();
        Optional<Map<ChunkPos,FreshStockDecoration.Column>> take();
        /** Detached replacement of already saved feature-stage borders, after take(). */
        default List<LateDecoration> lateDecorations(){return List.of();}
        /** Old FULL metadata already calculated by this actual native-shaped cohort. */
        default List<LegacyTerrainBlender.PackedReceipt> blended(){return List.of();}
    }

    /** The actual stock generator issues this only after its marked
     * neighbor was decorated by the fresh center. No generic delta can
     * stand in for this source-specific authority. */
    public static final class MarkedLateReceipt {
        private final StockWorldGeneration owner;
        private final ChunkPos center;
        private final ChunkNbtDocument before,after;
        private MarkedLateReceipt(StockWorldGeneration owner,ChunkPos center,ChunkNbtDocument before,ChunkNbtDocument after){
            this.owner=owner;this.center=center;this.before=before;this.after=after;
        }
        boolean matches(ChunkPos center,LateDecoration delta,String dimension,CompoundTag settings)throws IOException{
            return this.center.equals(center)&&owner.guardedPreTerrainOwner()&&owner.dimension.equals(dimension)
                    &&owner.settings.equals(settings)&&java.util.Arrays.equals(before.bytes(),delta.before().bytes())
                    &&java.util.Arrays.equals(after.bytes(),delta.after().bytes());
        }
    }
    public record LateDecoration(ChunkNbtDocument before,ChunkNbtDocument after,MarkedLateReceipt marked) {
        public LateDecoration(ChunkNbtDocument before,ChunkNbtDocument after){this(before,after,null);}
        public LateDecoration {
            Objects.requireNonNull(before);Objects.requireNonNull(after);
            if(!before.position().equals(after.position())||!before.status().equals(after.status()))
                throw new IllegalArgumentException("late decoration moved its slot or stage");
        }
    }

    /** Optional stock assets required when the save enables noise-world structures. */
    public record Structures(StructureAssets assets,JigsawPools pools,StockStructureTemplates templates) {
        public Structures {
            Objects.requireNonNull(assets); Objects.requireNonNull(pools); Objects.requireNonNull(templates);
            assets.bindSavedCampCatalog(pools);
        }
    }

    private enum Kind { NOISE, FLAT, DEBUG }
    private final CompoundTag settings;
    private final String dimension, noise, dimensionType;
    private final long seed;
    private final NoiseTerrain.Level level;
    private final boolean sky, structures;
    private final Kind kind;
    private final ClimateBiomeSource source;
    private final FlatWorldSettings flat;
    private final FreshFlatDecoration.LayerPhase flatLayerPhase;
    private final UniformFlatGround ground;
    private final SurfaceAssets surfaces;
    private final CarverAssets carvers;
    private final Path facts;
    private final Structures structureAssets;

    /** Read the unwrapped data compound from world_gen_settings.dat. */
    public static StockWorldGeneration open(CompoundTag settings,String dimension,SurfaceAssets surfaces,
            CarverAssets carvers,Path featureFacts,Structures structures) throws IOException {
        try { return new StockWorldGeneration(settings,dimension,surfaces,carvers,featureFacts,structures,null); }
        catch(FlatSettingsCodec.InvalidFlatSettings invalid) {
            throw new IOException("unsupported stock generation settings for "+dimension+": "+invalid.getMessage(),invalid);
        } catch(IllegalArgumentException|NullPointerException invalid) {
            throw new IOException("unsupported stock generation settings for "+dimension,invalid);
        }
    }

    /** Use the bounds resolved from the world's dimension-type registry. */
    public static StockWorldGeneration open(CompoundTag settings,String dimension,SurfaceAssets surfaces,
            CarverAssets carvers,Path featureFacts,Structures structures,SavedChunkFeed.Dimension bounds) throws IOException {
        try { return new StockWorldGeneration(settings,dimension,surfaces,carvers,featureFacts,structures,bounds); }
        catch(FlatSettingsCodec.InvalidFlatSettings invalid) {
            throw new IOException("unsupported stock generation settings for "+dimension+": "+invalid.getMessage(),invalid);
        } catch(IllegalArgumentException|NullPointerException invalid) {
            throw new IOException("unsupported stock generation settings for "+dimension,invalid);
        }
    }

    private StockWorldGeneration(CompoundTag settings,String dimension,SurfaceAssets surfaces,
            CarverAssets carvers,Path facts,Structures structureAssets,SavedChunkFeed.Dimension resolved) {
        this.settings=Objects.requireNonNull(settings);
        this.dimension=ClimateRouter.qualified(dimension);
        this.surfaces=Objects.requireNonNull(surfaces); this.carvers=carvers;
        this.facts=Objects.requireNonNull(facts); this.structureAssets=structureAssets;
        var data=settings.children();
        seed=longValue(data.get("seed"));
        structures=flag(data.getOrDefault("generate_structures",data.get("generate_features")),true);
        var dimensions=compound(data.get("dimensions"));
        var stem=compound(dimensions.children().get(this.dimension));
        String type=string(stem.children().get("type"));dimensionType=type;
        var bounds=resolved==null?switch(type) {
            case "minecraft:overworld","minecraft:overworld_caves" -> new NoiseTerrain.Level(-64,384);
            case "minecraft:the_nether","minecraft:the_end" -> new NoiseTerrain.Level(0,256);
            default -> throw new IllegalArgumentException("unsupported dimension type "+type);
        }:new NoiseTerrain.Level(resolved.minY(),resolved.sections()*16);
        level=bounds;
        sky=resolved==null?!type.equals("minecraft:the_nether"):resolved.hasSky();
        var generator=compound(stem.children().get("generator")).children();
        switch(string(generator.get("type"))) {
            case "minecraft:noise" -> {
                kind=Kind.NOISE;
                noise=string(generator.get("settings"));
                surfaces.readSettings(noise);
                source=ClimateBiomeSource.read(tree(generator.get("biome_source")));
                flat=null;
                Objects.requireNonNull(carvers,"noise carvers");
                if(structures&&structureAssets==null) throw new IllegalArgumentException("stock noise structures require assets");
            }
            case "minecraft:flat" -> {
                kind=Kind.FLAT; noise=null; source=null;
                flat=FlatWorldSettings.readSaved(generator.get("settings"));
                if(structures&&structureAssets==null)throw new IllegalArgumentException("stock flat structures require assets");
            }
            case "minecraft:debug" -> { kind=Kind.DEBUG; noise=null; source=null; flat=null; }
            default -> throw new IllegalArgumentException("unsupported generator type");
        }
        ground=kind==Kind.FLAT && this.dimension.equals("minecraft:overworld") && type.equals("minecraft:overworld")
                && sky && level.minY()==-64 && level.height()==384 && !flat.varies(structures)
                && UniformFlatGround.supports(flat) ? new UniformFlatGround(flat,level) : null;
        // This phase is selected only for the proved ordinary stock snow/village cut.
        // Do not admit any new flat settings, retained data, structure or feature owner.
        flatLayerPhase=kind==Kind.FLAT && this.dimension.equals("minecraft:overworld") && type.equals("minecraft:overworld")
                && sky && level.minY()==-64 && level.height()==384 && structures && flat.stockInitialSnowLayerPhase()
                && Set.copyOf(flat.structureSets(structureAssets.assets().sets().stream().map(StructurePlacements.Entry::name).toList(),
                        structureAssets.assets()::setTag)).equals(Set.of("minecraft:villages"))?new FreshFlatDecoration.LayerPhase():null;
    }

    public CompoundTag settings() { return settings; }
    public String dimension() { return dimension; }
    public long seed() { return seed; }
    public String dimensionType(){return dimensionType;}
    public boolean slimeChunk(ChunkPos at){return WorldgenRandom.slimeChunk(seed,at.x(),at.z());}
    public NoiseTerrain.Level level() { return level; }
    public boolean sky() { return sky; }
    /** Actual configured generator sea level, not the root dimension's preset. */
    public int seaLevel(){return switch(kind){case NOISE->surfaces.readSettings(noise).sea();case FLAT->-63;case DEBUG->63;};}
    /** Same pinned state-fact asset as this actual generation owner. */
    public StockFluidFacts stockFluidFacts()throws IOException{return StockFluidFacts.open(facts);}
    /** Immutable configured flat layer/height source, never a terrain handle.
     * Available only after the actual installed body still matches the
     * existing native-shaped dry flat template and holder lifetime. */
    public static final class FlatSpawnOrigin {
        private final int minY,maxY,surface;
        private final int[] layers;
        FlatSpawnOrigin(int minY,int maxY,int surface,int[] layers){
            this.minY=minY;this.maxY=maxY;this.surface=surface;this.layers=layers.clone();
        }
        public int minY(){return minY;}
        public int maxY(){return maxY;}
        public int surface(){return surface;}
        public int state(int y){int i=y-minY;return i<0||i>=layers.length?0:layers[i];}
    }
    public FlatSpawnOrigin flatSpawnOrigin(WorldChunk chunk){
        return ground==null?null:ground.spawnOrigin(chunk);
    }
    /** Native flat_uniform_heights[MOTION_BLOCKING] and flat_single_biome,
     * valid only for this actual installed, unchanged dry body. */
    public record FlatPrecipitation(int top,int biome){}
    public FlatPrecipitation flatPrecipitation(WorldChunk chunk){
        return ground==null?null:ground.precipitation(chunk);
    }
    public boolean matchesDryFlatGround(WorldChunk chunk){return ground!=null&&ground.matchesDryBlocks(chunk);}
    public boolean ownsUniformFlatLight(){return ground!=null;}
    public WorldLighting.HorizontalRows uniformFlatLightRows(){return ground==null?null:ground.lightRows();}
    /** First exact regional animal lane: stock noise Overworld, modern region RNG, no ceiling. */
    public boolean stockInitialFarmGeneration() {
        return kind==Kind.NOISE&&sky&&"minecraft:overworld".equals(dimensionType)&&!surfaces.readSettings(noise).legacy();
    }

    /** Detached, generation-source-only answer. Missing and searched-with-no-match
     * remain distinct; no live command, provider or chunk admission is involved. */
    public record NearestBiome(boolean placed,Optional<calcite.game.BlockPos> at,Optional<String> biome,
                               java.util.OptionalLong stoppedAt) {}
    public final class BiomeSearch {
        private final StockNearestBiome owner=new StockNearestBiome(source,new ClimateRouter(noise,seed),level);
        private BiomeSearch(){}
        public Optional<NearestBiome> find(Set<String> wanted,calcite.game.BlockPos from){
            if(wanted==null||from==null||Math.abs((long)from.x())>=30_000_000L||Math.abs((long)from.z())>=30_000_000L
                    ||from.y() < -2032||from.y()>2032)return Optional.empty();
            try{
                var registry=VanillaWorldRegistries.v26_4_1().biomes();
                for(String id:wanted)registry.decode(new StringTag(id));
            }catch(IllegalArgumentException invalid){return Optional.empty();}
            return Optional.of(owner.find(Set.copyOf(wanted),from));
        }
    }
    /** New worker-local stock search owner, retaining its native last-leaf
     * sequence across requests without touching generated or saved chunks. */
    public Optional<BiomeSearch> nearestBiomeSearch(){
        if(kind!=Kind.NOISE||!source.stockNearestSource(noise))return Optional.empty();
        boolean ordinary=switch(noise){
            case "minecraft:overworld","minecraft:amplified","minecraft:large_biomes" ->
                dimension.equals("minecraft:overworld")&&dimensionType.equals("minecraft:overworld")&&level.minY()==-64&&level.height()==384;
            case "minecraft:nether" -> dimension.equals("minecraft:the_nether")&&dimensionType.equals(dimension)&&level.minY()==0&&level.height()==256;
            case "minecraft:end" -> dimension.equals("minecraft:the_end")&&dimensionType.equals(dimension)&&level.minY()==0&&level.height()==256;
            default -> false;
        };
        return ordinary?Optional.of(new BiomeSearch()):Optional.empty();
    }

    /** Resolve the actual generator's authenticated stock structure-holder
     * identities only. The answer cannot authorize a search, a start, or
     * a chunk read; absence of the verified bundle stays unowned. */
    Optional<StockStructureHolders.Resolved> resolveStockStructureHolders(StockStructureHolders.Wanted wanted){
        return structureAssets==null?Optional.empty():structureAssets.assets().stockHolders().map(owner->owner.resolve(wanted));
    }

    /** Positive-only native proof for the stock nether-complexes placement, with both passes.
     * Reject missing/unknown starts here; the separate explicit starts owner is not yet
     * integrated with the locate's ordered STRUCTURE_STARTS publication. */
    public Optional<StockKnownLocate.Proof> knownLocate(String id,calcite.game.BlockPos from,StockKnownLocate.Read read)throws IOException{
        var place=knownLocatePlacement(id);
        return place.isEmpty()?Optional.empty():StockKnownLocate.prove(seed,place.orElseThrow(),id,from,read);
    }

    /** Read-only source guard; it gives no ticket, storage or location authority. */
    public boolean supportsFreshLocateStarts(ChunkPos at){
        final int limit=30_000_000>>4;
        return !knownLocateNames().isEmpty()&&at.x()>=-limit&&at.x()<limit&&at.z()>=-limit&&at.z()<limit;
    }

    /** Worker-local real Nether starts generation, separate from terrain, refs,
     * carvers and decoration. No unknown/missing search result is implied by this body. */
    public Optional<ChunkNbtDocument> freshLocateStarts(ChunkPos at){
        if(!supportsFreshLocateStarts(at))return Optional.empty();
        var assets=structureAssets.assets();
        var starts=new StructureStarts(surfaces,assets,new StructurePlacements(assets,noise,seed,source),
                seed,noise,level,source,structureAssets.pools());
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("starts",StructureStarts.keyedTags(starts.startsAt(at.x(),at.z())));
        fields.put("References",new CompoundTag(Map.of()));
        var tag=new CompoundTag(fields);
        return Optional.of(ChunkNbtDocument.createStructureStarts(at,level.minY()>>4,level.height()>>4,tag));
    }

    /** Real set-specific native starts probe, not a partial generated/parked chunk. */
    public Optional<Set<String>> probeLocateStarts(ChunkPos at){
        if(knownLocateNames().isEmpty())return Optional.empty();
        final int limit=30_000_000>>4;
        if(at.x()<-limit||at.x()>=limit||at.z()<-limit||at.z()>=limit)return Optional.empty();
        var assets=structureAssets.assets();
        var starts=new StructureStarts(surfaces,assets,new StructurePlacements(assets,noise,seed,source),
                seed,noise,level,source,structureAssets.pools());
        return Optional.of(starts.probeSet("minecraft:nether_complexes",at.x(),at.z()).map(Set::of).orElseGet(Set::of));
    }
    public Optional<StockKnownLocate.NearestSelection> locateNearestProbe(String id,calcite.game.BlockPos from,
            StockKnownLocate.ProbeLook read)throws IOException{
        var place=knownLocatePlacement(id);
        return place.isEmpty()?Optional.empty():StockKnownLocate.nearestProbe(seed,place.orElseThrow(),id,from,read);
    }

    /** Stock generator's actual map pass, not a substitute for the nearest answer. */
    public Optional<StockKnownLocate.MapReadSelection> locateMapReads(String id,calcite.game.BlockPos from,
            StockKnownLocate.MapLook read)throws IOException{
        var place=knownLocatePlacement(id);
        return place.isEmpty()?Optional.empty():StockKnownLocate.mapReads(seed,place.orElseThrow(),id,from,read);
    }

    /** Registry names backed by the actual pinned supported generator, not a guessed parser registry. */
    public Set<String> knownLocateNames(){
        var names=new java.util.HashSet<String>();
        for(String id:List.of("minecraft:fortress","minecraft:bastion_remnant"))
            if(knownLocatePlacement(id).isPresent())names.add(id);
        return Set.copyOf(names);
    }

    private Optional<StructurePlacements.RandomSpread> knownLocatePlacement(String id){
        if(!structures||kind!=Kind.NOISE||!dimension.equals("minecraft:the_nether")
                ||!Set.of("minecraft:fortress","minecraft:bastion_remnant").contains(id))return Optional.empty();
        var entries=structureAssets.assets().sets().stream()
                .filter(e->e.members().stream().anyMatch(m->m.name().equals(id))).toList();
        if(entries.size()!=1)return Optional.empty();
        var e=entries.getFirst();var possible=Set.copyOf(source.possibleBiomes());
        if(!e.name().equals("minecraft:nether_complexes")||!(e.placement() instanceof StructurePlacements.RandomSpread p)
                ||e.members().stream().noneMatch(m->m.name().equals(id)
                  &&m.biomes().stream().anyMatch(possible::contains)))return Optional.empty();
        return Optional.of(p);
    }

    /** Native Worker.origin reads the selected noise settings' targets;
     * flat/debug and noise settings without targets keep (0,0). */
    public ChunkPos initialOrigin(){
        return kind==Kind.NOISE?StockWorldSpawn.origin(noise,seed):new ChunkPos(0,0);
    }

    public Optional<BlockPos> uniformInitialSpawn() {
        return kind == Kind.FLAT && !flat.varies(structures)
                ? Optional.of(StockWorldSpawn.uniformFlat(flat, level)) : Optional.empty();
    }

    public BlockPos initialSpawn(ChunkPos origin, StockWorldSpawn.Columns columns) throws IOException {
        var uniform = uniformInitialSpawn();
        return uniform.isPresent() ? uniform.orElseThrow()
                : StockWorldSpawn.select(origin, columns, kind == Kind.FLAT ? flat.spawnHeight(level) : 64);
    }

    /**
     * Regenerate the below-zero terrain in a saved noise chunk. The caller supplies old
     * neighboring areas from storage; the chunk's own blending_data is included automatically.
     * The returned terrain retains the saved block states outside the regenerated range.
     */
    public NoiseTerrain.Chunk retrogen(ChunkNbtDocument document,
                                       Collection<ChunkNbtDocument> neighbors) throws IOException {
        if(kind!=Kind.NOISE) throw new IOException("below-zero retrogen requires a noise generator");
        try {
            return new CarverTerrain(surfaces,carvers,noise,seed,source,null,null)
                    .retrogen(document,level,neighbors);
        } catch(IllegalArgumentException|IllegalStateException bad) {
            throw new IOException("cannot regenerate saved chunk "+document.position(),bad);
        }
    }

    @Override public Cohort begin(ChunkPos pos,List<ChunkNbtDocument> neighbors)throws IOException {
        return begin(pos,(Collection<ChunkNbtDocument>)neighbors);
    }

    /** Start a cohort using read-only saved chunks for legacy blending and terrain dependencies. */
    public Cohort begin(ChunkPos pos,Collection<ChunkNbtDocument> neighbors) throws IOException {
        Objects.requireNonNull(pos);
        if(!guardedPreTerrainOwner()&&neighbors.stream().anyMatch(d->d.position().equals(pos)
                &&(LegacyProtoCompletion.guardedPreTerrainInput(d,level.minY(),level.height()/16)
                ||LegacyProtoCompletion.reachedLegacyTerrain(d,level.minY(),level.height()/16)
                ||LegacyProtoCompletion.ordinaryDecoratedDependency(d,level.minY(),level.height()/16))))
            throw new UnsupportedOperationException("pre-terrain retrogen requires its stock overworld generation owner");
        if(kind==Kind.NOISE&&!neighbors.isEmpty()){
            var bounds=new SavedChunkFeed.Dimension(level.minY(),level.height()/16,sky);
            boolean marked=neighbors.stream().noneMatch(d->d.position().equals(pos))
                    &&neighbors.stream().anyMatch(d->Math.abs((long)d.position().x()-pos.x())<=1
                        &&Math.abs((long)d.position().z()-pos.z())<=1&&LegacyProtoCompletion.markedLateWritable(d,bounds));
            if(marked&&!guardedPreTerrainOwner())
                throw new UnsupportedOperationException("marked late retrogen requires its stock overworld generation owner");
            var cohort=FreshStockDecoration.open(pos,noise,seed,level,source,surfaces,carvers,facts,
                    structureAssets,structures,neighbors);
            if(!marked)return cohort;
            return new Cohort(){
                public ChunkPos nextDecoration(){return cohort.nextDecoration();}
                public boolean advance(){return cohort.advance();}
                public Optional<Map<ChunkPos,FreshStockDecoration.Column>> take(){return cohort.take();}
                public List<LegacyTerrainBlender.PackedReceipt> blended(){return cohort.blended();}
                public List<LateDecoration> lateDecorations(){
                    return cohort.lateDecorations().stream().map(delta->delta.before().tag().children().containsKey("retrogen")
                            ?new LateDecoration(delta.before(),delta.after(),new MarkedLateReceipt(
                                StockWorldGeneration.this,pos,delta.before(),delta.after())):delta).toList();
                }
            };
        }
        if(flatLayerPhase!=null&&!neighbors.isEmpty())
            return FreshFlatDecoration.withStructures(pos,seed,level,flat,surfaces,facts,structureAssets);
        var cohort=begin(pos);
        // The saved-input/replay entry point keeps its prior unstructured
        // byte representation even when its read-only neighbor list is empty.
        if(cohort instanceof FreshStockDecoration fresh)fresh.ordinaryUnstructuredFullOrder(false);
        return cohort;
    }

    private boolean guardedPreTerrainOwner(){
        return kind==Kind.NOISE&&dimension.equals("minecraft:overworld")&&dimensionType.equals("minecraft:overworld")
                &&sky&&!structures&&noise.equals("minecraft:overworld");
    }

    /** Only the actual stock structure-enabled owner may prove a zero
     * saved/fresh influence receipt; never delegate to a foreign generator. */
    @Override public Cohort resumeZeroStructureRetrogen(ChunkPos pos,List<ChunkNbtDocument> neighbors)throws IOException{
        if(kind!=Kind.NOISE||!dimension.equals("minecraft:overworld")||!dimensionType.equals("minecraft:overworld")
                ||!sky||!structures||structureAssets==null||!noise.equals("minecraft:overworld"))
            throw new UnsupportedOperationException("zero-structure retrogen requires matching stock structure owner");
        // A structure-enabled saved center that has already completed
        // decoration can use the same real retained light dependency owner.
        // Bind it to the actual generator's independently proved zero
        // starts/references and all 289 physical source slots before use.
        var direct=retainedLegacyLighting(pos,neighbors);
        if(direct!=null){
            FreshStockDecoration.proveZeroStructureRetrogen(pos,noise,seed,level,source,surfaces,carvers,
                    structureAssets,neighbors,true);
            return direct;
        }
        return FreshStockDecoration.zeroStructureRetrogen(pos,noise,seed,level,source,surfaces,carvers,facts,structureAssets,neighbors);
    }

    /** A native already-lit upgrading body has no terrain/structure/feature
     * step left. Admit positive structure influence only when its center
     * metadata and entire native start window match the actual stock engine.
     * No fresh placement, terrain generation or mob-generation code is called. */
    FreshWorldTerrain.StructureProof proveStructuredLitRetrogen(ChunkNbtDocument center,
                    List<ChunkNbtDocument> physical,SavedChunkFeed.Dimension bounds,SavedTemplateGeometry geometry)throws IOException{
        return proveStructuredRetrogen(center,physical,bounds,0,geometry).proof();
    }

    private record ProvenStructuredRetrogen(FreshWorldTerrain world,FreshWorldTerrain.StructureProof proof){}
    private ProvenStructuredRetrogen proveStructuredRetrogen(ChunkNbtDocument center,
                    List<ChunkNbtDocument> physical,SavedChunkFeed.Dimension bounds,int stage,SavedTemplateGeometry geometry)throws IOException{
        String prefix=switch(stage){case 0->"structured lit retrogen";case 1->"structured decorated retrogen";
            case 2->"structured village gap retrogen";default->throw new IllegalArgumentException("structured proof stage");};
        boolean admitted=switch(stage){case 0->LegacyProtoCompletion.structuredLitRetrogenSource(center,bounds)
                    ||LegacyProtoCompletion.structuredReachedLightSource(center,bounds)&&LegacyProtoCompletion.initialStockSpawnEmpty(seed,center.position());
            case 1->LegacyProtoCompletion.structuredDecoratedRetrogenSource(center,bounds.minY(),bounds.sections())
                    &&(!LegacyProtoCompletion.parkedNeedsSpawnProof(center)||LegacyProtoCompletion.initialStockSpawnEmpty(seed,center.position()))
                    ||LegacyProtoCompletion.structuredReachedDecorationSource(center,bounds.minY(),bounds.sections())
                    &&LegacyProtoCompletion.initialStockSpawnEmpty(seed,center.position());
            case 2->LegacyProtoCompletion.structuredGapSource(center,bounds.minY(),bounds.sections())
                    &&(!LegacyProtoCompletion.parkedNeedsSpawnProof(center)||LegacyProtoCompletion.initialStockSpawnEmpty(seed,center.position()));
            default->false;};
        if(kind!=Kind.NOISE||!dimension.equals("minecraft:overworld")||!dimensionType.equals("minecraft:overworld")
                ||!sky||!structures||structureAssets==null||!noise.equals("minecraft:overworld")
                ||!admitted)
            throw new UnsupportedOperationException(prefix+" requires matching stock structure owner");
        var at=center.position();
        int limit=30_000_000>>4;
        if(at.x()<-limit+8||at.x()>=limit-8||at.z()<-limit+8||at.z()>=limit-8)
            throw new UnsupportedOperationException(prefix+" proof crosses world boundary");
        var docs=new java.util.HashMap<ChunkPos,ChunkNbtDocument>();
        for(var doc:physical)if(docs.putIfAbsent(doc.position(),doc)!=null)
            throw new UnsupportedOperationException("duplicate "+prefix+" source");
        var actual=FreshWorldTerrain.withStructures(noise,seed,level,source,surfaces,carvers,
                structureAssets.assets(),structureAssets.pools());
        if(stage==2&&LegacyProtoCompletion.structuredGapPreTerrainSource(center,bounds.minY(),bounds.sections())
                &&actual.freshRetrogenAddsBelowZeroStart(at))
            throw new UnsupportedOperationException(prefix+" native new below-zero start requires placement");
        var fresh=actual.structureProof(at);
        var centerStructures=(CompoundTag)center.tag().children().get("structures");
        boolean freshInfluence=(stage==2?fresh.adapted():fresh.terminalPositive())&&Objects.equals(fresh.structures().children().get("References"),centerStructures.children().get("References"));
        boolean savedLoaderAllowed=geometry!=null;
        boolean mineGap=stage==2&&LegacyProtoCompletion.stockMineshaftGapReferences(
                ((CompoundTag)centerStructures.children().get("References")).children().keySet());
        if(mineGap&&(!savedLoaderAllowed||!LegacyProtoCompletion.initialStockSpawnEmpty(seed,at)))
            throw new UnsupportedOperationException("active NONE mineshaft gap requires its bound old loader and negative initial farm proof");
        if(!freshInfluence&&!savedLoaderAllowed)
            throw new UnsupportedOperationException(prefix+" center influence differs from stock proof");
        var physicalStarts=new LinkedHashMap<ChunkPos,CompoundTag>();
        // Active gap work still requires every terrain/decoration input as
        // an actual FULL imposter, with unchanged strict write/refusal rules.
        // Outside that closure the native 17x17 cut only needs the physical
        // starts. A modern unmarked, unblended LIGHT/SPAWN body is terminal
        // there, not a request to run terrain or acquire its own mob step.
        var activeTerrain=stage==2?FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(at,1)):Set.<ChunkPos>of();
        for(int z=at.z()-8;z<=at.z()+8;z++)for(int x=at.x()-8;x<=at.x()+8;x++){
            var pos=new ChunkPos(x,z);var doc=docs.get(pos);
            if(doc==null||!new calcite.wire.NbtCodec.IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1)
                    .equals(doc.tag().children().get("DataVersion"))
                    ||(pos.equals(at)?!Objects.equals(doc.tag().children().get("structures"),center.tag().children().get("structures"))
                        :!SavedTerrainColumns.full(doc)&&((stage==2&&(activeTerrain.contains(pos)
                            ||List.of("retrogen","blending_data","UpgradeData").stream().anyMatch(doc.tag().children()::containsKey)))
                            ||!LegacyProtoCompletion.structuredTerminalLightingDependency(doc,bounds)))
                    ||!LegacyProtoCompletion.structuredFields(doc.tag().children().get("structures")))
                throw new UnsupportedOperationException(prefix+" needs a complete physical 17x17 slot at "+pos);
            var stored=(CompoundTag)((CompoundTag)doc.tag().children().get("structures")).children().get("starts");
            physicalStarts.put(pos,stored);
        }
        if(mineGap){
            // A terminal saved proof is not permission to generate. Only
            // the dedicated one-family/one-start loader is available here.
            var retained=actual.retainedMineshaftGapView(at,physicalStarts,geometry,structureAssets.templates(),FeatureFacts.open(facts));
            var proof=retained.proof();
            if(!proof.terminalPositive()||proof.adapted()||!proof.structures().equals(centerStructures))
                throw new UnsupportedOperationException("active NONE mineshaft gap source differs from old proof");
            return new ProvenStructuredRetrogen(retained.world(),proof);
        }
        try{
            if(!freshInfluence)throw new UnsupportedOperationException(prefix+" center influence differs from stock proof");
            var proof=actual.retainedStructureCountProof(at,physicalStarts);
            if(!proof.structures().equals(centerStructures)||!proof.density().equals(fresh.density()))
                throw new UnsupportedOperationException(prefix+" center influence differs from stock proof");
            return new ProvenStructuredRetrogen(actual,proof);
        }catch(UnsupportedOperationException freshMismatch){
            if(!savedLoaderAllowed)throw freshMismatch;
            // Native saved start ownership is authoritative. The exact
            // stock immutable jigsaw loader, and for already-decorated or
            // lit bodies the canonical stock stronghold and template loaders, can explain
            // geometry not present in current fresh generation. The preterrain
            // empty-own-start filter above already refused any fresh
            // below-zero addition; a saved TERRAIN uses in_fresh_order.
            var retained=actual.retainedSavedJigsawView(at,physicalStarts,geometry,structureAssets.templates(),FeatureFacts.open(facts),stage!=2);
            var proof=retained.proof();
            if(!(stage==2?proof.adapted():proof.terminalPositive())||!proof.structures().equals(centerStructures))
                throw new UnsupportedOperationException(prefix+" center influence differs from retained saved jigsaw proof");
            return new ProvenStructuredRetrogen(retained.world(),proof);
        }
    }

    record StructuredRetrogenResume(Cohort cohort,FreshWorldTerrain.StructureProof proof){}
    /** Exact positive reference-only old terrain whose native village
     * pieces cannot be placed in this center. The retained start graph is
     * the verified fresh-equivalent or exactly loaded old immutable stock
     * view; preterrain rejects a new wholly-below-zero start, while already
     * saved TERRAIN retains its resolved starts. */
    StructuredRetrogenResume resumeStructuredGapRetrogen(ChunkNbtDocument center,List<ChunkNbtDocument> physical,
                                                          SavedChunkFeed.Dimension bounds,SavedTemplateGeometry geometry)throws IOException{
        var admitted=proveStructuredRetrogen(center,physical,bounds,2,geometry);
        var actual=admitted.world();
        var proof=actual.certifyActiveGap(center.position(),admitted.proof());
        var own=physical.stream().filter(doc->doc.position().equals(center.position())).findFirst().orElseThrow();
        if(!java.util.Arrays.equals(center.bytes(),own.bytes()))
            throw new IOException("structured village gap retrogen center changed during proof");
        var cohort=FreshStockDecoration.positiveGapRetrogen(center.position(),noise,seed,level,source,surfaces,carvers,
                facts,actual,proof,physical);
        return new StructuredRetrogenResume(cohort,proof);
    }
    /** Direct retained-column lighting handoff; no terrain, biome, feature,
     * structure placement or original mob job is acquired. */
    StructuredRetrogenResume resumeStructuredDecoratedRetrogen(ChunkNbtDocument center,List<ChunkNbtDocument> physical,
                                                                  SavedChunkFeed.Dimension bounds,SavedTemplateGeometry geometry)throws IOException{
        var proof=proveStructuredRetrogen(center,physical,bounds,1,geometry).proof();
        var byPosition=new java.util.HashMap<ChunkPos,ChunkNbtDocument>();
        for(var doc:physical)byPosition.put(doc.position(),doc);
        var at=center.position();
        if(!java.util.Arrays.equals(center.bytes(),byPosition.get(at).bytes()))
            throw new IOException("structured decorated retrogen center changed during proof");
        var order=FeatureDependencyPlan.window(at,1);
        var cohort=new Cohort(){
            int index;boolean taken;
            final Map<ChunkPos,FreshStockDecoration.Column> columns=new LinkedHashMap<>();
            @Override public boolean advance(){
                if(taken||index==order.size())return false;
                var pos=order.get(index++);var doc=byPosition.get(pos);
                try{
                    // Native saved_of treats effective LIGHT/SPAWN as
                    // Saved.Full. The start/ref proof above still owns
                    // every physical slot and this private light reading.
                    var terrain=pos.equals(at)?TerrainHandoff.retainedStructuredCenterForLighting(doc,bounds)
                            :SavedTerrainColumns.full(doc)?TerrainHandoff.retainedForLighting(doc,bounds,false)
                            :TerrainHandoff.retainedStructuredTerminalForLighting(doc,bounds);
                    var queues=pos.equals(at)?SavedChunkTicks.WORLDGEN.read(pos,doc.tag())
                            :new SavedChunkTicks.Queues(List.of(),List.of());
                    columns.put(pos,new FreshStockDecoration.Column(terrain,queues,
                            (CompoundTag)doc.tag().children().get("structures")));
                    return true;
                }catch(IOException e){taken=true;throw new java.io.UncheckedIOException(e);}
                catch(RuntimeException e){taken=true;throw e;}
            }
            @Override public Optional<Map<ChunkPos,FreshStockDecoration.Column>> take(){
                if(taken||index!=order.size())return Optional.empty();
                taken=true;return Optional.of(Map.copyOf(columns));
            }
        };
        return new StructuredRetrogenResume(cohort,proof);
    }

    private enum PositiveBorderStage { GAP, DECORATED, LIT }

    /** Opaque storage-issued proof for a positive old level-34 cut. It
     * cannot be reused under another generator or physical center source. */
    public static final class PositiveBorderReceipt {
        private final StockWorldGeneration owner;
        private final ChunkNbtDocument source;
        private final FreshWorldTerrain.StructureProof proof;
        private final PositiveBorderStage stage;
        private PositiveBorderReceipt(StockWorldGeneration owner,ChunkNbtDocument source,
                                      FreshWorldTerrain.StructureProof proof,PositiveBorderStage stage){
            this.owner=owner;this.source=source;this.proof=proof;this.stage=stage;
        }
        FreshWorldTerrain.StructureProof proof(){return proof;}
        boolean gap(){return stage==PositiveBorderStage.GAP;}
        boolean lit(){return stage==PositiveBorderStage.LIT;}
    }

    public sealed interface PositiveBorderResume permits PositiveBorderDecoration,PositiveBorderLit {
        PositiveBorderReceipt receipt();
    }
    public record PositiveBorderDecoration(Cohort cohort,PositiveBorderReceipt receipt) implements PositiveBorderResume {
        public PositiveBorderDecoration{
            java.util.Objects.requireNonNull(cohort);
            if(receipt.lit())throw new IllegalArgumentException("lit positive border has no decoration cohort");
        }
    }
    public record PositiveBorderLit(PositiveBorderReceipt receipt) implements PositiveBorderResume {
        public PositiveBorderLit{
            if(!receipt.lit())throw new IllegalArgumentException("positive lit border requires an already lit source");
        }
    }
    PositiveBorderResume resumePositiveStructureBorder(ChunkNbtDocument doc,List<ChunkNbtDocument> physical,
                   SavedChunkFeed.Dimension bounds,SavedTemplateGeometry geometry)throws IOException{
        if(doc.tag().children().get("block_entities") instanceof calcite.wire.NbtCodec.ListTag rows&&!rows.elements().isEmpty())
            throw new UnsupportedOperationException("packed positive source needs its demanded FULL owner");
        boolean gap=LegacyProtoCompletion.structuredGapSource(doc,bounds.minY(),bounds.sections());
        if(gap&&LegacyProtoCompletion.stockMineshaftGapReferences(((CompoundTag)((CompoundTag)
                doc.tag().children().get("structures")).children().get("References")).children().keySet()))
            throw new UnsupportedOperationException("active NONE mineshaft gap requires demanded FULL owner");
        if(LegacyProtoCompletion.structuredLitRetrogenSource(doc,bounds)
                ||LegacyProtoCompletion.structuredReachedLightSource(doc,bounds)){
            var proof=proveStructuredLitRetrogen(doc,physical,bounds,geometry);
            return new PositiveBorderLit(new PositiveBorderReceipt(this,doc,proof,PositiveBorderStage.LIT));
        }
        if(!gap&&!LegacyProtoCompletion.structuredDecoratedRetrogenSource(doc,bounds.minY(),bounds.sections())
                &&!LegacyProtoCompletion.structuredReachedDecorationSource(doc,bounds.minY(),bounds.sections()))
            throw new UnsupportedOperationException("positive border requires its proved old source");
        var resumed=gap?resumeStructuredGapRetrogen(doc,physical,bounds,geometry):
                resumeStructuredDecoratedRetrogen(doc,physical,bounds,geometry);
        return new PositiveBorderDecoration(resumed.cohort(),new PositiveBorderReceipt(this,doc,resumed.proof(),
                gap?PositiveBorderStage.GAP:PositiveBorderStage.DECORATED));
    }

    boolean acceptsPositiveBorder(PositiveBorderReceipt receipt,ChunkNbtDocument doc)throws IOException{
        return receipt!=null&&receipt.owner==this&&java.util.Arrays.equals(receipt.source.bytes(),doc.bytes())
                &&receipt.proof.position().equals(doc.position())&&(receipt.gap()?receipt.proof.activeGap()&&receipt.proof.gapKind()==FreshWorldTerrain.GapKind.VILLAGE:receipt.proof.terminalPositive())
                &&receipt.proof.structures().equals(doc.tag().children().get("structures"));
    }

    /** Only the matching physical storage owner selects the explicit native
     * finalized FULL halo. Generic resume and its historical fallback keep
     * their previous behavior. */
    Cohort resumeFinalizedPlainRetrogen(ChunkNbtDocument center,List<ChunkNbtDocument> neighbors)throws IOException{
        var physical=neighbors.stream().filter(doc->doc.position().equals(center.position())).findFirst().orElse(null);
        if(!guardedPreTerrainOwner()||!LegacyProtoCompletion.activeEmptyStructureTerrainSource(center,level.minY(),level.height()/16)
                ||!FreshStockDecoration.hasFinalizedPlainInput(center.position(),neighbors)
                ||physical==null||!java.util.Arrays.equals(physical.bytes(),center.bytes()))
            throw new UnsupportedOperationException("finalized plain retrogen requires its matching stock active source");
        return FreshStockDecoration.finalizedPlainRetrogen(center.position(),noise,seed,level,source,surfaces,carvers,facts,
                neighbors,LegacyProtoCompletion.strictLegacyBorderInput(center,level.minY(),level.height()/16));
    }

    @Override public Cohort resumeStrictLegacyBorder(ChunkPos pos,List<ChunkNbtDocument> neighbors)throws IOException {
        if(!guardedPreTerrainOwner()||neighbors.stream().noneMatch(doc->doc.position().equals(pos)
                &&LegacyProtoCompletion.strictLegacyBorderInput(doc,level.minY(),level.height()/16)))
            throw new UnsupportedOperationException("strict legacy border requires its complete stock noise neighborhood");
        return FreshStockDecoration.strictLegacyBorder(pos,noise,seed,level,source,surfaces,carvers,facts,neighbors);
    }

    @Override public Cohort resume(ChunkPos pos,List<ChunkNbtDocument> neighbors)throws IOException {
        if(structures&&neighbors.stream().anyMatch(doc->doc.position().equals(pos)
                &&LegacyProtoCompletion.strictLegacyBorderInput(doc,level.minY(),level.height()/16)))
            throw new IOException("structure-enabled canonical retrogen requires its physical start proof");
        if(kind!=Kind.NOISE||neighbors.stream().noneMatch(d->d.position().equals(pos)
                &&(LegacyProtoCompletion.supported(d)||LegacyProtoCompletion.savedPrefix(d,level.minY(),level.height()/16)
                ||guardedPreTerrainOwner()&&LegacyProtoCompletion.guardedPreTerrainInput(d,level.minY(),level.height()/16))))
            throw new IOException("legacy protochunk requires its saved noise neighborhood");
        if(guardedPreTerrainOwner()){
            var direct=retainedLegacyLighting(pos,neighbors);
            if(direct!=null)return direct;
        }
        return begin(pos,neighbors);
    }

    /** CAL-3243: terminal saved neighbour terrain is not another work
     * request. The old saved center's remaining operation is only lighting.
     * Keep the existing complete physical dependency closure and caller CAS,
     * but materialize only the actual 3x3 light neighborhood. No feature
     * job, noise-biome reconstruction, neighbour save, or initial-mob step. */
    private Cohort retainedLegacyLighting(ChunkPos center,List<ChunkNbtDocument> neighbors)throws IOException{
        var bounds=new SavedChunkFeed.Dimension(level.minY(),level.height()/16,sky);
        var inputs=new java.util.HashMap<ChunkPos,ChunkNbtDocument>();
        for(var doc:neighbors)if(inputs.put(doc.position(),doc)!=null)return null;
        var source=inputs.get(center);
        if(source==null||!LegacyProtoCompletion.retainedLegacyLightingCenter(source,bounds,
                LegacyProtoCompletion.initialStockSpawnEmpty(seed,center)))return null;
        int limit=30_000_000>>4;
        for(var pos:FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(center,1))){
            if(pos.x() < -limit+1 || pos.x() >= limit-1 || pos.z() < -limit+1 || pos.z() >= limit-1)return null;
            if(pos.equals(center))continue;
            var doc=inputs.get(pos);
            if(doc==null||!LegacyProtoCompletion.retainedLightingDependency(doc,bounds))return null;
        }
        var order=FeatureDependencyPlan.window(center,1);
        return new Cohort(){
            int index;boolean taken;
            final Map<ChunkPos,FreshStockDecoration.Column> columns=new LinkedHashMap<>();
            @Override public boolean advance(){
                if(taken||index==order.size())return false;
                var pos=order.get(index++);var doc=inputs.get(pos);
                try{
                    boolean own=pos.equals(center);
                    var terrain=own?TerrainHandoff.retainedForLighting(doc,bounds,true)
                            :TerrainHandoff.retainedDependencyForLighting(doc,bounds);
                    var queues=own?SavedChunkTicks.WORLDGEN.read(pos,doc.tag())
                            :new SavedChunkTicks.Queues(List.of(),List.of());
                    columns.put(pos,new FreshStockDecoration.Column(terrain,queues));
                    return true;
                }catch(IOException e){taken=true;throw new java.io.UncheckedIOException(e);}
                catch(RuntimeException e){taken=true;throw e;}
            }
            @Override public Optional<Map<ChunkPos,FreshStockDecoration.Column>> take(){
                if(taken||index!=order.size())return Optional.empty();
                taken=true;return Optional.of(Map.copyOf(columns));
            }
        };
    }

    record DetachedGroup(Map<ChunkPos,FreshStockLighting.Storage> bodies,boolean sharedFeatures,int terrainSteps,
                        int provedStructureBases,int adaptedBases,int verifiedStructureBases) {
        DetachedGroup{bodies=Map.copyOf(bodies);}
    }

    /** Detached stock checker only: share a fresh immutable terrain closure.
     * Observational feature passes share a read-only union as well; known
     * structures and actual feature writes require independent normal owners
     * over those same bases (with exact structure proof checks where needed). */
    Optional<DetachedGroup> detachedPair(List<ChunkPos> positions)throws IOException{
        return detachedCenters(positions,false);
    }

    Optional<DetachedGroup> detachedSquare(List<ChunkPos> positions)throws IOException{
        if(!FeatureDependencyPlan.compactSquare(positions))return Optional.empty();
        return detachedCenters(positions,true);
    }

    private Optional<DetachedGroup> detachedCenters(List<ChunkPos> positions,boolean square)throws IOException{
        OfflineGenerationScope.checkCanceled();
        if(kind!=Kind.NOISE||!settings.equals(StockWorldInitializer.settings(seed,false,false)))return Optional.empty();
        String stock=switch(dimension){
            case "minecraft:overworld" -> level.minY()==-64&&level.height()==384&&sky ? "minecraft:overworld" : "";
            case "minecraft:the_nether" -> level.minY()==0&&level.height()==256&&!sky ? "minecraft:nether" : "";
            case "minecraft:the_end" -> level.minY()==0&&level.height()==256&&sky ? "minecraft:end" : "";
            default -> "";
        };
        if(!stock.equals(noise))return Optional.empty();
        try{
            var pair=square?FreshStockDecoration.sharedSquare(positions,noise,seed,level,source,surfaces,carvers,facts,structureAssets,structures)
                    :FreshStockDecoration.sharedPair(positions,noise,seed,level,source,surfaces,carvers,facts,structureAssets,structures);
            if(pair.isEmpty())return Optional.empty();
            var cohort=pair.orElseThrow();
            var finished=new LinkedHashMap<ChunkPos,FreshStockLighting.Storage>();
            try{
                drainDetached(cohort);
            }catch(FeatureRegion.SharedWriteRequired writable){
                // The shared job did not perform the write. Reproduce every
                // requested independent feature cut over exactly its immutable base terrain.
                var forks=cohort.forkAfterWrite();int verified=0;
                for(int i=0;i<forks.size();i++){
                    OfflineGenerationScope.checkCanceled();
                    var independent=forks.get(i);var pos=positions.get(i);
                    drainDetached(independent);
                    if(independent.generatedTerrainSteps()!=0)throw new IllegalStateException("independent feature fork regenerated terrain");
                    if(cohort.provedStructureBases()>0&&independent.verifiedStructureBases()!=independent.requiredTerrainSteps())
                        throw new IllegalStateException("independent feature fork missed a structure proof");
                    verified+=independent.verifiedStructureBases();
                    var columns=independent.take();
                    if(columns.isEmpty())return Optional.empty();
                    finished.put(pos,FreshStockLighting.finishStorage(pos,columns.orElseThrow(),sky,
                            SavedChunkTicks.WORLDGEN,0,GeneratedBlockRegistry.stock()));
                }
                OfflineGenerationScope.checkCanceled();
                return Optional.of(new DetachedGroup(finished,false,cohort.generatedTerrainSteps(),cohort.provedStructureBases(),cohort.adaptedBases(),verified));
            }
            var shared=cohort.take();
            if(shared.isEmpty())return Optional.empty();
            var columns=shared.orElseThrow();
            for(var center:positions){
                OfflineGenerationScope.checkCanceled();
                var halo=new LinkedHashMap<ChunkPos,FreshStockDecoration.Column>();
                for(var at:FeatureDependencyPlan.window(center,1))halo.put(at,Objects.requireNonNull(columns.get(at)));
                finished.put(center,FreshStockLighting.finishStorage(center,halo,sky,SavedChunkTicks.WORLDGEN,0,GeneratedBlockRegistry.stock()));
            }
            OfflineGenerationScope.checkCanceled();
            return Optional.of(new DetachedGroup(finished,true,cohort.generatedTerrainSteps(),cohort.provedStructureBases(),cohort.adaptedBases(),0));
        }catch(UnsupportedOperationException unadmitted){return Optional.empty();}
    }

    private static void drainDetached(FreshStockDecoration cohort)throws IOException{
        for(;;){
            if(Thread.currentThread().isInterrupted())throw new IOException("shared generation canceled");
            if(!cohort.advance())break;
        }
    }

    /** Ordinary unaudited fresh worker factory; the caller has already
     * admitted this center and found no retained neighbors. Generic begin
     * remains the reference/replay factory with its original scheduling. */
    public Cohort beginOrdinaryFresh(ChunkPos pos)throws IOException{
        Objects.requireNonNull(pos);
        if(kind==Kind.NOISE&&dimension.equals("minecraft:overworld")&&dimensionType.equals("minecraft:overworld")
                &&sky&&structures&&structureAssets!=null&&noise.equals("minecraft:overworld")
                &&source.stockNearestSource(noise))
            return FreshStockDecoration.scheduledWithStructures(pos,noise,seed,level,source,surfaces,carvers,facts,
                    structureAssets.assets(),structureAssets.pools(),structureAssets.templates()).ordinarySource(this);
        if(!guardedPreTerrainOwner())return begin(pos);
        return FreshStockDecoration.scheduledWithoutStructures(pos,noise,seed,level,source,surfaces,carvers,facts,
                structureAssets==null?null:structureAssets.templates()).ordinarySource(this).ordinaryUnstructuredFullOrder(true);
    }

    /** Ordered section-only effect of one native decoration. Not a block
     * update, a save command, or permission to write the physical neighbour. */
    public record RetainedSectionSet(int x,int y,int z,int state){}
    public record RetainedDecorationSets(ChunkPos decoration,List<RetainedSectionSet> sets){
        public RetainedDecorationSets{sets=List.copyOf(sets);}
    }
    public sealed interface RetainedSource permits DetachedRetained,RetainedStream,RetainedInput{
        ChunkPos retainedPosition();
        boolean matchesSource(ChunkNbtDocument now)throws IOException;
        boolean matchesPhysical(byte[] raw)throws IOException;
    }
    public static final class DetachedRetained implements RetainedSource{
        private final ChunkNbtDocument source;
        private final StockWorldGeneration owner;
        private boolean claimed;
        private final Map<ChunkPos,FreshStockDecoration.Column> columns;
        private final List<RetainedDecorationSets> edits;
        DetachedRetained(StockWorldGeneration owner,ChunkNbtDocument source,Map<ChunkPos,FreshStockDecoration.Column> columns,List<RetainedDecorationSets> edits){
            this.owner=Objects.requireNonNull(owner);this.source=source;this.columns=Map.copyOf(columns);this.edits=List.copyOf(edits);
        }
        public Map<ChunkPos,FreshStockDecoration.Column> columns(){return columns;}
        public List<RetainedDecorationSets> edits(){return edits;}
        public ChunkPos retainedPosition(){return source.position();}
        /** A worker receipt cannot authorize another level's source instance or
         * a second delivery. Its source body is independently compared by the
         * level both before acceptance and when a pending body arrives. */
        public synchronized boolean availableFor(StockWorldGeneration receiver){return receiver==owner&&!claimed;}
        public synchronized boolean claimFor(StockWorldGeneration receiver){
            if(!availableFor(receiver))return false;claimed=true;return true;
        }
        public boolean matchesSource(ChunkNbtDocument now)throws IOException{
            return now!=null&&source.position().equals(now.position())&&matchesPhysical(now.bytes());
        }
        /** The storage proof compares the original physical NBT bytes, not
         * a parser-normalized recreation of a different record. */
        public boolean matchesPhysical(byte[] raw)throws IOException{
            return raw!=null&&java.util.Arrays.equals(source.bytes(),raw);
        }
    }
    /** Exact physical identity of one actual saved READ. Separate from
     * the shared generation cursor so a body never accepts another input. */
    /** The native scheduler's actual role for a verified physical FULL:
     * seed-only, biome read, or retained imposter terrain body. */
    public enum RetainedUse { NONE, READ, TERRAIN }
    public static int retainedSourceBound(ChunkPos center){
        return FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(center,1)).size()-9;
    }
    public static final class RetainedInput implements RetainedSource{
        private final ChunkPos position;
        private final byte[] physical;
        private final RetainedUse use;
        private RetainedInput(ChunkNbtDocument source,RetainedUse use)throws IOException{
            position=source.position();physical=source.bytes();this.use=Objects.requireNonNull(use);
        }
        public ChunkPos retainedPosition(){return position;}
        public RetainedUse use(){return use;}
        ChunkNbtDocument sourceDocument()throws IOException{return ChunkNbtDocument.read(physical);}
        public boolean matchesSource(ChunkNbtDocument now)throws IOException{
            return now!=null&&position.equals(now.position())&&matchesPhysical(now.bytes());
        }
        public boolean matchesPhysical(byte[] raw){return raw!=null&&java.util.Arrays.equals(physical,raw);}
    }
    /** One exact bounded original READ set, shared by the global native
     * decoration cursor. Its per-input identities remain independent. */
    public static final class RetainedStream implements RetainedSource{
        private final StockWorldGeneration owner;
        private final ChunkPos center;
        private final Map<ChunkPos,RetainedInput> inputs;
        private RetainedStream(StockWorldGeneration owner,ChunkPos center,List<ChunkNbtDocument> sources,
                               Map<ChunkPos,RetainedUse> uses)throws IOException{
            this.owner=owner;this.center=center;
            var rows=new java.util.LinkedHashMap<ChunkPos,RetainedInput>();
            long total=0;
            for(var source:sources){
                var input=new RetainedInput(source,uses.get(source.position()));
                // A real bounded dependency can be large, but cannot keep
                // unlimited exact image bytes waiting for the level owner.
                total+=input.physical.length;
                if(total>64L*1024*1024)throw new UnsupportedOperationException("retained physical input byte budget");
                if(rows.putIfAbsent(input.retainedPosition(),input)!=null)throw new IllegalArgumentException("duplicate retained READ");
            }
            if(!rows.keySet().equals(uses.keySet()))throw new IllegalArgumentException("retained dependency role set");
            inputs=java.util.Collections.unmodifiableMap(rows);
        }
        public ChunkPos center(){return center;}
        public java.util.Set<ChunkPos> retainedPositions(){return inputs.keySet();}
        public RetainedInput input(ChunkPos at){return inputs.get(at);}
        public boolean belongsTo(StockWorldGeneration stock){return owner==stock;}
        public boolean matchesPhysical(ChunkPos at,byte[] raw){var input=inputs.get(at);return input!=null&&input.matchesPhysical(raw);}
        // The original diagnostic single-input source interface remains
        // exact. A multi-read cannot be mistaken for that single source.
        private RetainedInput only(){
            if(inputs.size()!=1)throw new IllegalStateException("retained source has multiple physical identities");
            return inputs.values().iterator().next();
        }
        public ChunkPos retainedPosition(){return only().retainedPosition();}
        public boolean matchesSource(ChunkNbtDocument now)throws IOException{return only().matchesSource(now);}
        public boolean matchesPhysical(byte[] raw){return only().matchesPhysical(raw);}
    }
    /** Immutable one-shot Done.Decorated event. A successful level claim
     * and the subsequent worker acknowledgement are distinct barriers. */
    public static final class RetainedDecorationCompletion{
        private final RetainedStream stream;
        private final int ordinal;
        private final RetainedDecorationSets decoration;
        private boolean claimed;
        private RetainedDecorationCompletion(RetainedStream stream,int ordinal,RetainedDecorationSets decoration){
            this.stream=stream;this.ordinal=ordinal;this.decoration=decoration;
        }
        public RetainedStream stream(){return stream;}
        public int ordinal(){return ordinal;}
        public RetainedDecorationSets decoration(){return decoration;}
        public synchronized boolean claimFor(StockWorldGeneration stock){
            if(!stream.belongsTo(stock)||claimed)return false;claimed=true;return true;
        }
        public synchronized boolean claimed(){return claimed;}
    }
    public static final class RetainedFinish{
        private final RetainedStream stream;
        private final int completedDecorations;
        private final Map<ChunkPos,FreshStockDecoration.Column> columns;
        private RetainedFinish(RetainedStream stream,int count,Map<ChunkPos,FreshStockDecoration.Column> columns){
            this.stream=stream;completedDecorations=count;this.columns=Map.copyOf(columns);
        }
        public RetainedStream stream(){return stream;}
        public int completedDecorations(){return completedDecorations;}
        public Map<ChunkPos,FreshStockDecoration.Column> columns(){return columns;}
    }

    /** A real, independently driven worker; neither a caller nor the generic
     * Cohort interface can take its FINISH without its pending level effects.
     * It uses only the supplied saved document, with no underlying world IO. */
    public static final class RetainedWorker{
        private final FreshStockDecoration body;
        private final RetainedStream stream;
        private RetainedDecorationCompletion pending;
        private int issued;
        private boolean canceled;
        private RetainedWorker(FreshStockDecoration body,RetainedStream stream){this.body=body;this.stream=stream;}
        public ChunkPos nextDecoration(){return body.nextDecoration();}
        public boolean hasPendingStage(){return !canceled&&body.hasPendingStage();}
        public RetainedStream stream(){return stream;}
        public boolean advance(){
            if(canceled)return false;
            if(pending!=null)throw new IllegalStateException("retained worker awaiting decoration acknowledgement");
            boolean more=body.advance();
            if(stream!=null){
                var completed=body.takeRetainedDecorationCompletion();
                if(completed!=null)pending=new RetainedDecorationCompletion(stream,++issued,completed);
            }
            return more;
        }
        /** The worker can observe only its actual outstanding event. */
        public Optional<RetainedDecorationCompletion> completion(){return Optional.ofNullable(pending);}
        public void acknowledge(RetainedDecorationCompletion accepted){
            if(canceled||pending!=accepted||accepted==null||!accepted.claimed())
                throw new IllegalStateException("unaccepted or foreign retained decoration completion");
            pending=null;
        }
        public void cancel(){canceled=true;pending=null;}
        public Optional<DetachedRetained> take(){return stream==null&&!canceled?body.takeRetained():Optional.empty();}
        public Optional<RetainedFinish> takeStreamed(){
            if(stream==null||canceled||pending!=null)return Optional.empty();
            return body.takeStreamedRetainedColumns().map(cols->new RetainedFinish(stream,issued,cols));
        }
        FreshStockDecoration body(){return body;}
    }

    /** Detached ordinary source phase with its required ordered level effects.
     * Returning the columns alone is disallowed; ticketed publication stays on
     * its existing path until the level owns these section changes. */
    public RetainedWorker beginDetachedRetained(ChunkPos pos,ChunkNbtDocument saved)throws IOException{
        return retainedWorker(pos,List.of(Objects.requireNonNull(saved)),false);
    }
    /** Same exact source admission, emitting each actual native decoration
     * at its intermediate level barrier rather than returning an edit bag. */
    public RetainedWorker beginRetainedStream(ChunkPos pos,ChunkNbtDocument saved)throws IOException{
        return beginRetainedStream(pos,List.of(Objects.requireNonNull(saved)));
    }
    /** Every physical FULL in the existing bounded dependency cut, with
     * no duplicate source or final publication-halo input. The native
     * plan itself proves whether the image is READ, TERRAIN or seed only. */
    public RetainedWorker beginRetainedStream(ChunkPos pos,List<ChunkNbtDocument> sources)throws IOException{
        return retainedWorker(pos,List.copyOf(sources),true);
    }
    private RetainedWorker retainedWorker(ChunkPos pos,List<ChunkNbtDocument> neighbors,boolean streamed)throws IOException{
        if(neighbors.isEmpty()||neighbors.size()>retainedSourceBound(pos)||!streamed&&neighbors.size()!=1||
                neighbors.stream().map(ChunkNbtDocument::position).distinct().count()!=neighbors.size())
            throw new UnsupportedOperationException("invalid retained READ set");
        if(!guardedPreTerrainOwner()||!source.stockNearestSource(noise))
            throw new UnsupportedOperationException("ordinary retained stock source required");
        var result=begin(pos,neighbors);
        if(!(result instanceof FreshStockDecoration fresh)||!fresh.scheduleRetainedWholes())
            throw new UnsupportedOperationException("retained source requires unsupported materialization");
        var stream=streamed?new RetainedStream(this,pos,neighbors,fresh.retainedUses()):null;
        if(streamed)fresh.streamRetainedDecorations();
        return new RetainedWorker(fresh.ordinarySource(this),stream);
    }

    @Override public Cohort begin(ChunkPos pos) throws IOException {
        Objects.requireNonNull(pos);
        return switch(kind) {
            case NOISE -> structures
                    ?FreshStockDecoration.withStructures(pos,noise,seed,level,source,surfaces,carvers,facts,
                            structureAssets.assets(),structureAssets.pools(),structureAssets.templates())
                    :FreshStockDecoration.withoutStructures(pos,noise,seed,level,source,surfaces,carvers,facts,
                            structureAssets==null?null:structureAssets.templates()).ordinaryUnstructuredFullOrder(guardedPreTerrainOwner());
            case FLAT -> ground!=null && UniformFlatGround.interior(pos) ? ground.begin(pos)
                    :flatLayerPhase!=null?FreshFlatDecoration.withLayerPhase(pos,seed,level,flat,surfaces,facts,structureAssets,flatLayerPhase)
                    :structures?FreshFlatDecoration.withStructures(pos,seed,level,flat,surfaces,facts,structureAssets)
                    :FreshFlatDecoration.withoutStructures(pos,seed,level,flat,surfaces,facts,
                            structureAssets==null?null:structureAssets.templates());
            case DEBUG -> new DebugCohort(pos,seed,level,FeatureFacts.open(facts),surfaces);
        };
    }

    private static final class DebugCohort implements Cohort {
        private final List<ChunkPos> positions;
        private final long seed;
        private final NoiseTerrain.Level level;
        private final FeatureFacts facts;
        private final SurfaceAssets surfaces;
        private final NoiseTerrain.Chunk empty;
        private final Map<ChunkPos,FeatureRegion.Chunk> chunks=new java.util.HashMap<>();
        private int next;
        private boolean closed;

        DebugCohort(ChunkPos center,long seed,NoiseTerrain.Level level,FeatureFacts facts,SurfaceAssets surfaces) {
            positions=FeatureDependencyPlan.window(center,1); this.seed=seed; this.level=level;
            this.facts=facts;this.surfaces=surfaces;empty=DebugWorldGeneration.terrain(level);
            int limit=30_000_000>>4;
            for(var p:positions) {
                if(p.x() < -limit || p.x() >= limit || p.z() < -limit || p.z() >= limit)
                    throw new IllegalArgumentException("debug neighborhood outside the world");
                if(DebugWorldGeneration.hasDisplayEntities(p))
                    throw new UnsupportedOperationException("debug entity grid requires entity generation");
            }
        }
        @Override public ChunkPos nextDecoration(){return closed||next==positions.size()?null:positions.get(next);}
        @Override public boolean advance() {
            if(closed||next==positions.size()) return false;
            var pos=positions.get(next);
            try{
                var local=FeatureDependencyPlan.window(pos,1).stream()
                        .map(p->chunks.computeIfAbsent(p,ignored->new FeatureRegion.Chunk(empty))).toList();
                var region=FeatureRegion.withRetainedBiomes(pos.x(),pos.z(),facts,local,seed,
                        (x,y,z)->"minecraft:plains",surfaces,-63,384);
                DebugWorldGeneration.place(region,pos);
                next++;
                return true;
            }catch(RuntimeException error){closed=true;chunks.clear();throw error;}
        }
        @Override public Optional<Map<ChunkPos,FreshStockDecoration.Column>> take() {
            if(closed||next!=positions.size()) return Optional.empty();
            closed=true;
            var registry=VanillaWorldRegistries.v26_4_1().biomes();
            int plains=registry.decode(new StringTag("minecraft:plains"));
            var quarts=java.util.stream.IntStream.range(0,level.height()>>4)
                    .mapToObj(i->new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,registry.size(),plains)).toList();
            var result=new LinkedHashMap<ChunkPos,FreshStockDecoration.Column>();
            for(var p:positions) {
                var neighbors=new LinkedHashMap<ChunkPos,List<RuntimePalette>>();
                for(var n:FeatureDependencyPlan.window(p,1)) neighbors.put(n,quarts);
                result.put(p,FeatureRegion.debugHandoff(p,chunks.get(p),seed,neighbors));
            }
            chunks.clear();
            return Optional.of(Map.copyOf(result));
        }
    }

    private static CompoundTag compound(Tag tag) {
        if(tag instanceof CompoundTag c) return c;
        throw new IllegalArgumentException("expected generation compound");
    }
    private static String string(Tag tag) {
        if(tag instanceof StringTag s) return ClimateRouter.qualified(s.value());
        throw new IllegalArgumentException("expected generation identifier");
    }
    private static long longValue(Tag tag) {
        if(tag instanceof LongTag n) return n.value();
        if(tag instanceof IntTag n) return n.value();
        throw new IllegalArgumentException("expected generation seed");
    }
    private static boolean flag(Tag tag,boolean fallback) {
        if(tag==null) return fallback;
        if(tag instanceof ByteTag b) return b.value()!=0;
        if(tag instanceof IntTag n) return n.value()!=0;
        throw new IllegalArgumentException("expected generation flag");
    }
    private static Object tree(Tag tag) {
        return switch(tag) {
            case StringTag s -> s.value();
            case ByteTag b -> b.value()!=0;
            case ShortTag n -> (long)n.value();
            case IntTag n -> (long)n.value();
            case LongTag n -> n.value();
            case FloatTag n -> (double)n.value();
            case DoubleTag n -> n.value();
            case ListTag l -> l.elements().stream().map(StockWorldGeneration::tree).toList();
            case CompoundTag c -> {
                var map=new LinkedHashMap<String,Object>();
                c.children().forEach((k,v)->map.put(k,tree(v)));
                yield map;
            }
            case null, default -> throw new IllegalArgumentException("unsupported generation value");
        };
    }
}
