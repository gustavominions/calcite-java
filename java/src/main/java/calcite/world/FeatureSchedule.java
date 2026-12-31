package calcite.world;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** Original biome decoration step identities, DFS ordering, and per-feature seed index. */
final class FeatureSchedule {
    record Entry(int step,int index,String key) {}
    private final List<List<String>> steps;
    private record BiomeMask(BitSet all,List<BitSet> perStep) {}
    private final Map<String,Integer> featureIds;
    private final Map<String,BiomeMask> selectors;
    private final Map<String,Object> inline;

    static FeatureSchedule stock(FeatureFacts facts,List<String> sources) {
        var byBiome=new java.util.LinkedHashMap<String,List<List<String>>>();
        var inline=new HashMap<String,Object>();
        for(String biome:sources) {
            var steps=new ArrayList<List<String>>();
            for(var raw:facts.biomeSteps(biome)) {
                if(raw instanceof List<?> list) {
                    var entries=new ArrayList<String>();
                    for(var entry:list) {
                        if(entry instanceof String name) entries.add(ClimateRouter.qualified(name));
                        else if(entry instanceof Map<?,?>) {
                            // Each direct holder has its own identity, even when its JSON is equal.
                            String key="@"+biome+"/"+steps.size()+"/"+entries.size();
                            inline.put(key,entry);
                            entries.add(key);
                        } else throw new IllegalArgumentException("invalid stock placed feature holder");
                    }
                    steps.add(List.copyOf(entries));
                } else if(raw instanceof String tag&&tag.startsWith("#")) steps.add(facts.resolve("worldgen/placed_feature",tag));
            }
            byBiome.put(biome,List.copyOf(steps));
        }
        return new FeatureSchedule(byBiome,inline);
    }

    FeatureSchedule(Map<String,List<List<String>>> sourceOrder) { this(sourceOrder,Map.of()); }

    private FeatureSchedule(Map<String,List<List<String>>> sourceOrder,Map<String,Object> inline) {
        this.inline=Map.copyOf(inline);
        var id=new HashMap<String,Integer>();
        var names=new ArrayList<String>();
        var graph=new TreeMap<Long,TreeSet<Long>>();
        int count=0;
        for(var source:sourceOrder.entrySet()) {
            count=Math.max(count,source.getValue().size());
            long previous=-1;
            for(int s=0;s<source.getValue().size();s++) for(String feature:source.getValue().get(s)) {
                int first=id.computeIfAbsent(feature,v->{ names.add(v); return names.size()-1; });
                long key=((long)s<<32)|Integer.toUnsignedLong(first);
                graph.computeIfAbsent(key,k->new TreeSet<>());
                if(previous!=-1) graph.get(previous).add(key);
                previous=key;
            }
        }
        if(graph.size()>8192) throw new IllegalArgumentException("feature sorting input exceeds checked graph size");
        var done=new HashSet<Long>(); var working=new HashSet<Long>(); var sorted=new ArrayList<Long>();
        for(long n:graph.keySet()) if(!done.contains(n)) visit(graph,n,working,done,sorted);
        var result=new ArrayList<List<String>>(count);
        for(int s=0;s<count;s++) result.add(new ArrayList<>());
        for(int i=sorted.size()-1;i>=0;i--) {
            long point=sorted.get(i);
            result.get((int)(point>>>32)).add(names.get((int)point));
        }
        steps=result.stream().map(List::copyOf).toList();
        featureIds=Map.copyOf(id);
        var ordinals=new ArrayList<Map<String,Integer>>(count);
        for(var step:steps) {
            var byName=new HashMap<String,Integer>();
            for(int i=0;i<step.size();i++)byName.put(step.get(i),i);
            ordinals.add(byName);
        }
        var masks=new HashMap<String,BiomeMask>();
        sourceOrder.forEach((biome,groups)->{
            var all=new BitSet();var perStep=new ArrayList<BitSet>(groups.size());
            for(int step=0;step<groups.size();step++) {
                var bits=new BitSet();
                for(var name:groups.get(step)) {
                    all.set(featureIds.get(name));
                    bits.set(ordinals.get(step).get(name));
                }
                perStep.add(bits);
            }
            masks.put(biome,new BiomeMask(all,List.copyOf(perStep)));
        });
        selectors=Map.copyOf(masks);
    }

    private record Frame(long node,java.util.Iterator<Long> neighbors) {}
    private static void visit(Map<Long,TreeSet<Long>> graph,long node,Set<Long> working,Set<Long> done,List<Long> sorted) {
        var stack=new java.util.ArrayDeque<Frame>();
        working.add(node); stack.push(new Frame(node,graph.get(node).iterator()));
        while(!stack.isEmpty()) {
            var frame=stack.peek();
            if(frame.neighbors.hasNext()) {
                long after=frame.neighbors.next();
                if(!done.contains(after)) {
                    if(!working.add(after)) throw new IllegalStateException("Feature order cycle found");
                    stack.push(new Frame(after,graph.get(after).iterator()));
                }
            } else {
                stack.pop(); working.remove(frame.node); done.add(frame.node); sorted.add(frame.node);
            }
        }
    }

    List<List<String>> order() { return steps; }
    Object placement(String key) { return inline.getOrDefault(key,key); }
    boolean enabled(String biome,String name) {
        var mask=selectors.get(biome);var id=featureIds.get(name);
        return mask!=null&&id!=null&&mask.all.get(id);
    }

    /** Native immutable step word rows. Inline or nonstock/wide sources keep
     * the previous name-based dispatch; never interpret a foreign ID table. */
    StockDecorationSchedule stockSchedule() {
        if(!inline.isEmpty()||steps.size()>11||steps.stream().anyMatch(s->s.size()>512))return null;
        var registry=VanillaWorldRegistries.v26_4_1().biomes();
        if(registry.size()>256)return null;
        var byId=new HashMap<Integer,List<BitSet>>();
        try {
            for(var source:selectors.entrySet()) {
                int id=registry.decode(new calcite.wire.NbtCodec.StringTag(source.getKey()));
                if(byId.put(id,source.getValue().perStep)!=null)return null;
            }
            return new StockDecorationSchedule(registry.size(),steps,byId);
        }catch(IllegalArgumentException foreign){return null;}
    }

    List<Entry> forBiomes(Set<String> local) {
        var items=new ArrayList<Entry>();
        var present=new ArrayList<BiomeMask>(local.size());
        for(var biome:local) {
            var mask=selectors.get(biome);
            if(mask!=null)present.add(mask);
        }
        var active=new BitSet();
        for(int s=0;s<steps.size();s++) {
            active.clear();
            for(var mask:present)if(s<mask.perStep.size())active.or(mask.perStep.get(s));
            var features=steps.get(s);
            for(int i=active.nextSetBit(0);i>=0;i=active.nextSetBit(i+1))
                items.add(new Entry(s,i,features.get(i)));
        }
        return List.copyOf(items);
    }
}
