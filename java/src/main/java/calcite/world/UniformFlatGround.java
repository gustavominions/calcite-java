package calcite.world;

import calcite.wire.NbtCodec.StringTag;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Calx flat_dimension/generate_flat: a uniform Overworld owns one adjusted ground;
 * materialized columns, unlike the template, are mutable and must never be shared. */
final class UniformFlatGround {
    private final WorldChunk ground;
    private final StockWorldGeneration.FlatSpawnOrigin spawnOrigin;
    private final StockWorldGeneration.FlatPrecipitation precipitation;
    private final List<RuntimePalette.DiskData> quarts;
    private final List<List<Integer>> post;
    private volatile FreshStockLighting.FlatLight light;
    private static final SavedChunkTicks.Queues EMPTY_TICKS=new SavedChunkTicks.Queues(List.of(),List.of());

    static boolean supports(FlatWorldSettings flat) {
        for(int state:flat.originalLayers())
            if(BlockEntityStates.hasBlockEntity(state)||StockPoiStates.type(state)>=0)return false;
        return true;
    }

    static boolean interior(ChunkPos p) {
        // At most eight decreasing ranks, two chunks per hop, plus the result and terrain halos.
        // Keep the existing full dependency-plan boundary check for its narrow outer band.
        int bound=(30_000_000>>4)-19;
        return p.x()>=-bound && p.x()<bound && p.z()>=-bound && p.z()<bound;
    }

    UniformFlatGround(FlatWorldSettings flat,NoiseTerrain.Level level) {
        this(flat,level,false);
    }

    /** Explicit heightmap-only A/B of the same actual flat cohort owner. */
    UniformFlatGround(FlatWorldSettings flat,NoiseTerrain.Level level,boolean nativeHeights) {
        var props=ChunkProperties.vanilla26_4_1();
        var biomes=VanillaWorldRegistries.v26_4_1().biomes();
        int biome=biomes.decode(new StringTag(flat.biome()));
        ground=new WorldChunk(level.minY(),level.height()>>4,props,biome,nativeHeights);
        // Native FlatWorld.layered_lit sets a whole layer on the air-seeded chunk.
        // In particular a fully solid section still has the unused air wire slot.
        int[] layers=flat.adjustedLayers();
        for(int row=0;row<Math.min(layers.length,level.height());row++){
            int state=layers[row];
            if(state!=0)for(int x=0;x<16;x++)for(int z=0;z<16;z++)
                ground.setBlock(x,level.minY()+row,z,state);
        }
        // Keep all six maps at the same terrain cut as TerrainHandoff.assemble.
        var column=flat.column(level,true);
        var heights=new BitStorage(32-Integer.numberOfLeadingZeros(level.height()),256);
        for(int i=0;i<256;i++)heights.set(i,column.worldSurface()-level.minY());
        ground.setHeightWords(WorldChunk.Heightmap.WORLD_SURFACE_WG,heights.words());
        for(int i=0;i<256;i++)heights.set(i,column.oceanFloor()-level.minY());
        ground.setHeightWords(WorldChunk.Heightmap.OCEAN_FLOOR_WG,heights.words());
        ground.primeHeightmaps(java.util.Set.of(WorldChunk.Heightmap.WORLD_SURFACE,WorldChunk.Heightmap.OCEAN_FLOOR,
                WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES));
        spawnOrigin=new StockWorldGeneration.FlatSpawnOrigin(ground.minY(),ground.maxYExclusive(),
                ground.height(WorldChunk.Heightmap.WORLD_SURFACE,0,0),java.util.Arrays.copyOf(layers,Math.min(layers.length,level.height())));
        precipitation=new StockWorldGeneration.FlatPrecipitation(ground.height(WorldChunk.Heightmap.MOTION_BLOCKING,0,0),biome);
        quarts=java.util.Collections.nCopies(level.height()>>4,
                new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,biomes.size(),biome).pack());
        post=java.util.Collections.nCopies(level.height()>>4,List.of());
    }

    boolean matchesDryBlocks(WorldChunk column){return column.matchesFlatBlocks(ground);}
    StockWorldGeneration.FlatSpawnOrigin spawnOrigin(WorldChunk column){
        return matchesDryBlocks(column)?spawnOrigin:null;
    }

    StockWorldGeneration.FlatPrecipitation precipitation(WorldChunk column){
        return matchesDryBlocks(column)?precipitation:null;
    }

    boolean matches(FreshStockDecoration.Column column){
        var terrain=column.terrain();
        return terrain.uniformOwner()==this&&terrain.column().matchesUniformGround(ground)
                &&column.blockEntities().isEmpty()&&column.entities().isEmpty()&&column.pois().isEmpty()
                &&column.ticks().blocks().isEmpty()&&column.ticks().fluids().isEmpty()
                &&LegacyProtoCompletion.emptyStructures(column.structures())
                &&terrain.postProcessing().stream().allMatch(List::isEmpty);
    }

    /** Publish at most one exact settled light snapshot, not a mutable light engine. */
    FreshStockLighting.FlatLight cachedLight(java.util.function.Supplier<FreshStockLighting.FlatLight> build){
        var got=light;
        if(got!=null)return got;
        synchronized(this){
            if(light==null)light=build.get();
            return light;
        }
    }

    WorldLighting.HorizontalRows lightRows(){
        var current=light;
        return current==null?FreshStockLighting.flatReferenceRows(this):current.rows;
    }

    StockWorldGeneration.Cohort begin(ChunkPos center) {
        return new StockWorldGeneration.Cohort() {
            private final List<ChunkPos> positions=FeatureDependencyPlan.window(center,1);
            private final Map<ChunkPos,FreshStockDecoration.Column> bodies=new HashMap<>();
            private int next;

            public boolean advance() {
                if(next>=positions.size())return false;
                var pos=positions.get(next);
                bodies.put(pos,new FreshStockDecoration.Column(TerrainHandoff.uniformGround(pos,UniformFlatGround.this,ground,quarts,post),EMPTY_TICKS));
                next++;
                return true;
            }
            public Optional<Map<ChunkPos,FreshStockDecoration.Column>> take() {
                if(next!=positions.size())return Optional.empty();
                next++;
                var result=Map.copyOf(bodies);
                bodies.clear();
                return Optional.of(result);
            }
        };
    }
}
