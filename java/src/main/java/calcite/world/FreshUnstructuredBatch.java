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
import java.util.function.Function;

/**
 * Detached rank-prefix batching for fresh structure-free regions, with guarded history joins for stock Overworld biomes. Does not read or publish a save. Not for resumptions or structure placement.
 * Pure detached generation engine, confined to one worker. The stock owner can
 * expose an opt-in capability; no storage, scheduler or live holder is linked here.
 */
final class FreshUnstructuredBatch {
    private record Prefix(ChunkPos column, ChunkPos lastWriter) {}
    record Jobs(int terrain, int decoration, int snapshots) {}
    record AnchorReuse(int anchorTerrain,int anchorPasses,int reusedPasses,int otherPasses) {}
    private record Observation(ChunkPos pos,List<RuntimePalette> palettes) {}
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
    private final Map<ChunkPos,AnchorTerrainWitness> anchorBases=new HashMap<>();
    private final Map<ChunkPos,List<Observation>> anchorPassQuarts=new HashMap<>();
    private int anchorTerrain,anchorPasses,reusedPasses,otherPasses;
    private StockBasePrefetch unionPrefetch;
    private StockBasePrefetch.Stats anchorPrefetchStats,unionPrefetchStats;
    record PrefetchStats(StockBasePrefetch.Stats anchor,StockBasePrefetch.Stats union) {}
    PrefetchStats prefetchStats(){return new PrefetchStats(anchorPrefetchStats,unionPrefetchStats);}

    // The detached runtime adapter must use the actual generation owner's source,
    // not recreate the preset and silently widen its accepted configuration.
    static FreshUnstructuredBatch fromStockOwner(StockWorldGeneration.FreshBatchInputs inputs,
            List<ChunkPos> centers)throws IOException {
        var owner=inputs.owner();
        return new FreshUnstructuredBatch(centers,"minecraft:overworld",owner.seed(),owner.level(),
                inputs.source(),inputs.surfaces(),inputs.carvers(),inputs.facts(),inputs.templates());
    }

    static FreshUnstructuredBatch overworld(List<ChunkPos> centers,long seed,NoiseTerrain.Level level,
            SurfaceAssets surfaces,CarverAssets carvers,Path facts,StockStructureTemplates templates)throws IOException {
        return overworld(centers,seed,level,surfaces,carvers,FeatureFacts.open(facts),templates);
    }

    static FreshUnstructuredBatch overworld(List<ChunkPos> centers,long seed,NoiseTerrain.Level level,
            SurfaceAssets surfaces,CarverAssets carvers,FeatureFacts facts,StockStructureTemplates templates)throws IOException {
        var source=ClimateBiomeSource.read(Map.of("type","minecraft:multi_noise","preset","minecraft:overworld"));
        return new FreshUnstructuredBatch(centers,"minecraft:overworld",seed,level,source,surfaces,carvers,facts,templates);
    }

    AnchorReuse anchorReuseStats(){return new AnchorReuse(anchorTerrain,anchorPasses,reusedPasses,otherPasses);}

    // Non-stock, reduced-height fixture for history refusal testing only.
    static FreshUnstructuredBatch historyFixture(List<ChunkPos> centers,long seed,ClimateBiomeSource source,
            SurfaceAssets surfaces,CarverAssets carvers,FeatureFacts facts,StockStructureTemplates templates)throws IOException {
        if(!source.multiNoise())throw new IllegalArgumentException("multi-noise history fixture required");
        return new FreshUnstructuredBatch(centers,"minecraft:overworld",seed,new NoiseTerrain.Level(-32,32),
                source,surfaces,carvers,facts,templates);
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

    /** Strict geometry gate for the generation-owner batch capability (not the singleton smoke fixture). */
    static boolean compatibleCenters(List<ChunkPos> centers) {
        if(centers.size()<2||centers.size()>25||new HashSet<>(centers).size()!=centers.size())return false;
        int minX=Integer.MAX_VALUE,maxX=Integer.MIN_VALUE,minZ=Integer.MAX_VALUE,maxZ=Integer.MIN_VALUE;
        int limit=30_000_000>>4;
        for(var at:centers) {
            if(at.x() < -limit || at.x() >= limit || at.z() < -limit || at.z() >= limit)return false;
            minX=Math.min(minX,at.x());maxX=Math.max(maxX,at.x());
            minZ=Math.min(minZ,at.z());maxZ=Math.max(maxZ,at.z());
        }
        if((long)maxX-minX>4||(long)maxZ-minZ>4)return false;
        for(var center:centers)for(var at:FeatureDependencyPlan.cohort(center).terrain())
            if(at.x() < -limit+1 || at.x() >= limit-1 || at.z() < -limit+1 || at.z() >= limit-1)return false;
        return true;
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
                var anchor=anchorBases.remove(at);
                var ahead=unionPrefetch!=null&&anchor==null?unionPrefetch.take(at):null;
                var base=histories==null?new FeatureRegion.Chunk(terrain.chunk(at.x(),at.z(),level)):histories.terrain(at,anchor,ahead);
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
            var replay=anchorPassQuarts.remove(at);
            boolean active=histories==null||histories.beginPass(at);
            if(replay!=null) {
                // The anchor already executed this pass and captured its exact
                // prefixes. Replay only history observations, not writes or handoffs.
                if(active)for(var q:replay)histories.expectQuart(q.pos(),q.palettes());
                reusedPasses++;
                retirePass(decorationNext-1);
                return true;
            }
            if(!active) {
                retirePass(decorationNext-1);
                return true;
            }
            decoratePass(at,this::quart);
            otherPasses++;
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
                capture(capture,halo);
            }
            retirePass(decorationNext-1);
            return true;
        } catch (RuntimeException error) {
            clear();
            throw error;
        }
    }

    private void decoratePass(ChunkPos at,Function<ChunkPos,List<RuntimePalette>> lookup) {
        var neighbors=FeatureDependencyPlan.window(at,1);
        var local=neighbors.stream().map(p->Objects.requireNonNull(chunks.get(p),
                "missing terrain body for planned pass")).toList();
        var region=FeatureRegion.withRetainedBiomes(at.x(),at.z(),facts,local,seed,
                (x,y,z)->biomeFrom(lookup,x,y,z),surfaces,settings.sea(),settings.height(),settings.legacy())
                .withSkyLight(!settings.name().equals("minecraft:nether")&&!settings.name().equals("minecraft:end"));
        decorator.decorateRetained(region,at.x(),at.z(),seed,neighbors.stream().map(lookup).toList());
    }

    private void capture(Prefix key,Map<ChunkPos,List<RuntimePalette>> halo) {
        var pos=key.column();
        var chunk=Objects.requireNonNull(chunks.get(pos));
        var prepared=FeatureRegion.handoffPrepared(pos,chunk,seed,halo);
        var column=new FreshStockDecoration.Column(prepared.terrain(),prepared.ticks());
        if(snapshots.put(key,new FreshStockDecoration.Column(column.terrain(),column.ticks(),column.structures(),
                FeatureRegion.blockEntityTags(chunk),FeatureRegion.entityTags(pos,chunk),chunk.savedPois()))!=null)
            throw new IllegalStateException("duplicate prefix capture");
    }

    /**
     * Run the anchor's own canonical closure. In the rest of the union, every
     * unexecuted pass overlapping this closure has strictly higher rank than
     * the overlapping anchor writer (lower ranks would be in its closure,
     * equal-rank windows are disjoint). Earlier disjoint passes commute.
     */
    private void prepareAnchorReuse(ChunkPos center,java.util.concurrent.ExecutorService helpers,int slots) {
        var own=FeatureDependencyPlan.cohort(center);
        var gen=new CarverTerrain(surfaces,carvers,settings.name(),seed,source,null,null);
        var resolver=source.resolver(new ClimateRouter(settings.name(),seed));
        var anchorRetained=new HashMap<ChunkPos,List<RuntimePalette>>();
        var ahead=helpers==null?null:new StockBasePrefetch(seed,level,own.terrain(),helpers,slots);
        try (ahead) {
            for(var at:own.terrain()) {
                var before=gen.history();
                var prefetched=ahead==null?null:ahead.take(at);
                var body=FeatureRegion.Chunk.owned(prefetched==null?gen.chunk(at.x(),at.z(),level)
                        :gen.chunkWithFreshBase(at.x(),at.z(),level,prefetched));
                anchorBases.put(at,new AnchorTerrainWitness(body,before,gen.history()));
                chunks.put(at,body);
                anchorTerrain++;
            }
        } finally {if(ahead!=null)anchorPrefetchStats=ahead.stats();}
        peakBodies=Math.max(peakBodies,chunks.size());
        for(var at:own.passes()) {
            var observations=new LinkedHashMap<ChunkPos,List<RuntimePalette>>();
            decoratePass(at,p->{
                var value=anchorRetained.computeIfAbsent(p,q->histories.primeQuart(q,resolver));
                observations.putIfAbsent(p,value);
                return value;
            });
            anchorPassQuarts.put(at,observations.entrySet().stream()
                    .map(e->new Observation(e.getKey(),e.getValue())).toList());
            anchorPasses++;
            for(var key:atWriter.getOrDefault(at,List.of())) {
                // Every captured column's own pass is required and has <= rank
                // of this writer, so it is already in the anchor closure too.
                // Capture now, before a later anchor pass can mutate the body.
                var halo=new LinkedHashMap<ChunkPos,List<RuntimePalette>>();
                for(var near:FeatureDependencyPlan.window(key.column(),1))
                    halo.put(near,Objects.requireNonNull(anchorRetained.get(near),"missing anchor handoff quart"));
                capture(key,halo);
            }
        }
        var remaining=FeatureDependencyPlan.terrainFor(passes.stream()
                .filter(p->!anchorPassQuarts.containsKey(p)).toList());
        for(var it=chunks.keySet().iterator();it.hasNext();)if(!remaining.contains(it.next())){
            it.remove();
            retired++;
        }
        histories.omitReusedAnchor(center);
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
        generate(sky,codec,gameTimes,ready,0);
    }

    /** Latency control: finish the first requested center independently and reuse its exact terrain transitions. */
    void generateAnchorFirst(boolean sky,SavedChunkTicks codec,Map<ChunkPos,Long> gameTimes,
                             BiConsumer<ChunkPos,FreshStockLighting.Generated> ready) {
        if(histories==null)throw new IllegalArgumentException("anchor variant requires the stock Overworld experiment");
        generate(sky,codec,gameTimes,ready,1);
    }

    /** Experimental first-center policy retaining its actual feature mutations, not only its base memo. */
    void generateAnchorReuse(boolean sky,SavedChunkTicks codec,Map<ChunkPos,Long> gameTimes,
                             BiConsumer<ChunkPos,FreshStockLighting.Generated> ready) {
        if(histories==null)throw new IllegalArgumentException("anchor reuse requires the stock Overworld experiment");
        generate(sky,codec,gameTimes,ready,2);
    }

    /** Experimental pure variant, requiring 1..3 independently reserved helper slots.
     * Reservation remains the caller's responsibility until synchronous return. */
    void generateAnchorReusePrefetched(boolean sky,SavedChunkTicks codec,Map<ChunkPos,Long> gameTimes,
                                      BiConsumer<ChunkPos,FreshStockLighting.Generated> ready,
                                      java.util.concurrent.ExecutorService helpers,int slots) {
        if(histories==null||!settings.name().equals("minecraft:overworld"))
            throw new IllegalArgumentException("base prefetch requires unstructured multi-noise Overworld");
        if(slots<1||slots>3)throw new IllegalArgumentException("base prefetch needs 1..3 reserved helpers");
        generate(sky,codec,gameTimes,ready,2,Objects.requireNonNull(helpers),slots);
    }

    private void generate(boolean sky,SavedChunkTicks codec,Map<ChunkPos,Long> gameTimes,
                          BiConsumer<ChunkPos,FreshStockLighting.Generated> ready,int anchor) {
        generate(sky,codec,gameTimes,ready,anchor,null,0);
    }

    private void generate(boolean sky,SavedChunkTicks codec,Map<ChunkPos,Long> gameTimes,
                          BiConsumer<ChunkPos,FreshStockLighting.Generated> ready,int anchor,
                          java.util.concurrent.ExecutorService helpers,int slots) {
        if(closed||terrainNext!=0||decorationNext!=0)throw new IllegalStateException("batch already started");
        if(!gameTimes.keySet().equals(outputs.keySet()))throw new IllegalArgumentException("missing batch center times");
        var times=Map.copyOf(gameTimes);
        Objects.requireNonNull(ready);
        var pending=new ArrayList<>(centers);
        var fallback=histories==null?null:StockTerrainMemo.bounded(false);
        try {
            if(anchor==2) {
                var first=pending.removeFirst();
                prepareAnchorReuse(first,helpers,slots);
                // The intentionally omitted lane is flagged in histories, so
                // directly finish its already materialized prefix snapshots.
                var halo=new LinkedHashMap<ChunkPos,FreshStockDecoration.Column>();
                for(var key:outputs.get(first))halo.put(key.column(),Objects.requireNonNull(snapshots.get(key)));
                ready.accept(first,FreshStockLighting.finish(first,halo,sky,codec,times.get(first)));
                if(helpers!=null&&!pending.isEmpty())unionPrefetch=new StockBasePrefetch(seed,level,
                        terrainPlan.stream().filter(p->!anchorBases.containsKey(p)).toList(),helpers,slots);
            } else if(anchor==1) {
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

    private String biomeFrom(Function<ChunkPos,List<RuntimePalette>> lookup,int x,int y,int z) {
        var palette=lookup.apply(new ChunkPos(x>>2,z>>2)).get((y-(level.minY()>>2))>>2);
        int id=palette.get(x&3,y&3,z&3);
        return ((StringTag)VanillaWorldRegistries.v26_4_1().biomes().encode(id)).value();
    }

    private void clear() {
        closed=true;
        if(unionPrefetch!=null){
            unionPrefetch.close();unionPrefetchStats=unionPrefetch.stats();unionPrefetch=null;
        }
        if(histories!=null)histories.release();
        chunks.clear();
        quarts.clear();
        snapshots.clear();
        anchorBases.clear();
        anchorPassQuarts.clear();
    }
}
