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
    private final Entry[] ranked;
    private final Map<String,Selection> selections;
    private record Selection(long[] mask,List<Entry> items) {}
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
        ranked=new Entry[graph.size()];
        var masks=new HashMap<String,long[]>();
        for(var source:sourceOrder.keySet()) masks.put(source,new long[(ranked.length+63)>>>6]);
        int rank=0;
        for(int s=0;s<steps.size();s++) {
            var ranks=new HashMap<String,Integer>();
            var features=steps.get(s);
            for(int order=0;order<features.size();order++) {
                String key=features.get(order);
                ranks.put(key,rank);
                ranked[rank++]=new Entry(s,order,key);
            }
            for(var source:sourceOrder.entrySet()) {
                var groups=source.getValue();
                if(s>=groups.size()) continue;
                long[] mask=masks.get(source.getKey());
                for(String key:groups.get(s)) {
                    int at=ranks.get(key);
                    mask[at>>>6]|=1L<<at;
                }
            }
        }
        var prepared=new HashMap<String,Selection>();
        for(var source:masks.entrySet())
            prepared.put(source.getKey(),new Selection(source.getValue(),select(source.getValue())));
        selections=Map.copyOf(prepared);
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

    /** A bit is the absolute flattened step/index rank, never the feature key alone. */
    List<Entry> forBiomes(Set<String> local) {
        if(steps.isEmpty()) return List.of();
        Selection first=null;
        long[] union=null;
        for(String biome:local) {
            var next=selections.get(biome);
            if(next==null||next.items.isEmpty()) continue;
            if(first==null) first=next;
            else {
                if(union==null) union=first.mask.clone();
                for(int w=0;w<union.length;w++) union[w]|=next.mask[w];
            }
        }
        if(union!=null) return select(union);
        return first==null?List.of():first.items;
    }

    private List<Entry> select(long[] mask) {
        int count=0;
        for(long bits:mask) count+=Long.bitCount(bits);
        var items=new Entry[count];
        int i=0;
        for(int w=0;w<mask.length;w++) for(long bits=mask[w];bits!=0;bits&=bits-1)
            items[i++]=ranked[(w<<6)+Long.numberOfTrailingZeros(bits)];
        return List.of(items);
    }
}
