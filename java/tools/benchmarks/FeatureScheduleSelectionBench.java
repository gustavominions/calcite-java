package calcite.world;

import java.nio.file.Path;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.lang.management.ManagementFactory;
import com.sun.management.ThreadMXBean;

/** Exact feature schedule selection, with real retained Overworld columns and independent reference. */
public final class FeatureScheduleSelectionBench {
    private static volatile long witness;
    record Profile(FeatureSchedule schedule,List<Set<String>> queries,int realQueries,Map<String,List<List<String>>> selectors) {}

    private static Map<String,List<List<String>>> selectors(FeatureFacts facts,List<String> biomes) {
        var byBiome=new LinkedHashMap<String,List<List<String>>>();
        for(String biome:biomes) {
            var steps=new ArrayList<List<String>>();
            for(var raw:facts.biomeSteps(biome)) {
                if(raw instanceof List<?> list) {
                    var entries=new ArrayList<String>();
                    for(var entry:list) {
                        if(entry instanceof String name) entries.add(ClimateRouter.qualified(name));
                        else if(entry instanceof Map<?,?>) entries.add("@"+biome+"/"+steps.size()+"/"+entries.size());
                        else throw new IllegalArgumentException("invalid stock placed feature holder");
                    }
                    steps.add(List.copyOf(entries));
                } else if(raw instanceof String tag&&tag.startsWith("#")) steps.add(facts.resolve("worldgen/placed_feature",tag));
            }
            byBiome.put(biome,List.copyOf(steps));
        }
        return byBiome;
    }

    // Reference is the previous forBiomes algorithm, not another call to the candidate.
    static List<FeatureSchedule.Entry> reference(FeatureSchedule schedule,Map<String,List<List<String>>> selectors,Set<String> local) {
        var items=new ArrayList<FeatureSchedule.Entry>();
        for(int s=0;s<schedule.order().size();s++) {
            var active=new HashSet<String>();
            for(String biome:local) {
                var groups=selectors.getOrDefault(biome,List.of());
                if(s<groups.size()) active.addAll(groups.get(s));
            }
            var features=schedule.order().get(s);
            for(int order=0;order<features.size();order++) {
                String key=features.get(order);
                if(active.contains(key)) items.add(new FeatureSchedule.Entry(s,order,key));
            }
        }
        return List.copyOf(items);
    }

    private static Profile stock(FeatureFacts facts,String setting,Map<String,String> spec,boolean real) {
        var source=ClimateBiomeSource.read(spec);
        var queries=new ArrayList<Set<String>>();
        var map=selectors(facts,source.possibleBiomes());
        if(real) for(var center:List.of(new ChunkPos(-1,-1),new ChunkPos(31,13),new ChunkPos(-300,301))) {
            long seed=center.x()==-1?42:-1837523;
            var resolver=source.resolver(new ClimateRouter(setting,seed));
            var quarts=new HashMap<ChunkPos,List<RuntimePalette>>();
            for(var pass:FeatureDependencyPlan.passes(center,1)) {
                var columns=new ArrayList<List<RuntimePalette>>();
                for(var near:FeatureDependencyPlan.window(pass,1))
                    columns.add(quarts.computeIfAbsent(near,p->resolver.quartPalettes(p,-64,384)));
                queries.add(Set.copyOf(StockDecorator.presentBiomes(columns,24)));
            }
        }
        int realQueries=queries.size();
        // All known biomes individually, empty/unknown, full set, and each pair.
        var biomes=source.possibleBiomes();
        for(String b:biomes) queries.add(Set.of(b));
        queries.add(Set.of());queries.add(Set.of("minecraft:not_in_registry"));
        queries.add(Set.copyOf(biomes));
        return new Profile(facts.schedule(biomes),queries,realQueries,map);
    }

    private static void checkPairs(Profile profile) {
        var biomes=List.copyOf(profile.selectors.keySet());
        for(String one:biomes) for(String two:biomes) {
            var present=new HashSet<String>();
            present.add(one);present.add(two);present.add("minecraft:not_in_registry");
            check(profile,present);
        }
    }

    private static Profile synthetic() {
        var map=new LinkedHashMap<String,List<List<String>>>();
        // Same keys in more than one step, empty steps, overlapping selectors and >64 ranks.
        var shared=new ArrayList<String>(); var even=new ArrayList<String>(); var third=new ArrayList<String>();
        for(int i=0;i<193;i++) {
            String name=i==64?"@biome/0/64":"x"+i;
            shared.add(name);
            if(i%2==0) even.add(name);
            if(i%3==0) third.add(name);
        }
        map.put("all",List.of(shared,List.of(),even));
        map.put("even",List.of(even,List.of("after"),even));
        map.put("third",List.of(third,List.of(),third));
        map.put("empty",List.of());
        var schedule=new FeatureSchedule(map);
        var queries=List.of(Set.of("all"),Set.of("even","third"),Set.of("empty","third"),Set.of("all","unknown","empty"),Set.of("empty"),Set.<String>of());
        try {new FeatureSchedule(Map.of("cycle",List.of(List.of("x","x"))));throw new AssertionError("cycle accepted");}
        catch(IllegalStateException expected) {}
        return new Profile(schedule,queries,0,map);
    }

    private static List<FeatureSchedule.Entry> check(Profile profile,Set<String> present) {
        var expected=reference(profile.schedule,profile.selectors,present);
        var got=profile.schedule.forBiomes(present);
        if(!expected.equals(got)) throw new AssertionError("rank or identity mismatch "+present);
        return got;
    }

    public static void main(String[] args) throws Exception {
        var facts=FeatureFacts.open(Path.of(args[0]));
        var stock=stock(facts,"minecraft:overworld",Map.of("type","minecraft:multi_noise","preset","minecraft:overworld"),true);
        var profiles=List.of(stock,
            stock(facts,"minecraft:nether",Map.of("type","minecraft:multi_noise","preset","minecraft:nether"),false),
            stock(facts,"minecraft:end",Map.of("type","minecraft:the_end"),false),
            synthetic());
        var sha=MessageDigest.getInstance("SHA-256"); long features=0,checks=0;
        for(var profile:profiles) {
            checkPairs(profile);
            for(var query:profile.queries) {
                for(var entry:check(profile,query)) {
                    sha.update((entry+"\n").getBytes(StandardCharsets.UTF_8));
                    features++;
                }
                checks++;
            }
            var entries=profile.schedule.forBiomes(profile.queries.getFirst());
            try { entries.clear(); throw new AssertionError("mutable selection"); }
            catch(UnsupportedOperationException expected) {}
        }
        // Reader races must not share or corrupt scratch masks or modify previously returned results.
        try(var pool=Executors.newFixedThreadPool(4)) {
            var tasks=new ArrayList<Future<?>>();
            for(int i=0;i<4;i++) tasks.add(pool.submit(()->{for(int r=0;r<8;r++)for(var query:stock.queries) check(stock,query);}));
            for(var task:tasks) task.get();
        }
        System.out.printf("queries=%d checked_entries=%d sha256=%s%n",checks,features,HexFormat.of().formatHex(sha.digest()));

        var meter=(ThreadMXBean)ManagementFactory.getThreadMXBean();
        meter.setThreadAllocatedMemoryEnabled(true);meter.setThreadCpuTimeEnabled(true);
        long[] cpu=new long[31],wall=cpu.clone(),alloc=cpu.clone();
        long begin=System.nanoTime();
        var real=stock.queries.subList(0,stock.realQueries);
        System.out.printf("measured_real_queries=%d repeats=8%n",real.size());
        // Produce and consume the whole result in both variants, rather than counting alone.
        for(int r=-32;r<31;r++) {
            long sum=0,t=System.nanoTime(),c=meter.getCurrentThreadCpuTime(),b=meter.getCurrentThreadAllocatedBytes();
            for(int repeat=0;repeat<8;repeat++) for(var query:real) {
                var list=stock.schedule.forBiomes(query);
                for(var entry:list) sum+=entry.index()+entry.step()+entry.key().hashCode();
            }
            if(r>=0){wall[r]=System.nanoTime()-t;cpu[r]=meter.getCurrentThreadCpuTime()-c;alloc[r]=meter.getCurrentThreadAllocatedBytes()-b;}
            witness=sum;
        }
        Arrays.sort(cpu);Arrays.sort(wall);Arrays.sort(alloc);
        System.out.printf(Locale.ROOT,"wall_p50=%.4f cpu_p50=%.4f wall_p95=%.4f alloc_bytes=%d digest=%d run=%.2f\n",
            wall[15]/1e6,cpu[15]/1e6,wall[29]/1e6,alloc[15],witness,(System.nanoTime()-begin)/1e9);
    }
}
