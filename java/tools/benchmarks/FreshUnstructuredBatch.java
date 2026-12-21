package calcite.world;

import calcite.wire.NbtCodec.StringTag;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Detached rank-prefix batching for fresh, structure-free regions with history-independent
 * biomes. Does not read or publish a save. Not for resumptions or structure placement.
 * Experimental benchmark only; not linked to the server. Confined to one generation worker.
 */
final class FreshUnstructuredBatch {
    private record Prefix(ChunkPos column, ChunkPos lastWriter) {}
    record Jobs(int terrain, int decoration, int snapshots) {}
    private final long seed;
    private final NoiseTerrain.Level level;
    private final SurfaceAssets surfaces;
    private final SurfaceAssets.Settings settings;
    private final FeatureFacts facts;
    private final CarverTerrain terrain;
    private final ClimateBiomeSource.Resolver biomes;
    private final StockDecorator decorator;
    private final List<ChunkPos> centers, terrainPlan, passes;
    private final Map<ChunkPos, List<Prefix>> outputs = new LinkedHashMap<>();
    private final Map<ChunkPos, List<Prefix>> atWriter = new HashMap<>();
    private final Map<ChunkPos, FeatureRegion.Chunk> chunks = new HashMap<>();
    private final Map<ChunkPos, List<RuntimePalette>> quarts = new HashMap<>();
    private final Map<Prefix, FreshStockDecoration.Column> snapshots = new HashMap<>();
    private final Jobs jobs;
    private int terrainNext, decorationNext;
    private boolean closed;

    static FreshUnstructuredBatch end(List<ChunkPos> requested,long seed,SurfaceAssets surfaces,
            CarverAssets carvers,Path facts,StockStructureTemplates templates)throws IOException {
        var source=ClimateBiomeSource.read(Map.of("type","minecraft:the_end"));
        return new FreshUnstructuredBatch(requested,"minecraft:end",seed,new NoiseTerrain.Level(0,256),
                source,surfaces,carvers,facts,templates);
    }

    static FreshUnstructuredBatch fixedPlainsSmokeTest(List<ChunkPos> requested,long seed,SurfaceAssets surfaces,
            CarverAssets carvers,Path facts,StockStructureTemplates templates)throws IOException {
        var source=ClimateBiomeSource.read(Map.of("type","minecraft:fixed","biome","minecraft:plains"));
        return new FreshUnstructuredBatch(requested,"minecraft:overworld",seed,new NoiseTerrain.Level(-32,32),
                source,surfaces,carvers,facts,templates);
    }

    private FreshUnstructuredBatch(List<ChunkPos> requested, String settingName, long seed, NoiseTerrain.Level level,
                           ClimateBiomeSource source, SurfaceAssets surfaces, CarverAssets carvers,
                           Path featureFacts, StockStructureTemplates featureTemplates) throws IOException {
        if (source.multiNoise())
            throw new IllegalArgumentException("batch requires history-independent biome queries");
        centers = List.copyOf(requested);
        if (centers.isEmpty() || centers.size() > 25 || new HashSet<>(centers).size() != centers.size())
            throw new IllegalArgumentException("expected 1 to 25 distinct fresh centers");
        int minX=Integer.MAX_VALUE, minZ=Integer.MAX_VALUE, maxX=Integer.MIN_VALUE, maxZ=Integer.MIN_VALUE;
        for (var center : centers) {
            minX=Math.min(minX,center.x()); minZ=Math.min(minZ,center.z());
            maxX=Math.max(maxX,center.x()); maxZ=Math.max(maxZ,center.z());
        }
        if ((long)maxX-minX > 4 || (long)maxZ-minZ > 4)
            throw new IllegalArgumentException("batch centers must fit within 5 by 5 chunks");

        this.seed=seed;
        this.level=Objects.requireNonNull(level);
        this.surfaces=Objects.requireNonNull(surfaces);
        this.settings=surfaces.readSettings(settingName);
        facts=FeatureFacts.open(featureFacts);
        // Without templates a standalone cohort rejects even a distant unresolved entity.
        // Require the existing verified template source instead of changing that refusal.
        Objects.requireNonNull(featureTemplates);
        terrain=new CarverTerrain(surfaces,carvers,settingName,seed,source,null,null);
        var router=new ClimateRouter(settingName,seed);
        biomes=source.resolver(router);
        decorator=new StockDecorator(facts,source,router,
                new CarverProviders.Bounds(settings.minY(),settings.height(),settings.sea()),featureTemplates);

        var allPasses=new HashSet<ChunkPos>();
        var allPrefixes=new HashSet<Prefix>();
        for (var center : centers) {
            var ownPasses=new HashSet<>(FeatureDependencyPlan.passes(center,1));
            allPasses.addAll(ownPasses);
            var required=new ArrayList<Prefix>();
            for (var halo : FeatureDependencyPlan.window(center,1)) {
                ChunkPos last=null;
                for (var writer : FeatureDependencyPlan.window(halo,1)) {
                    if (ownPasses.contains(writer) &&
                            (last==null || FeatureDependencyPlan.rank(writer)>FeatureDependencyPlan.rank(last))) last=writer;
                }
                var prefix=new Prefix(halo,Objects.requireNonNull(last));
                required.add(prefix);
                if (allPrefixes.add(prefix))
                    atWriter.computeIfAbsent(last,ignored->new ArrayList<>()).add(prefix);
            }
            outputs.put(center,List.copyOf(required));
        }

        var order=Comparator.comparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z);
        passes=allPasses.stream().sorted(Comparator.comparingInt(FeatureDependencyPlan::rank).thenComparing(order)).toList();
        terrainPlan=FeatureDependencyPlan.terrainFor(passes).stream().sorted(order).toList();
        int limit=30_000_000>>4;
        for (var pos : terrainPlan) {
            if (pos.x() < -limit+1 || pos.x() >= limit-1 || pos.z() < -limit+1 || pos.z() >= limit-1)
                throw new IllegalArgumentException("feature cohort crosses the world boundary");
        }
        jobs=new Jobs(terrainPlan.size(),passes.size(),allPrefixes.size());
    }

    Jobs jobs() { return jobs; }

    boolean advance() {
        if (closed) return false;
        try {
            if (terrainNext<terrainPlan.size()) {
                var at=terrainPlan.get(terrainNext++);
                chunks.put(at,new FeatureRegion.Chunk(terrain.chunk(at.x(),at.z(),level)));
                return true;
            }
            if (decorationNext==passes.size()) return false;
            var at=passes.get(decorationNext++);
            var neighbors=FeatureDependencyPlan.window(at,1);
            var local=neighbors.stream().map(chunks::get).toList();
            var region=FeatureRegion.withRetainedBiomes(at.x(),at.z(),facts,local,seed,this::biome,
                    surfaces,settings.sea(),settings.height(),settings.legacy())
                    .withSkyLight(!settings.name().equals("minecraft:nether")&&!settings.name().equals("minecraft:end"));
            decorator.decorateRetained(region,at.x(),at.z(),seed,neighbors.stream().map(this::quart).toList());
            // All writers to one column lie within Chebyshev distance 2 of each other.
            // The downward closure therefore includes a rank prefix of its nine writers.
            // Capture that exact prefix, before extra passes from other cohorts can write it.
            for (var capture : atWriter.getOrDefault(at,List.of())) {
                var pos=capture.column();
                var halo=new LinkedHashMap<ChunkPos,List<RuntimePalette>>();
                for (var near : FeatureDependencyPlan.window(pos,1)) halo.put(near,quart(near));
                var chunk=chunks.get(pos);
                var prepared=FeatureRegion.handoffPrepared(pos,chunk,seed,halo);
                var column=new FreshStockDecoration.Column(prepared.terrain(),prepared.ticks());
                snapshots.put(capture,new FreshStockDecoration.Column(column.terrain(),column.ticks(),column.structures(),
                        FeatureRegion.blockEntityTags(chunk),FeatureRegion.entityTags(pos,chunk),chunk.savedPois()));
            }
            return true;
        } catch (RuntimeException error) {
            clear();
            throw error;
        }
    }

    /**
     * Complete lighting without exposing any shared, mutable halo column to callers.
     * The caller must still check each ticket, absence and save snapshot before publication.
     */
    Map<ChunkPos,FreshStockLighting.Generated> finish(boolean sky, SavedChunkTicks codec, Map<ChunkPos,Long> gameTimes) {
        if (closed || terrainNext!=terrainPlan.size() || decorationNext!=passes.size())
            throw new IllegalStateException("batch is not ready");
        if (!gameTimes.keySet().equals(outputs.keySet())) throw new IllegalArgumentException("missing batch center times");
        try {
            var result=new LinkedHashMap<ChunkPos,FreshStockLighting.Generated>();
            for (var center : centers) {
                var halo=new LinkedHashMap<ChunkPos,FreshStockDecoration.Column>();
                for (var key : outputs.get(center)) halo.put(key.column(),Objects.requireNonNull(snapshots.get(key)));
                result.put(center,FreshStockLighting.finish(center,halo,sky,codec,gameTimes.get(center)));
            }
            return Map.copyOf(result);
        } finally {
            clear();
        }
    }

    private List<RuntimePalette> quart(ChunkPos pos) {
        return quarts.computeIfAbsent(pos,p->biomes.quartPalettes(p,level.minY(),level.height()));
    }

    private String biome(int x,int y,int z) {
        var palette=quart(new ChunkPos(x>>2,z>>2)).get((y-(level.minY()>>2))>>2);
        int id=palette.get(x&3,y&3,z&3);
        return ((StringTag)VanillaWorldRegistries.v26_4_1().biomes().encode(id)).value();
    }

    private void clear() {
        closed=true;
        chunks.clear();
        quarts.clear();
        snapshots.clear();
    }
}
