package calcite.world;

import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.CompoundTag;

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
    /** One live flat generator/scheduler lifetime. Native flips at the
     * first DECORATE dispatch, not when that job finishes or is saved. */
    static final class LayerPhase {
        private final java.util.concurrent.atomic.AtomicBoolean adjusted=new java.util.concurrent.atomic.AtomicBoolean();
        boolean adjusted(){return adjusted.get();}
        void decorationDispatched(){adjusted.set(true);}
    }
    private final LayerPhase phase;
    private final ChunkPos center;
    private final long seed;
    private final NoiseTerrain.Level level;
    private final FlatWorldSettings settings;
    private final SurfaceAssets surfaces;
    private final FeatureFacts facts;
    private final FlatStockDecorator decorator;
    private final StructureAssets assets;
    private final StructureStarts starts;
    private final StockStructureTemplates templates;
    private final List<ChunkPos> passes,terrainPlan;
    private final List<RuntimePalette> biomeSections;
    private final Map<ChunkPos,FeatureRegion.Chunk> chunks=new HashMap<>();
    private int terrainNext,next;
    private StructurePlacements.RingStages roomRings;
    private boolean closed;

    public static FreshFlatDecoration withoutStructures(ChunkPos center,long seed,NoiseTerrain.Level level,
            FlatWorldSettings settings,SurfaceAssets surfaces,Path featureFacts) throws IOException {
        return withoutStructures(center,seed,level,settings,surfaces,featureFacts,null);
    }
    public static FreshFlatDecoration withoutStructures(ChunkPos center,long seed,NoiseTerrain.Level level,
            FlatWorldSettings settings,SurfaceAssets surfaces,Path featureFacts,StockStructureTemplates templates) throws IOException {
        return new FreshFlatDecoration(center,seed,level,settings,surfaces,FeatureFacts.open(featureFacts),null,templates,null);
    }
    public static FreshFlatDecoration withStructures(ChunkPos center,long seed,NoiseTerrain.Level level,
            FlatWorldSettings settings,SurfaceAssets surfaces,Path featureFacts,StockWorldGeneration.Structures structures)
            throws IOException {
        return new FreshFlatDecoration(center,seed,level,settings,surfaces,FeatureFacts.open(featureFacts),
                Objects.requireNonNull(structures),structures.templates(),null);
    }

    static FreshFlatDecoration withLayerPhase(ChunkPos center,long seed,NoiseTerrain.Level level,
            FlatWorldSettings settings,SurfaceAssets surfaces,Path featureFacts,StockWorldGeneration.Structures structures,
            LayerPhase phase) throws IOException {
        return new FreshFlatDecoration(center,seed,level,settings,surfaces,FeatureFacts.open(featureFacts),
                Objects.requireNonNull(structures),structures.templates(),Objects.requireNonNull(phase));
    }
    private FreshFlatDecoration(ChunkPos center,long seed,NoiseTerrain.Level level,FlatWorldSettings settings,
                                SurfaceAssets surfaces,FeatureFacts facts,StockWorldGeneration.Structures structures,
                                StockStructureTemplates featureTemplates,LayerPhase phase) {
        this.phase=phase;
        boolean startsAdjusted=phase==null||phase.adjusted();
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
        decorator=new FlatStockDecorator(settings,facts,level,featureTemplates);
        assets=structures==null?null:structures.assets();
        templates=featureTemplates;
        if(structures==null)starts=null;
        else {
            if(!structures.pools().completeStock())throw new IllegalArgumentException("flat structures require stock jigsaw pools");
            var source=ClimateBiomeSource.read(Map.of("type","minecraft:fixed","biome",settings.biome()));
            var registered=assets.sets().stream().map(StructurePlacements.Entry::name).toList();
            var selected=java.util.Set.copyOf(settings.structureSets(registered,assets::setTag));
            var placement=StructurePlacements.forFlat(assets,seed,source,selected);
            starts=new StructureStarts(surfaces,assets,placement,seed,level,settings,source,structures.pools(),startsAdjusted);
        }
    }

    @Override public ChunkPos nextDecoration(){
        return closed||terrainNext<terrainPlan.size()||next>=passes.size()?null:passes.get(next);
    }

    /** The fixed-biome flat structure owner uses the same native ring search
     * stages as noise, but keeps its original zero ring seed. */
    public void stageCpuRings(){
        if(starts==null)return;
        if(closed||terrainNext!=0||next!=0||roomRings!=null)
            throw new IllegalStateException("ring stages require an untouched flat cohort");
        roomRings=starts.prepareStockRingStages();
    }

    /** Read by the owning worker only; checking the terminal cursor is not a CPU job. */
    public boolean hasPendingStage(){return !closed&&next!=passes.size();}

    /** Run one decoration pass. A failed pass closes the cohort. */
    public boolean advance() {
        if(!hasPendingStage()) return false;
        try {
            if(roomRings!=null&&roomRings.pending()){roomRings.advance();return true;}
            if(terrainNext<terrainPlan.size()) {
                chunks.put(terrainPlan.get(terrainNext++),new FeatureRegion.Chunk(settings.terrain(level,phase==null||phase.adjusted())));
                return true;
            }
            if(phase!=null)phase.decorationDispatched();
            var pos=passes.get(next);
            var local=FeatureDependencyPlan.window(pos,1).stream().map(chunks::get).toList();
            var region=FeatureRegion.withRetainedBiomes(pos.x(),pos.z(),facts,local,seed,
                    (x,y,z)->settings.biome(),surfaces,-63,384);
            var placement=starts==null?null:new StockStructurePlacement(assets,starts,templates,facts,region,pos,seed,decorator.catalog());
            decorator.decorate(region,pos.x(),pos.z(),seed,settings.biome(),step->{if(placement!=null)placement.step(step);});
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
                var chunk=chunks.get(pos);
                var body=FeatureRegion.handoffPrepared(pos,chunk,seed,neighbors);
                if(starts==null) {
                    var empty=new CompoundTag(Map.of());
                    var saved=new CompoundTag(Map.of("starts",empty,"References",empty));
                    result.put(pos,new FreshStockDecoration.Column(body.terrain(),body.ticks(),saved,
                            FeatureRegion.blockEntityTags(chunk),FeatureRegion.entityTags(pos,chunk)));
                }
                else {
                    var saved=new CompoundTag(Map.of("starts",StructureStarts.keyedTags(starts.startsAt(pos.x(),pos.z())),
                            "References",new StructureReferences(assets,starts,pos.x(),pos.z()).saved()));
                    result.put(pos,new FreshStockDecoration.Column(body.terrain(),body.ticks(),saved,
                            FeatureRegion.blockEntityTags(chunk),FeatureRegion.entityTags(pos,chunk)));
                }
                result.put(pos,result.get(pos).withPois(chunk.savedPois()));
            }
            closed=true; chunks.clear();
            return Optional.of(Map.copyOf(result));
        } catch(RuntimeException error) {
            closed=true; chunks.clear(); throw error;
        }
    }
}
