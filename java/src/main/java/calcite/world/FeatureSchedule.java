package calcite.world;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** Original biome decoration step identities, DFS ordering, and per-feature seed index. */
final class FeatureSchedule {
    record Entry(int step,int index,String key) {}
    private final List<List<String>> steps;
    private final Map<String,List<List<String>>> selectors;
    private final Map<String,Set<String>> memberships;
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
        var match=new HashMap<String,Set<String>>();
        int count=0;
        for(var source:sourceOrder.entrySet()) {
            count=Math.max(count,source.getValue().size());
            long previous=-1;
            var membership=new LinkedHashSet<String>();
            for(int s=0;s<source.getValue().size();s++) for(String feature:source.getValue().get(s)) {
                int first=id.computeIfAbsent(feature,v->{ names.add(v); return names.size()-1; });
                long key=((long)s<<32)|Integer.toUnsignedLong(first);
                graph.computeIfAbsent(key,k->new TreeSet<>());
                if(previous!=-1) graph.get(previous).add(key);
                previous=key;
                membership.add(feature);
            }
            match.put(source.getKey(),Set.copyOf(membership));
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
        selectors=Map.copyOf(sourceOrder);
        memberships=Map.copyOf(match);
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
    boolean enabled(String biome,String name) { return memberships.getOrDefault(biome,Set.of()).contains(name); }

    List<Entry> forBiomes(Set<String> local) {
        var items=new ArrayList<Entry>();
        for(int s=0;s<steps.size();s++) {
            var active=new HashSet<String>();
            for(String biome:local) {
                var groups=selectors.getOrDefault(biome,List.of());
                if(s<groups.size()) active.addAll(groups.get(s));
            }
            var features=steps.get(s);
            for(int order=0;order<features.size();order++) {
                String key=features.get(order);
                if(active.contains(key)) items.add(new Entry(s,order,key));
            }
        }
        return List.copyOf(items);
    }
}
