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
    private final StockFeatureCatalog catalog;
    private final FeatureSchedule schedule;
    private final CarverProviders.Bounds bounds;
    private final ClimateBiomeSource.Resolver biomes;
    private final boolean stockSource;
    private StockDecorationSchedule packedSchedule;
    private boolean packedChecked;
    private PlacedBlockFeature[][] packedFeatures;
    private final Map<String,PlacedBlockFeature> parsed=new HashMap<>();
    private final Map<ChunkPos,Set<String>> biomeCache=new HashMap<>();

    StockDecorator(FeatureFacts facts,ClimateBiomeSource source,ClimateRouter router,CarverProviders.Bounds bounds) {
        this(facts,source,router,bounds,(StockStructureTemplates)null);
    }
    StockDecorator(FeatureFacts facts,ClimateBiomeSource source,ClimateRouter router,CarverProviders.Bounds bounds,
                   StockStructureTemplates templates) {
        this(facts,source,router,bounds,new StockFeatureCatalog(facts,bounds,templates));
    }

    static StockDecorator withTemplateSource(FeatureFacts facts,ClimateBiomeSource source,ClimateRouter router,
                                              CarverProviders.Bounds bounds,Supplier<StockStructureTemplates> templates) {
        return new StockDecorator(facts,source,router,bounds,StockFeatureCatalog.lazy(facts,bounds,templates));
    }

    private StockDecorator(FeatureFacts facts,ClimateBiomeSource source,ClimateRouter router,CarverProviders.Bounds bounds,
                           StockFeatureCatalog catalog) {
        this.facts=facts; this.bounds=bounds; this.catalog=catalog;
        schedule=FeatureSchedule.stock(facts,source.possibleBiomes());
        this.biomes=source.resolver(router);
        stockSource=source.stockDecorationScheduleEligible();
    }

    StockFeatureCatalog catalog(){return catalog;}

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

    /** Only the ordinary fresh caller offers this numerical schedule. The
     * retained, custom, shared and explicit scalar owners do not. */
    void decorateFresh(FeatureRegion region,int cx,int cz,long seed,List<List<RuntimePalette>> quarts,
                       java.util.function.IntConsumer structures) {
        if(stockSource&&region.facts()==facts&&region.stockDetachedFeatureBodies()) {
            if(!packedChecked){
                packedChecked=true;
                packedSchedule=schedule.stockSchedule();
                if(packedSchedule!=null){
                    var steps=schedule.order();
                    packedFeatures=new PlacedBlockFeature[steps.size()][];
                    for(int i=0;i<steps.size();i++)packedFeatures[i]=new PlacedBlockFeature[steps.get(i).size()];
                }
            }
            if(packedSchedule!=null){
                var active=packedSchedule.select(quarts,region.level().height()/16);
                if(active!=null){placePacked(region,cx,cz,seed,active,structures);return;}
            }
        }
        decorateRetained(region,cx,cz,seed,quarts,structures);
    }

    private void placePacked(FeatureRegion region,int cx,int cz,long seed,long[] active,
                             java.util.function.IntConsumer structures) {
        var random=WorldgenRandom.xoroshiro(0L);
        var origin=new Pos(cx<<4,region.level().minY(),cz<<4);
        long decorationSeed=random.setDecorationSeed(seed,origin.x(),origin.z());
        var steps=schedule.order();
        for(int step=0;step<11;step++){
            structures.accept(step);
            int first=packedSchedule.firstWord(step),end=packedSchedule.endWord(step);
            for(int wi=first;wi<end;wi++){
                long word=active[wi];
                while(word!=0){
                    int index=((wi-first)<<6)+Long.numberOfTrailingZeros(word);
                    word&=word-1;
                    String key=steps.get(step).get(index);
                    var placed=packedFeatures[step][index];
                    if(placed==null)packedFeatures[step][index]=placed=parsed(key);
                    random.setFeatureSeed(decorationSeed,index,step);
                    // Preserve the registered biome context and all its
                    // filters; do not borrow native c_biome_skip here.
                    placed.registered(region,random,origin,schedule,key);
                }
            }
        }
    }

    private PlacedBlockFeature parsed(String key){
        return parsed.computeIfAbsent(key,k->PlacedBlockFeature.withStockCatalog(schedule.placement(k),catalog));
    }

    void decorateRetained(FeatureRegion region,int cx,int cz,long seed,List<List<RuntimePalette>> quarts) {
        decorateRetained(region,cx,cz,seed,quarts,step->{});
    }

    void decorateRetained(FeatureRegion region,int cx,int cz,long seed,List<List<RuntimePalette>> quarts,
                          java.util.function.IntConsumer structures) {
        if(quarts.size()!=9) throw new IllegalArgumentException("expected nine retained quart columns");
        var presentIds=new HashSet<Integer>();
        for(var column:quarts) {
            if(column.size()!=region.level().height()/16) throw new IllegalArgumentException("retained biome height mismatch");
            for(var section:column) {
                if(section.kind()!=RuntimePalette.Kind.NOISE_BIOMES) throw new IllegalArgumentException("expected noise biomes");
                for(int cell=0;cell<64;cell++) presentIds.add(section.get(cell));
            }
        }
        var registry=VanillaWorldRegistries.v26_4_1().biomes();
        var present=new HashSet<String>();
        for(int id:presentIds) present.add(((StringTag) registry.encode(id)).value());
        place(region,cx,cz,seed,present,structures);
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
                // The schedule's already resolved dispatch stays local; the
                // first read of each key comes from the shared holder graph.
                var placed=parsed(next.key());
                random.setFeatureSeed(decorationSeed,next.index(),next.step());
                placed.registered(region,random,origin,schedule,next.key());
            }
        }
        if(at!=features.size()) throw new UnsupportedOperationException("unknown feature step");
    }
}
