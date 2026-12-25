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
import java.util.function.BiConsumer;

/**
 * Detached rank-prefix batching for fresh structure-free regions, with guarded history joins for stock Overworld biomes. Does not read or publish a save. Not for resumptions or structure placement.
 * Experimental benchmark only; not linked to the server. Confined to one generation worker.
 */
final class FreshUnstructuredBatch {
    private record Prefix(ChunkPos column, ChunkPos lastWriter) {}
    record Jobs(int terrain, int decoration, int snapshots) {}
    record Residency(int peakBodies,int liveAfterLastPass,long sumBodiesAfterPasses,int passes,int retired) {}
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
    private final List<List<ChunkPos>> retireAfter;
    private int peakBodies,liveAfterLastPass,retired;
    private long sumBodiesAfterPasses;
    private int terrainNext, decorationNext;
    private boolean closed;

    private final OverworldBatchHistories histories;
    private final CarverAssets carvers;
    private final ClimateBiomeSource source;
    private final StockStructureTemplates templates;
    private final Map<Prefix,List<ChunkPos>> owners=new HashMap<>();
    private final Map<ChunkPos,Integer> lastPassIndex=new HashMap<>();

    static FreshUnstructuredBatch overworld(List<ChunkPos> centers,long seed,NoiseTerrain.Level level,
            SurfaceAssets surfaces,CarverAssets carvers,Path facts,StockStructureTemplates templates)throws IOException {
        return overworld(centers,seed,level,surfaces,carvers,FeatureFacts.open(facts),templates);
    }

    static FreshUnstructuredBatch overworld(List<ChunkPos> centers,long seed,NoiseTerrain.Level level,
            SurfaceAssets surfaces,CarverAssets carvers,FeatureFacts facts,StockStructureTemplates templates)throws IOException {
        var source=ClimateBiomeSource.read(Map.of("type","minecraft:multi_noise","preset","minecraft:overworld"));
        return new FreshUnstructuredBatch(centers,"minecraft:overworld",seed,level,source,surfaces,carvers,facts,templates);
    }

    OverworldBatchHistories.Stats historyStats(){ return histories==null?null:histories.stats(); }

    static FreshUnstructuredBatch end(List<ChunkPos> requested,long seed,SurfaceAssets surfaces,
            CarverAssets carvers,Path facts,StockStructureTemplates templates)throws IOException {
        var source=ClimateBiomeSource.read(Map.of("type","minecraft:the_end"));
        return new FreshUnstructuredBatch(requested,"minecraft:end",seed,new NoiseTerrain.Level(0,256),
                source,surfaces,carvers,FeatureFacts.open(facts),templates);
    }

    static FreshUnstructuredBatch fixedPlainsSmokeTest(List<ChunkPos> requested,long seed,SurfaceAssets surfaces,
            CarverAssets carvers,Path facts,StockStructureTemplates templates)throws IOException {
        var source=ClimateBiomeSource.read(Map.of("type","minecraft:fixed","biome","minecraft:plains"));
        return new FreshUnstructuredBatch(requested,"minecraft:overworld",seed,new NoiseTerrain.Level(-32,32),
                source,surfaces,carvers,FeatureFacts.open(facts),templates);
    }

    private FreshUnstructuredBatch(List<ChunkPos> requested, String settingName, long seed, NoiseTerrain.Level level,
                           ClimateBiomeSource source, SurfaceAssets surfaces, CarverAssets carvers,
                           FeatureFacts featureFacts, StockStructureTemplates featureTemplates) throws IOException {
        this.carvers=carvers; this.source=source; this.templates=featureTemplates;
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
        facts=Objects.requireNonNull(featureFacts);
        // Without templates a standalone cohort rejects even a distant unresolved entity.
        // Require the existing verified template source instead of changing that refusal.
        Objects.requireNonNull(featureTemplates);
        terrain=new CarverTerrain(surfaces,carvers,settingName,seed,source,null,null);
        var router=new ClimateRouter(settingName,seed);
        biomes=source.resolver(router);
        histories=source.multiNoise()?new OverworldBatchHistories(centers,level,terrain,
                ()->new CarverTerrain(surfaces,carvers,settingName,seed,source,null,null),biomes):null;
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
                if(histories!=null)owners.computeIfAbsent(prefix,k->new ArrayList<>()).add(center);
                if (allPrefixes.add(prefix))
                    atWriter.computeIfAbsent(last,ignored->new ArrayList<>()).add(prefix);
            }
            outputs.put(center,List.copyOf(required));
        }

        var order=Comparator.comparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z);
        passes=allPasses.stream().sorted(Comparator.comparingInt(FeatureDependencyPlan::rank).thenComparing(order)).toList();
        var passIndex=new HashMap<ChunkPos,Integer>();
        for(int i=0;i<passes.size();i++)passIndex.put(passes.get(i),i);
        for(var c:centers) lastPassIndex.put(c,passIndex.get(FeatureDependencyPlan.passes(c,1).getLast()));
        terrainPlan=FeatureDependencyPlan.terrainFor(passes).stream().sorted(order).toList();

        // FeatureRegion only reads its explicit nine-column local array; wider
        // biome zoom accesses retained quart palettes, not mutable terrain bodies.
        // Every snapshot capture is a column within its writer's own window and
        // materializes a detached WorldChunk plus copied marks and sidecars.
        // A position can therefore be discarded immediately after its final
        // window AND prefix capture, independent of whether any lanes refused.
        var lastUse=new HashMap<ChunkPos,Integer>();
        var retirement=new ArrayList<List<ChunkPos>>(passes.size());
        for(int i=0;i<passes.size();i++) {
            var at=passes.get(i);
            for(var p:FeatureDependencyPlan.window(at,1))lastUse.put(p,i);
            for(var cap:atWriter.getOrDefault(at,List.of())) {
                if(lastUse.getOrDefault(cap.column(),-1)!=i)
                    throw new IllegalStateException("capture lies outside writer window");
            }
            retirement.add(new ArrayList<>());
        }
        if(!lastUse.keySet().equals(new HashSet<>(terrainPlan)))
            throw new IllegalStateException("terrain residency plan does not cover every body");
        lastUse.forEach((pos,end)->retirement.get(end).add(pos));
        retireAfter=retirement.stream().map(List::copyOf).toList();
        int limit=30_000_000>>4;
        for (var pos : terrainPlan) {
            if (pos.x() < -limit+1 || pos.x() >= limit-1 || pos.z() < -limit+1 || pos.z() >= limit-1)
                throw new IllegalArgumentException("feature cohort crosses the world boundary");
        }
        jobs=new Jobs(terrainPlan.size(),passes.size(),allPrefixes.size());
    }

    Jobs jobs() { return jobs; }
    Residency residency() { return new Residency(peakBodies,liveAfterLastPass,
            sumBodiesAfterPasses,decorationNext,retired); }

    private void retirePass(int passIndex) {
        for(var pos:retireAfter.get(passIndex)) if(chunks.remove(pos)!=null)retired++;
        liveAfterLastPass=chunks.size();
        sumBodiesAfterPasses+=liveAfterLastPass;
    }

    boolean advance() {
        if (closed) return false;
        try {
            if (terrainNext<terrainPlan.size()) {
                var at=terrainPlan.get(terrainNext++);
                var base=histories==null?new FeatureRegion.Chunk(terrain.chunk(at.x(),at.z(),level)):histories.terrain(at);
                if(base!=null) {
                    chunks.put(at,base);
                    peakBodies=Math.max(peakBodies,chunks.size());
                }
                return true;
            }
            if (decorationNext==passes.size()) {
                if(!chunks.isEmpty())throw new IllegalStateException("unreleased terrain bodies");
                return false;
            }
            var at=passes.get(decorationNext++);
            if(histories!=null&&!histories.beginPass(at)) {
                retirePass(decorationNext-1);
                return true;
            }
            var neighbors=FeatureDependencyPlan.window(at,1);
            var local=neighbors.stream().map(p->Objects.requireNonNull(chunks.get(p),
                    "missing terrain body for planned pass")).toList();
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
                if(histories==null) {
                    for(var near:FeatureDependencyPlan.window(pos,1)) halo.put(near,quart(near));
                } else {
                    // All surviving owners of this prefix previously participated in
                    // the column's own pass; it compared every one of these quarts.
                    var owner=owners.get(capture).stream().filter(c->!histories.refused(c)).findFirst();
                    if(owner.isEmpty())continue;
                    for(var near:FeatureDependencyPlan.window(pos,1)) halo.put(near,histories.savedQuart(owner.get(),near));
                }
                var chunk=chunks.get(pos);
                var prepared=FeatureRegion.handoffPrepared(pos,chunk,seed,halo);
                var column=new FreshStockDecoration.Column(prepared.terrain(),prepared.ticks());
                snapshots.put(capture,new FreshStockDecoration.Column(column.terrain(),column.ticks(),column.structures(),
                        FeatureRegion.blockEntityTags(chunk),FeatureRegion.entityTags(pos,chunk),chunk.savedPois()));
            }
            retirePass(decorationNext-1);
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
            chunks.clear();
            if(histories!=null) histories.release();
            var fallback=histories==null?null:StockTerrainMemo.bounded(false);
            for (var center : centers) {
                result.put(center,lightOne(center,sky,codec,gameTimes.get(center),fallback));
            }
            return Map.copyOf(result);
        } finally {
            clear();
        }
    }

    private FreshStockLighting.Generated lightOne(ChunkPos center,boolean sky,SavedChunkTicks codec,
                                                 long gameTime,StockTerrainMemo fallback) {
        if(histories!=null&&histories.refused(center)) {
            var one=FreshStockDecoration.withoutStructures(center,settings.name(),seed,level,source,
                    surfaces,carvers,facts,templates).withStockTerrainMemo(fallback);
            while(one.advance()) {}
            return FreshStockLighting.finish(center,one.take().orElseThrow(),sky,codec,gameTime);
        }
        var halo=new LinkedHashMap<ChunkPos,FreshStockDecoration.Column>();
        for(var key:outputs.get(center)) halo.put(key.column(),Objects.requireNonNull(snapshots.get(key)));
        return FreshStockLighting.finish(center,halo,sky,codec,gameTime);
    }

    /**
     * Publish detached values to the caller as soon as a center is final on the input snapshot.
     * The callback is not live admission or a storage transaction. If the receiver throws,
     * already delivered centers are not rolled back and the batch cannot be resumed.
     */
    void generate(boolean sky,SavedChunkTicks codec,Map<ChunkPos,Long> gameTimes,
                  BiConsumer<ChunkPos,FreshStockLighting.Generated> ready) {
        generate(sky,codec,gameTimes,ready,false);
    }

    /** Latency control: finish the first requested center independently and reuse its exact terrain transitions. */
    void generateAnchorFirst(boolean sky,SavedChunkTicks codec,Map<ChunkPos,Long> gameTimes,
                             BiConsumer<ChunkPos,FreshStockLighting.Generated> ready) {
        if(histories==null)throw new IllegalArgumentException("anchor variant requires the stock Overworld experiment");
        generate(sky,codec,gameTimes,ready,true);
    }

    private void generate(boolean sky,SavedChunkTicks codec,Map<ChunkPos,Long> gameTimes,
                          BiConsumer<ChunkPos,FreshStockLighting.Generated> ready,boolean anchor) {
        if(closed||terrainNext!=0||decorationNext!=0)throw new IllegalStateException("batch already started");
        if(!gameTimes.keySet().equals(outputs.keySet()))throw new IllegalArgumentException("missing batch center times");
        var times=Map.copyOf(gameTimes);
        Objects.requireNonNull(ready);
        var pending=new ArrayList<>(centers);
        var fallback=histories==null?null:StockTerrainMemo.bounded(false);
        try {
            if(anchor) {
                var first=pending.removeFirst();
                var one=FreshStockDecoration.withoutStructures(first,settings.name(),seed,level,source,
                        surfaces,carvers,facts,templates).withStockTerrainMemo(fallback);
                while(one.advance()) {}
                var value=FreshStockLighting.finish(first,one.take().orElseThrow(),sky,codec,times.get(first));
                histories.omitDeliveredAnchor(first,fallback);
                ready.accept(first,value);
            }
            while(!pending.isEmpty()&&advance()) {
                for(var it=pending.iterator();it.hasNext();) {
                    var c=it.next();
                    // Projection onto an individual lane preserves the canonical rank/x/z pass order.
                    // After its own last pass there are no more terrain or quart comparisons which
                    // could invalidate this lane. All nine prefix captures ran inside advance().
                    if((histories!=null&&histories.refused(c))||decorationNext>lastPassIndex.get(c)) {
                        var row=lightOne(c,sky,codec,times.get(c),fallback);
                        it.remove();
                        ready.accept(c,row);
                    }
                }
            }
            if(!pending.isEmpty())throw new IllegalStateException("incomplete rank-prefix outputs");
        } finally {
            clear();
        }
    }

    private List<RuntimePalette> quart(ChunkPos pos) {
        if(histories!=null)return histories.quart(pos);
        return quarts.computeIfAbsent(pos,p->biomes.quartPalettes(p,level.minY(),level.height()));
    }

    private String biome(int x,int y,int z) {
        var palette=quart(new ChunkPos(x>>2,z>>2)).get((y-(level.minY()>>2))>>2);
        int id=palette.get(x&3,y&3,z&3);
        return ((StringTag)VanillaWorldRegistries.v26_4_1().biomes().encode(id)).value();
    }

    private void clear() {
        closed=true;
        if(histories!=null)histories.release();
        chunks.clear();
        quarts.clear();
        snapshots.clear();
    }
}
