package calcite.world;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;

/** The cached graph must preserve source order and be safe across decorators. */
public final class FeatureScheduleReuseTest {
    public static void main(String[] args) throws Exception {
        String path=System.getProperty("calcite.featureFacts",System.getenv("CALCITE_FEATURE_FACTS"));
        if(path==null) System.exit(77);
        var facts=FeatureFacts.open(Path.of(path));
        var biomes=List.of("minecraft:plains","minecraft:forest","minecraft:desert");
        var expected=FeatureSchedule.stock(facts,biomes);
        var cached=facts.schedule(biomes);
        if(!expected.order().equals(cached.order())
                || !expected.forBiomes(Set.copyOf(biomes)).equals(cached.forBiomes(Set.copyOf(biomes))))
            throw new AssertionError("schedule differs from original graph");
        try(var pool=Executors.newFixedThreadPool(4)) {
            var tasks=new java.util.ArrayList<java.util.concurrent.Future<?>>();
            for(int i=0;i<16;i++) tasks.add(pool.submit(()->{
                if(facts.schedule(biomes)!=cached) throw new AssertionError("schedule not reused");
            }));
            for(var task:tasks) task.get();
        }
        var reversed=List.of("minecraft:desert","minecraft:forest","minecraft:plains");
        if(facts.schedule(reversed)==cached
                || !facts.schedule(reversed).order().equals(FeatureSchedule.stock(facts,reversed).order()))
            throw new AssertionError("biome ordering was lost");
        System.out.println("FeatureScheduleReuseTest: graph order and concurrent reuse verified");
    }
}
