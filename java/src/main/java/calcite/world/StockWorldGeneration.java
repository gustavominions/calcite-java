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
import java.util.function.BiConsumer;

/** Selects a pinned generator from the saved world-generation settings. */
public final class StockWorldGeneration implements TicketedStockChunks.Generate {
    public interface Cohort {
        boolean advance();
        Optional<Map<ChunkPos,FreshStockDecoration.Column>> take();
    }

    /**
     * Pure detached output capability for one bounded fresh batch. The caller
     * must supply an independently approved same-snapshot read set and the
     * matching owner's tick codec and per-center times; this interface cannot
     * inspect storage, acquire tickets, publish saves, or expose a live holder.
     * Confined to one worker and single use once generation starts.
     */
    @FunctionalInterface
    public interface DetachedFreshBatch {
        void generate(SavedChunkTicks ticks,Map<ChunkPos,Long> gameTimes,
                      BiConsumer<ChunkPos,FreshStockLighting.Generated> ready);
    }

    /** Optional stock assets required when the save enables noise-world structures. */
    public record Structures(StructureAssets assets,JigsawPools pools,StockStructureTemplates templates) {
        public Structures { Objects.requireNonNull(assets); Objects.requireNonNull(pools); Objects.requireNonNull(templates); }
    }

    private enum Kind { NOISE, FLAT, DEBUG }
    private final CompoundTag settings;
    private final String dimension, noise;
    private final long seed;
    private final NoiseTerrain.Level level;
    private final boolean sky, structures;
    private final Kind kind;
    private final ClimateBiomeSource source;
    private final FlatWorldSettings flat;
    private final SurfaceAssets surfaces;
    private final CarverAssets carvers;
    private final Path facts;
    private volatile FeatureFacts loadedFacts;
    private final Structures structureAssets;
    private final StockTerrainMemo stockTerrainMemo;
    private final StockNoiseMemo stockNoiseMemo;

    /** Verify the immutable pinned facts once per world owner, on first use. */
    private FeatureFacts featureFacts() throws IOException {
        FeatureFacts value=loadedFacts;
        if(value==null) synchronized(this) {
            value=loadedFacts;
            if(value==null) loadedFacts=value=FeatureFacts.open(facts);
        }
        return value;
    }

    /** Read the unwrapped data compound from world_gen_settings.dat. */
    public static StockWorldGeneration open(CompoundTag settings,String dimension,SurfaceAssets surfaces,
            CarverAssets carvers,Path featureFacts,Structures structures) throws IOException {
        try { return new StockWorldGeneration(settings,dimension,surfaces,carvers,featureFacts,structures,null); }
        catch(IllegalArgumentException|NullPointerException invalid) {
            throw new IOException("unsupported stock generation settings for "+dimension,invalid);
        }
    }

    /** Use the bounds resolved from the world's dimension-type registry. */
    public static StockWorldGeneration open(CompoundTag settings,String dimension,SurfaceAssets surfaces,
            CarverAssets carvers,Path featureFacts,Structures structures,SavedChunkFeed.Dimension bounds) throws IOException {
        try { return new StockWorldGeneration(settings,dimension,surfaces,carvers,featureFacts,structures,bounds); }
        catch(IllegalArgumentException|NullPointerException invalid) {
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
        String type=string(stem.children().get("type"));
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
                flat=FlatWorldSettings.read(tree(generator.get("settings")));
                if(structures&&structureAssets==null)throw new IllegalArgumentException("stock flat structures require assets");
            }
            case "minecraft:debug" -> { kind=Kind.DEBUG; noise=null; source=null; flat=null; }
            default -> throw new IllegalArgumentException("unsupported generator type");
        }
        stockTerrainMemo=kind==Kind.NOISE&&!structures
                ?StockTerrainMemo.bounded(compactFreshEnd(this.dimension,type,noise,level,source,sky))
                :null;
        stockNoiseMemo=kind==Kind.NOISE ? StockNoiseMemo.bounded(noise,seed) : null;
    }

    /** Limit the compact owner path to the exact End configuration exercised by the benchmark. */
    static boolean compactFreshEnd(String dimension,String type,String noise,NoiseTerrain.Level level,
                                   ClimateBiomeSource source,boolean sky) {
        return !sky&&dimension.equals("minecraft:the_end")&&type.equals("minecraft:the_end")
                &&noise.equals("minecraft:end")&&level.minY()==0&&level.height()==256&&source.endSource();
    }

    /**
     * Private generation-owner capability consumed by the experimental detached
     * batch adapter. Storage compatibility/read-set capture is a separate gate.
     * The actual source identity (and its immutable search tree) must be retained:
     * reconstructing a superficially equivalent source changes history-key identity.
     */
    record FreshBatchInputs(StockWorldGeneration owner,ClimateBiomeSource source,
                            SurfaceAssets surfaces,CarverAssets carvers,FeatureFacts facts,
                            StockStructureTemplates templates) {
        FreshBatchInputs {
            Objects.requireNonNull(owner);
            if(owner.source!=source||owner.surfaces!=surfaces||owner.carvers!=carvers
                    ||owner.loadedFacts!=facts||owner.structureAssets==null
                    ||owner.structureAssets.templates()!=templates)
                throw new IllegalArgumentException("batch inputs differ from their generation owner");
        }
    }

    static boolean freshBatchShape(String dimension,String type,String noise,NoiseTerrain.Level level,
                                   ClimateBiomeSource source,boolean sky,boolean structures,boolean hasTemplates) {
        return "minecraft:overworld".equals(dimension)&&"minecraft:overworld".equals(type)
                &&"minecraft:overworld".equals(noise)&&level!=null&&level.minY()==-64&&level.height()==384
                &&sky&&!structures&&hasTemplates&&source!=null&&source.stockOverworldSource();
    }

    /** Cheap exact shape gate for an experimental owner admission; no asset load on the tick owner. */
    public boolean supportsFreshBatchShape() {
        if(kind!=Kind.NOISE)return false;
        var stem=compound(compound(settings.children().get("dimensions")).children().get(dimension));
        String type=string(stem.children().get("type"));
        return freshBatchShape(dimension,type,noise,level,source,sky,structures,structureAssets!=null);
    }

    Optional<FreshBatchInputs> freshBatchInputs()throws IOException {
        if(!supportsFreshBatchShape())return Optional.empty();
        return Optional.of(new FreshBatchInputs(this,source,surfaces,carvers,featureFacts(),structureAssets.templates()));
    }

    /**
     * Prepare an opt-in pure batch from this exact stock generation owner.
     * Unsupported inputs return empty; this is not storage admission or
     * authorization to replace the ordinary per-position begin() path.
     */
    public Optional<DetachedFreshBatch> beginFreshBatch(List<ChunkPos> centers)throws IOException {
        var requested=List.copyOf(centers);
        if(!FreshUnstructuredBatch.compatibleCenters(requested))return Optional.empty();
        var inputs=freshBatchInputs();
        if(inputs.isEmpty())return Optional.empty();
        var batch=FreshUnstructuredBatch.fromStockOwner(inputs.orElseThrow(),requested);
        return Optional.of((ticks,times,ready)->batch.generateAnchorReuse(sky,
                Objects.requireNonNull(ticks),Objects.requireNonNull(times),Objects.requireNonNull(ready)));
    }

    StockTerrainMemo.Snapshot stockTerrainMemoStats() {
        return stockTerrainMemo==null ? new StockTerrainMemo.Snapshot(0,0,0,0,0) : stockTerrainMemo.snapshot();
    }

    public CompoundTag settings() { return settings; }
    public String dimension() { return dimension; }
    public long seed() { return seed; }
    public NoiseTerrain.Level level() { return level; }
    public boolean sky() { return sky; }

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

    @Override public Cohort begin(ChunkPos pos,List<ChunkNbtDocument> neighbors) throws IOException {
        return begin(pos,(Collection<ChunkNbtDocument>)neighbors);
    }

    /** Start a cohort using read-only saved chunks for legacy blending and terrain dependencies. */
    public Cohort begin(ChunkPos pos,Collection<ChunkNbtDocument> neighbors) throws IOException {
        Objects.requireNonNull(pos);
        if(kind==Kind.NOISE&&!neighbors.isEmpty())
            return FreshStockDecoration.open(pos,noise,seed,level,source,surfaces,carvers,featureFacts(),
                    structureAssets,structures,neighbors).withStockNoiseMemo(stockNoiseMemo);
        return begin(pos);
    }

    @Override public Cohort resume(ChunkPos pos,List<ChunkNbtDocument> neighbors)throws IOException {
        if(kind!=Kind.NOISE||neighbors.stream().noneMatch(d->d.position().equals(pos)&&LegacyProtoCompletion.supported(d)))
            throw new IOException("legacy protochunk requires its saved noise neighborhood");
        return begin(pos,neighbors);
    }

    @Override public Cohort begin(ChunkPos pos) throws IOException {
        Objects.requireNonNull(pos);
        return switch(kind) {
            case NOISE -> structures
                    ?FreshStockDecoration.withStructures(pos,noise,seed,level,source,surfaces,carvers,featureFacts(),
                            structureAssets.assets(),structureAssets.pools(),structureAssets.templates())
                            .withStockNoiseMemo(stockNoiseMemo)
                    :FreshStockDecoration.withoutStructures(pos,noise,seed,level,source,surfaces,carvers,featureFacts(),
                            structureAssets==null?null:structureAssets.templates()).withStockTerrainMemo(stockTerrainMemo);
            case FLAT -> FreshFlatDecoration.open(pos,seed,level,flat,surfaces,featureFacts(),structureAssets,structures);
            case DEBUG -> new DebugCohort(pos,seed,level);
        };
    }

    private static final class DebugCohort implements Cohort {
        private final List<ChunkPos> positions;
        private final long seed;
        private final NoiseTerrain.Level level;
        private int next;
        private boolean closed;

        DebugCohort(ChunkPos center,long seed,NoiseTerrain.Level level) {
            positions=FeatureDependencyPlan.window(center,1); this.seed=seed; this.level=level;
            int limit=30_000_000>>4;
            for(var p:positions) {
                if(p.x() < -limit || p.x() >= limit || p.z() < -limit || p.z() >= limit)
                    throw new IllegalArgumentException("debug neighborhood outside the world");
                // Entity generation is not yet available. Conservatively reject the area where
                // any Java int-sized entity registry could place the negative-coordinate grid.
                if(p.x()<0&&p.x()>=-23171&&p.z()<0&&p.z()>=-23171)
                    throw new UnsupportedOperationException("debug entity grid requires entity generation");
            }
        }
        @Override public boolean advance() {
            if(closed||next==positions.size()) return false;
            next++;
            return true;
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
                result.put(p,new FreshStockDecoration.Column(
                        TerrainHandoff.assemble(p,DebugWorldGeneration.decorate(p,level),seed,neighbors),
                        new SavedChunkTicks.Queues(List.of(),List.of())));
            }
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
