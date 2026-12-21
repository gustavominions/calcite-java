package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
    private final NoiseTerrain.Level level;
    private final ClimateBiomeSource.Resolver biomes;
    private final CarverTerrain terrain;
    private final StructureAssets assets;
    private final StructureStarts starts;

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
        this.level=Objects.requireNonNull(level,"level");
        Objects.requireNonNull(source,"biome source");
        Objects.requireNonNull(surfaces,"surface assets");
        terrain=new CarverTerrain(surfaces,Objects.requireNonNull(carvers,"carver assets"),settings,seed,source,null,null);
        biomes=source.resolver(new ClimateRouter(settings,seed));
        this.assets=assets;
        starts=assets==null?null:new StructureStarts(surfaces,assets,new StructurePlacements(assets,settings,seed,source),
                seed,settings,level,source,pools);
    }

    FreshWorldTerrain withNoiseMemo(StockNoiseMemo memo) {
        terrain.withNoiseMemo(memo);
        return this;
    }

    /** Generate starts and references before applying their density contribution to the surface and carvers. */
    public Column generate(ChunkPos position) {
        requireBounds(position);
        var quarts=biomes.quartPalettes(position,level.minY(),level.height());
        return generate(position,quarts);
    }

    private Column generate(ChunkPos position,List<RuntimePalette> quarts) {
        StructureReferences refs=starts==null?null:new StructureReferences(assets,starts,position.x(),position.z());
        var filled=terrain(position,refs);
        var held=new LinkedHashMap<String,Tag>();
        if(starts!=null) for(var start:starts.startsAt(position.x(),position.z())) {
            var fields=new LinkedHashMap<String,Tag>(start.tag().children());
            fields.put("id",new StringTag(start.id()));
            held.put(start.id(),new CompoundTag(fields));
        }
        var structures=new LinkedHashMap<String,Tag>();
        structures.put("starts",new CompoundTag(held));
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

    private NoiseTerrain.Chunk terrain(ChunkPos position,StructureReferences refs) {
        var adjustment=refs==null?null:refs.adjustment();
        return terrain.chunk(position.x(),position.z(),level,
                adjustment==null||adjustment.affected()==null?null:adjustment::value);
    }

    /** Whether this column needs structure placement or terrain adaptation in a fresh cohort. */
    boolean hasStructureInfluence(ChunkPos position) {
        requireBounds(position);
        if(starts==null) return false;
        if(!starts.startsAt(position.x(),position.z()).isEmpty()) return true;
        return !new StructureReferences(assets,starts,position.x(),position.z()).saved().children().isEmpty();
    }

    StockStructurePlacement placement(ChunkPos position,StockStructureTemplates templates,FeatureFacts facts,FeatureRegion region) {
        requireBounds(position);
        if(starts==null) throw new IllegalStateException("structure generation is disabled");
        return new StockStructurePlacement(assets,starts,templates,facts,region,position,seed);
    }

    StockStructurePlacement detachedPlacement(ChunkPos position,StockStructureTemplates templates,FeatureFacts facts,FeatureRegion region) {
        requireBounds(position);
        if(starts==null) throw new IllegalStateException("structure generation is disabled");
        return new StockStructurePlacement(assets,starts.placementView(),templates,facts,region,position,seed);
    }

    CompoundTag savedStructures(ChunkPos position) {
        requireBounds(position);
        if(starts==null) throw new IllegalStateException("structure generation is disabled");
        var held=new LinkedHashMap<String,Tag>();
        for(var start:starts.startsAt(position.x(),position.z())) {
            var fields=new LinkedHashMap<String,Tag>(start.tag().children());
            fields.put("id",new StringTag(start.id()));
            held.put(start.id(),new CompoundTag(fields));
        }
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("starts",new CompoundTag(held));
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
