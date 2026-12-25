package calcite.world;

import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.Tag;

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
    private final StructureAssets assets;
    private final StructureStarts starts;
    private final StockStructureTemplates templates;
    private final List<ChunkPos> passes,terrainPlan;
    private final List<RuntimePalette> biomeSections;
    private final Map<ChunkPos,FeatureRegion.Chunk> chunks=new HashMap<>();
    private NoiseTerrain.Column initial;
    private int terrainNext,next;
    private boolean closed;

    public static FreshFlatDecoration withoutStructures(ChunkPos center,long seed,NoiseTerrain.Level level,
            FlatWorldSettings settings,SurfaceAssets surfaces,Path featureFacts) throws IOException {
        return withoutStructures(center,seed,level,settings,surfaces,featureFacts,null);
    }
    public static FreshFlatDecoration withoutStructures(ChunkPos center,long seed,NoiseTerrain.Level level,
            FlatWorldSettings settings,SurfaceAssets surfaces,Path featureFacts,StockStructureTemplates templates) throws IOException {
        return new FreshFlatDecoration(center,seed,level,settings,surfaces,FeatureFacts.open(featureFacts),null,templates);
    }
    public static FreshFlatDecoration withStructures(ChunkPos center,long seed,NoiseTerrain.Level level,
            FlatWorldSettings settings,SurfaceAssets surfaces,Path featureFacts,StockWorldGeneration.Structures structures)
            throws IOException {
        return new FreshFlatDecoration(center,seed,level,settings,surfaces,FeatureFacts.open(featureFacts),
                Objects.requireNonNull(structures),structures.templates());
    }

    static FreshFlatDecoration open(ChunkPos center,long seed,NoiseTerrain.Level level,FlatWorldSettings settings,
            SurfaceAssets surfaces,FeatureFacts facts,StockWorldGeneration.Structures structures,boolean placeStructures) {
        return new FreshFlatDecoration(center,seed,level,settings,surfaces,facts,
                placeStructures?Objects.requireNonNull(structures):null,structures==null?null:structures.templates());
    }

    private FreshFlatDecoration(ChunkPos center,long seed,NoiseTerrain.Level level,FlatWorldSettings settings,
                                SurfaceAssets surfaces,FeatureFacts facts,StockWorldGeneration.Structures structures,
                                StockStructureTemplates featureTemplates) {
        this.center=Objects.requireNonNull(center); this.seed=seed; this.level=Objects.requireNonNull(level);
        this.settings=Objects.requireNonNull(settings); this.surfaces=Objects.requireNonNull(surfaces); this.facts=facts;
        var dependencyPlan=FeatureDependencyPlan.cohort(center);
        var completePasses=dependencyPlan.passes();
        int limit=30_000_000>>4;
        var required=dependencyPlan.terrain();
        for(var pos:required) {
            if(pos.x() < -limit+1 || pos.x() >= limit-1 || pos.z() < -limit+1 || pos.z() >= limit-1)
                throw new IllegalArgumentException("flat feature cohort crosses the world boundary");
        }
        decorator=new FlatStockDecorator(settings,facts,level,featureTemplates);
        if(structures==null&&!settings.lakes()&&!settings.decorates()) {
            // Only fill_layer remains. Its writes (including marks and POI changes)
            // and its air check stay in the pass's own column.
            var outputs=FeatureDependencyPlan.window(center,1);
            passes=decorator.hasFillLayers()?completePasses.stream().filter(outputs::contains).toList():List.of();
            var local=passes.isEmpty()?java.util.Set.copyOf(outputs):FeatureDependencyPlan.terrainFor(passes);
            var ordered=new ArrayList<>(local);
            ordered.sort(Comparator.comparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z));
            required=List.copyOf(ordered);
        } else {
            passes=completePasses;
        }
        terrainPlan=required;
        var registry=VanillaWorldRegistries.v26_4_1().biomes();
        int id=registry.decode(new StringTag(settings.biome()));
        biomeSections=java.util.stream.IntStream.range(0,level.height()>>4)
                .mapToObj(i->new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,registry.size(),id)).toList();
        assets=structures==null?null:structures.assets();
        templates=featureTemplates;
        if(structures==null)starts=null;
        else {
            if(!structures.pools().completeStock())throw new IllegalArgumentException("flat structures require stock jigsaw pools");
            var source=ClimateBiomeSource.read(Map.of("type","minecraft:fixed","biome",settings.biome()));
            var registered=assets.sets().stream().map(StructurePlacements.Entry::name).toList();
            var selected=java.util.Set.copyOf(settings.structureSets(registered,assets::setTag));
            var placement=new StructurePlacements(assets,"minecraft:overworld",seed,source,new ChunkPos(0,0),selected);
            starts=new StructureStarts(surfaces,assets,placement,seed,level,settings,source,structures.pools());
        }
    }

    /** Run one decoration pass. A failed pass closes the cohort. */
    public boolean advance() {
        if(closed||(next==passes.size()&&terrainNext==terrainPlan.size())) return false;
        try {
            if(terrainNext<terrainPlan.size()) {
                if(initial==null) initial=settings.column(level,true);
                chunks.put(terrainPlan.get(terrainNext++),new FeatureRegion.Chunk(level,initial));
                return true;
            }
            var pos=passes.get(next);
            var local=FeatureDependencyPlan.window(pos,1).stream().map(chunks::get).toList();
            var region=FeatureRegion.withRetainedBiomes(pos.x(),pos.z(),facts,local,seed,
                    (x,y,z)->settings.biome(),surfaces,-63,384);
            var placement=starts==null?null:new StockStructurePlacement(assets,starts,templates,facts,region,pos,seed);
            decorator.decorate(region,pos.x(),pos.z(),seed,settings.biome(),step->{if(placement!=null)placement.step(step);});
            next++;
            return true;
        } catch(RuntimeException error) {
            closed=true; chunks.clear(); throw error;
        }
    }

    /** Return the center 3×3 after every contributing pass, with pending ticks retained. */
    public Optional<Map<ChunkPos,FreshStockDecoration.Column>> take() {
        if(closed||terrainNext!=terrainPlan.size()||next!=passes.size()) return Optional.empty();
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
                    var held=new LinkedHashMap<String,Tag>();
                    for(var start:starts.startsAt(pos.x(),pos.z())){
                        var fields=new LinkedHashMap<String,Tag>(start.tag().children());
                        fields.put("id",new StringTag(start.id()));
                        held.put(start.id(),new CompoundTag(fields));
                    }
                    var saved=new CompoundTag(Map.of("starts",new CompoundTag(held),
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
