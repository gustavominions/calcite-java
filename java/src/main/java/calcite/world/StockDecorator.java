package calcite.world;

import calcite.wire.NbtCodec.StringTag;
import calcite.world.FeatureRegion.Pos;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/** Detached unstructured decoration with stock global ranks, biome eligibility and feature seeds. */
final class StockDecorator {
    private final FeatureFacts facts;
    private final FeatureSchedule schedule;
    private final CarverProviders.Bounds bounds;
    private final Supplier<StockStructureTemplates> templates;
    private final ClimateBiomeSource.Resolver biomes;
    private final Map<String,PlacedBlockFeature> parsed=new HashMap<>();
    private final Map<ChunkPos,Set<String>> biomeCache=new HashMap<>();

    StockDecorator(FeatureFacts facts,ClimateBiomeSource source,ClimateRouter router,CarverProviders.Bounds bounds) {
        this(facts,source,router,bounds,()->null);
    }
    StockDecorator(FeatureFacts facts,ClimateBiomeSource source,ClimateRouter router,CarverProviders.Bounds bounds,
                   StockStructureTemplates templates) {
        this(facts,source,router,bounds,()->templates);
    }

    static StockDecorator withTemplateSource(FeatureFacts facts,ClimateBiomeSource source,ClimateRouter router,
                                              CarverProviders.Bounds bounds,Supplier<StockStructureTemplates> templates) {
        return new StockDecorator(facts,source,router,bounds,templates);
    }

    private StockDecorator(FeatureFacts facts,ClimateBiomeSource source,ClimateRouter router,CarverProviders.Bounds bounds,
                           Supplier<StockStructureTemplates> templates) {
        this.facts=facts; this.bounds=bounds; this.templates=templates;
        schedule=facts.schedule(source.possibleBiomes());
        this.biomes=source.resolver(router);
    }

    void decorate(FeatureRegion region,int cx,int cz,long seed) {
        decorate(region,cx,cz,seed,step->{});
    }

    void decorate(FeatureRegion region,int cx,int cz,long seed,java.util.function.IntConsumer structures) {
        var present=new HashSet<String>();
        for(int dz=-2;dz<=2;dz++) for(int dx=-2;dx<=2;dx++) {
            var key=new ChunkPos(cx+dx,cz+dz);
            var quarts=biomeCache.computeIfAbsent(key,k->Set.copyOf(
                    biomes.chunk(k,region.level().minY(),region.level().height())));
            if(dx>=-1&&dx<=1&&dz>=-1&&dz<=1) present.addAll(quarts);
        }
        place(region,cx,cz,seed,present,structures);
    }

    void decorateRetained(FeatureRegion region,int cx,int cz,long seed,List<List<RuntimePalette>> quarts) {
        decorateRetained(region,cx,cz,seed,quarts,step->{});
    }

    void decorateRetained(FeatureRegion region,int cx,int cz,long seed,List<List<RuntimePalette>> quarts,
                          java.util.function.IntConsumer structures) {
        place(region,cx,cz,seed,presentBiomes(quarts,region.level().height()/16),structures);
    }

    static Set<String> presentBiomes(List<List<RuntimePalette>> quarts,int sections) {
        if(quarts.size()!=9) throw new IllegalArgumentException("expected nine retained quart columns");
        var registry=VanillaWorldRegistries.v26_4_1().biomes();
        var ids=new long[(registry.size()+63)>>>6];
        for(var column:quarts) {
            if(column.size()!=sections) throw new IllegalArgumentException("retained biome height mismatch");
            for(var section:column) {
                if(section.kind()!=RuntimePalette.Kind.NOISE_BIOMES) throw new IllegalArgumentException("expected noise biomes");
                // Using a larger custom registry is legal if only stock IDs occur.
                // Preserve the original validation/error ordering when the bound is unknown.
                if(section.registrySize()>registry.size()) return customBiomes(quarts,sections);
                // Local dictionaries can contain unused IDs. Only zero storage bits prove uniformity.
                int cells=section.bits()==0?1:64;
                for(int i=0;i<cells;i++) {
                    int id=section.get(i);
                    ids[id>>>6]|=1L<<id;
                }
            }
        }
        var names=new HashSet<String>();
        for(int w=0;w<ids.length;w++) for(long remaining=ids[w];remaining!=0;remaining&=remaining-1) {
            int id=(w<<6)+Long.numberOfTrailingZeros(remaining);
            names.add(((StringTag)registry.encode(id)).value());
        }
        return names;
    }

    private static Set<String> customBiomes(List<List<RuntimePalette>> quarts,int sections) {
        var ids=new HashSet<Integer>();
        for(var column:quarts) {
            if(column.size()!=sections) throw new IllegalArgumentException("retained biome height mismatch");
            for(var section:column) {
                if(section.kind()!=RuntimePalette.Kind.NOISE_BIOMES) throw new IllegalArgumentException("expected noise biomes");
                for(int i=0;i<64;i++) ids.add(section.get(i));
            }
        }
        var registry=VanillaWorldRegistries.v26_4_1().biomes();
        var names=new HashSet<String>();
        for(int id:ids) names.add(((StringTag)registry.encode(id)).value());
        return names;
    }

    void place(FeatureRegion region,int cx,int cz,long seed,Set<String> present,
               java.util.function.IntConsumer structures) {
        var random=WorldgenRandom.xoroshiro(0L);
        var origin=new Pos(cx<<4,region.level().minY(),cz<<4);
        long decorationSeed=random.setDecorationSeed(seed,origin.x(),origin.z());
        var features=schedule.forBiomes(present);
        int at=0;
        for(int step=0;step<11;step++) {
            structures.accept(step);
            while(at<features.size()&&features.get(at).step()==step) {
                var next=features.get(at++);
                var placed=parsed.computeIfAbsent(next.key(),key->PlacedBlockFeature.withTemplateSource(
                        schedule.placement(key),facts,bounds,templates));
                random.setFeatureSeed(decorationSeed,next.index(),next.step());
                placed.registered(region,random,origin,schedule,next.key());
            }
        }
        if(at!=features.size()) throw new UnsupportedOperationException("unknown feature step");
    }
}
