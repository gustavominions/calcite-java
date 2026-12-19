package calcite.world;

import calcite.wire.NbtCodec.StringTag;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Detached flat-world terrain and feature generation with structures disabled. */
public final class FreshFlatDecoration implements StockWorldGeneration.Cohort {
    private final ChunkPos center;
    private final long seed;
    private final NoiseTerrain.Level level;
    private final FlatWorldSettings settings;
    private final SurfaceAssets surfaces;
    private final FeatureFacts facts;
    private final FlatStockDecorator decorator;
    private final List<ChunkPos> passes,terrainPlan;
    private final List<RuntimePalette> biomeSections;
    private final Map<ChunkPos,FeatureRegion.Chunk> chunks=new HashMap<>();
    private int terrainNext,next;
    private boolean closed;

    public static FreshFlatDecoration withoutStructures(ChunkPos center,long seed,NoiseTerrain.Level level,
            FlatWorldSettings settings,SurfaceAssets surfaces,Path featureFacts) throws IOException {
        return new FreshFlatDecoration(center,seed,level,settings,surfaces,FeatureFacts.open(featureFacts));
    }

    private FreshFlatDecoration(ChunkPos center,long seed,NoiseTerrain.Level level,FlatWorldSettings settings,
                                SurfaceAssets surfaces,FeatureFacts facts) {
        this.center=Objects.requireNonNull(center); this.seed=seed; this.level=Objects.requireNonNull(level);
        this.settings=Objects.requireNonNull(settings); this.surfaces=Objects.requireNonNull(surfaces); this.facts=facts;
        passes=FeatureDependencyPlan.passes(center,1);
        int limit=30_000_000>>4;
        var required=FeatureDependencyPlan.terrainFor(passes);
        for(var pos:required) {
            if(pos.x() < -limit+1 || pos.x() >= limit-1 || pos.z() < -limit+1 || pos.z() >= limit-1)
                throw new IllegalArgumentException("flat feature cohort crosses the world boundary");
        }
        var ordered=new ArrayList<>(required);
        ordered.sort(Comparator.comparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z));
        terrainPlan=List.copyOf(ordered);
        var registry=VanillaWorldRegistries.v26_4_1().biomes();
        int id=registry.decode(new StringTag(settings.biome()));
        biomeSections=java.util.stream.IntStream.range(0,level.height()>>4)
                .mapToObj(i->new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,registry.size(),id)).toList();
        decorator=new FlatStockDecorator(settings,facts,level);
    }

    /** Run one decoration pass. A failed pass closes the cohort. */
    public boolean advance() {
        if(closed||next==passes.size()) return false;
        try {
            if(terrainNext<terrainPlan.size()) {
                chunks.put(terrainPlan.get(terrainNext++),new FeatureRegion.Chunk(settings.terrain(level,true)));
                return true;
            }
            var pos=passes.get(next);
            var local=FeatureDependencyPlan.window(pos,1).stream().map(chunks::get).toList();
            var region=FeatureRegion.withRetainedBiomes(pos.x(),pos.z(),facts,local,seed,
                    (x,y,z)->settings.biome(),surfaces,-63,384);
            decorator.decorate(region,pos.x(),pos.z(),seed,settings.biome(),step->{});
            if(!region.poiChanges().isEmpty()) throw new UnsupportedOperationException("flat feature cohort contains POI edits");
            next++;
            return true;
        } catch(RuntimeException error) {
            closed=true; chunks.clear(); throw error;
        }
    }

    /** Return the center 3×3 after every contributing pass, with pending ticks retained. */
    public Optional<Map<ChunkPos,FreshStockDecoration.Column>> take() {
        if(closed||next!=passes.size()) return Optional.empty();
        try {
            var result=new LinkedHashMap<ChunkPos,FreshStockDecoration.Column>();
            for(var pos:FeatureDependencyPlan.window(center,1)) {
                var neighbors=new LinkedHashMap<ChunkPos,List<RuntimePalette>>();
                for(var p:FeatureDependencyPlan.window(pos,1)) neighbors.put(p,biomeSections);
                var body=FeatureRegion.handoff(pos,chunks.get(pos),seed,neighbors);
                result.put(pos,new FreshStockDecoration.Column(body.terrain(),body.ticks()));
            }
            closed=true; chunks.clear();
            return Optional.of(Map.copyOf(result));
        } catch(RuntimeException error) {
            closed=true; chunks.clear(); throw error;
        }
    }
}
