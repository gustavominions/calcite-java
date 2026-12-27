package calcite.world;

import calcite.wire.NbtCodec.StringTag;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Calx flat_dimension/generate_flat: a uniform Overworld owns one adjusted ground;
 * materialized columns, unlike the template, are mutable and must never be shared. */
final class UniformFlatGround {
    private final NoiseTerrain.Chunk terrain;
    private final List<RuntimePalette> quarts;
    private final long seed;
    private static final SavedChunkTicks.Queues EMPTY_TICKS=new SavedChunkTicks.Queues(List.of(),List.of());

    static boolean supports(FlatWorldSettings flat,NoiseTerrain.Level level) {
        int[] layers=flat.originalLayers();
        for(int state:layers)
            if(BlockEntityStates.hasBlockEntity(state)||StockPoiStates.type(state)>=0)return false;
        // FlatWorld.layered_lit inserts into an air-seeded palette. The generic terrain
        // handoff compacts one non-air state filling a whole section to a singleton.
        // Don't select this path when both wire encodings would not be identical.
        for(int base=0;base+16<=Math.min(level.height(),layers.length);base+=16){
            if(layers[base]==0)continue;
            int end=base+1;while(end<base+16 && layers[end]==layers[base])end++;
            if(end==base+16)return false;
        }
        return true;
    }

    static boolean interior(ChunkPos p) {
        // At most eight decreasing ranks, two chunks per hop, plus the result and terrain halos.
        // Keep the existing full dependency-plan boundary check for its narrow outer band.
        int bound=(30_000_000>>4)-19;
        return p.x()>=-bound && p.x()<bound && p.z()>=-bound && p.z()<bound;
    }

    UniformFlatGround(FlatWorldSettings flat,NoiseTerrain.Level level,long seed) {
        terrain=flat.terrain(level,true);
        var biomes=VanillaWorldRegistries.v26_4_1().biomes();
        var palette=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,biomes.size(),biomes.decode(new StringTag(flat.biome())));
        // Private palettes are read only by TerrainHandoff; the live block and biome palettes are new for each slot.
        quarts=java.util.Collections.nCopies(level.height()>>4,palette);
        this.seed=seed;
    }

    StockWorldGeneration.Cohort begin(ChunkPos center) {
        return new StockWorldGeneration.Cohort() {
            private final List<ChunkPos> positions=FeatureDependencyPlan.window(center,1);
            private final Map<ChunkPos,FreshStockDecoration.Column> bodies=new HashMap<>();
            private int next;

            public boolean advance() {
                if(next>=positions.size())return false;
                var pos=positions.get(next);
                var neighbors=new HashMap<ChunkPos,List<RuntimePalette>>();
                for(var at:FeatureDependencyPlan.window(pos,1))neighbors.put(at,quarts);
                bodies.put(pos,new FreshStockDecoration.Column(TerrainHandoff.assemble(pos,terrain,seed,neighbors),EMPTY_TICKS));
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
