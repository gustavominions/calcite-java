package calcite.world;

import calcite.world.FeatureRegion.Pos;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Detached unstructured decoration with stock global ranks, biome eligibility and feature seeds. */
final class StockDecorator {
    private final FeatureFacts facts;
    private final FeatureSchedule schedule;
    private final CarverProviders.Bounds bounds;
    private final ClimateBiomeSource.Resolver biomes;
    private final Map<String,PlacedBlockFeature> parsed=new HashMap<>();
    private final Map<ChunkPos,Set<String>> biomeCache=new HashMap<>();

    StockDecorator(FeatureFacts facts,ClimateBiomeSource source,ClimateRouter router,CarverProviders.Bounds bounds) {
        this.facts=facts; this.bounds=bounds;
        schedule=FeatureSchedule.stock(facts,source.possibleBiomes());
        this.biomes=source.resolver(router);
    }

    void decorate(FeatureRegion region,int cx,int cz,long seed) {
        var present=new HashSet<String>();
        for(int dz=-2;dz<=2;dz++) for(int dx=-2;dx<=2;dx++) {
            var key=new ChunkPos(cx+dx,cz+dz);
            var quarts=biomeCache.computeIfAbsent(key,k->Set.copyOf(
                    biomes.chunk(k,region.level().minY(),region.level().height())));
            if(dx>=-1&&dx<=1&&dz>=-1&&dz<=1) present.addAll(quarts);
        }
        var random=WorldgenRandom.xoroshiro(0L);
        var origin=new Pos(cx<<4,region.level().minY(),cz<<4);
        long decorationSeed=random.setDecorationSeed(seed,origin.x(),origin.z());
        for(var next:schedule.forBiomes(present)) {
            var placed=parsed.computeIfAbsent(next.key(),key->new PlacedBlockFeature(key,facts,bounds));
            random.setFeatureSeed(decorationSeed,next.index(),next.step());
            placed.registered(region,random,origin,schedule,next.key());
        }
    }
}
