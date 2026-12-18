package calcite.world;

// Port of MIT Calcite worldgen/jigsaw.calx PoolAliasBinding and PoolAliasLookup.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Positional RNG is independent of the owning structure placement stream. */
final class JigsawAliases {
    private JigsawAliases() {}
    private sealed interface Binding permits Direct,Random,Group {
        void apply(WorldgenRandom.Legacy rng,Map<String,String> result);
    }
    private record Direct(String alias,String target) implements Binding {
        public void apply(WorldgenRandom.Legacy rng,Map<String,String> result) { bind(result,alias,target); }
    }
    private record Random(String alias,List<Weighted<String>> targets) implements Binding {
        public void apply(WorldgenRandom.Legacy rng,Map<String,String> result) { bind(result,alias,choose(targets,rng)); }
    }
    private record Group(List<Weighted<List<Binding>>> groups) implements Binding {
        public void apply(WorldgenRandom.Legacy rng,Map<String,String> result) {
            for (var binding:choose(groups,rng)) binding.apply(rng,result);
        }
    }
    private record Weighted<T>(T data,int weight) {}

    static Map<String,String> at(Object config,long worldSeed,JigsawPools.Point point) {
        if (config==null) return Map.of();
        var root=ClimateRouter.list(config);
        if (root.isEmpty()) return Map.of();
        var rng=new WorldgenRandom.Legacy(worldSeed).forkPositional().at(point.x(),point.y(),point.z());
        var result=new LinkedHashMap<String,String>();
        for (Object binding:root) read(binding,0).apply(rng,result);
        return Map.copyOf(result);
    }
    private static Binding read(Object source,int depth) {
        if (depth>32) throw new IllegalArgumentException("pool alias recursion bound");
        var row=SurfaceAssets.map(source);
        return switch(id(row.get("type"))) {
            case "minecraft:direct" -> new Direct(id(row.get("alias")),id(row.get("target")));
            case "minecraft:random" -> new Random(id(row.get("alias")),weighted(row.get("targets"),JigsawAliases::id));
            case "minecraft:random_group" -> new Group(weighted(row.get("groups"),bound -> ClimateRouter.list(bound)
                    .stream().map(inner -> read(inner,depth+1)).toList()));
            default -> throw new IllegalArgumentException("unknown pool alias type");
        };
    }
    private static <T> List<Weighted<T>> weighted(Object config,java.util.function.Function<Object,T> data) {
        var out=new ArrayList<Weighted<T>>();
        long total=0;
        for (Object source:ClimateRouter.list(config)) {
            var row=SurfaceAssets.map(source);
            int weight=SurfaceAssets.i(row.get("weight"));
            if (weight<0) throw new IllegalArgumentException("negative pool alias weight");
            total+=weight;
            out.add(new Weighted<>(data.apply(row.get("data")),weight));
        }
        if (out.isEmpty() || total>Integer.MAX_VALUE) throw new IllegalArgumentException("pool alias weights");
        return List.copyOf(out);
    }
    private static <T> T choose(List<Weighted<T>> choices,WorldgenRandom.Legacy rng) {
        int total=choices.stream().mapToInt(Weighted::weight).sum();
        if (total==0) throw new IllegalArgumentException("Weighted list has no elements");
        int selected=rng.nextInt(total);
        for (var entry:choices) if ((selected-=entry.weight)<0) return entry.data;
        throw new AssertionError("pool alias selection");
    }
    private static void bind(Map<String,String> result,String alias,String target) {
        String prior=result.putIfAbsent(alias,target);
        if (prior!=null) throw new IllegalArgumentException("Multiple entries with same key: "+key(alias)+"="+key(target)+
                " and "+key(alias)+"="+key(prior));
    }
    private static String key(String id) { return "ResourceKey[minecraft:worldgen/template_pool / "+id+"]"; }
    private static String id(Object value) { return ClimateRouter.qualified(SurfaceAssets.text(value)); }
}
