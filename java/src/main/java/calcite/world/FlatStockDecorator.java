package calcite.world;

import calcite.world.FeatureRegion.Pos;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;

/** Flat biome decoration, including lava lakes and deferred layers, for a detached region. */
final class FlatStockDecorator {
    private static final List<String> LAKES=List.of("minecraft:lake_lava_underground","minecraft:lake_lava_surface");
    private static final String FILL="calcite:flat_layer/";
    private final FeatureFacts facts;
    private final StockFeatureCatalog catalog;
    private final StockStructureTemplates templates;
    private final CarverProviders.Bounds bounds;
    private final FeatureSchedule schedule;
    private final List<FlatWorldSettings.Fill> fills;
    private final Map<String,PlacedBlockFeature> placed=new HashMap<>();

    FlatStockDecorator(FlatWorldSettings settings,FeatureFacts facts,NoiseTerrain.Level level) {
        this(settings,facts,level,null);
    }
    FlatStockDecorator(FlatWorldSettings settings,FeatureFacts facts,NoiseTerrain.Level level,StockStructureTemplates templates) {
        this.facts=facts; this.templates=templates;
        // Native FlatLevelSource GenContext.new: the generator's bottom
        // and depth are restricted independently by the physical level,
        // while its sea level and the actual region write bounds stay distinct.
        bounds=new CarverProviders.Bounds(Math.max(0,level.minY()),Math.min(384,level.height()),-63);
        catalog=new StockFeatureCatalog(facts,bounds);
        fills=settings.fillLayers();
        var steps=new ArrayList<List<String>>();
        for(int i=0;i<=10;i++) steps.add(new ArrayList<>());
        if(settings.lakes()) steps.get(1).addAll(LAKES);
        if(settings.decorates()) {
            var original=facts.biomeSteps(settings.biome());
            for(int i=0;i<original.size();i++) {
                if(i==3||i==4||(i==1&&settings.lakes())) continue;
                if(i>=steps.size()) throw new UnsupportedOperationException("unknown flat biome feature step");
                Object group=original.get(i);
                if(group instanceof String tag && tag.startsWith("#")) {
                    steps.get(i).addAll(facts.resolve("worldgen/placed_feature",tag));
                } else for(Object raw:ClimateRouter.list(group)) {
                    if(!(raw instanceof String name)) throw new UnsupportedOperationException("inline flat feature identity");
                    steps.get(i).add(ClimateRouter.qualified(name));
                }
            }
        }
        for(int i=0;i<fills.size();i++) steps.get(10).add(FILL+i);
        schedule=new FeatureSchedule(Map.of(settings.biome(),steps.stream().map(List::copyOf).toList()));
        if(level.height()<=0) throw new IllegalArgumentException("empty flat level");
    }

    /** Structure placement, when provided, runs at the start of each generation step. */
    StockFeatureCatalog catalog(){return catalog;}

    void decorate(FeatureRegion region,int x,int z,long seed,String biome,IntConsumer structures) {
        var random=WorldgenRandom.xoroshiro(0L);
        var origin=new Pos(x<<4,region.level().minY(),z<<4);
        long decorationSeed=random.setDecorationSeed(seed,origin.x(),origin.z());
        var features=schedule.forBiomes(java.util.Set.of(biome));
        int at=0;
        for(int step=0;step<=10;step++) {
            structures.accept(step);
            while(at<features.size()&&features.get(at).step()==step) {
                var next=features.get(at++);
                random.setFeatureSeed(decorationSeed,next.index(),step);
                if(next.key().startsWith(FILL)) {
                    var fill=fills.get(Integer.parseInt(next.key().substring(FILL.length())));
                    int y=Math.addExact(region.level().minY(),fill.height());
                    if(region.outside(y)) continue;
                    for(int dx=0;dx<16;dx++) for(int dz=0;dz<16;dz++) {
                        var pos=new Pos(origin.x()+dx,y,origin.z()+dz);
                        if(ChunkProperties.vanilla26_4_1().air(region.state(pos))) region.set(pos,fill.state(),2);
                    }
                } else {
                    var feature=placed.computeIfAbsent(next.key(),key->PlacedBlockFeature.withStockCatalog(key,catalog,()->templates));
                    feature.registered(region,random,origin,schedule,next.key());
                }
            }
        }
    }
}
