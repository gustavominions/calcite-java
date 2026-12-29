package calcite.runtime;

import calcite.world.VerifiedVanillaBundle;
import calcite.data.JsonReader;
import calcite.data.JsonReader.NumberToken;
import calcite.wire.ConfigurationPackets;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.StockItemData;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Stack;

/** Verified stock advancement definitions and supported inventory predicates. */
public final class StockAdvancementCatalog {
    record Criterion(String name,String trigger,Map<?,?> conditions) {}
    record Definition(String id,List<Criterion> criteria,List<List<String>> requirements,int experience,List<String> recipes) {
        boolean done(Set<String> obtained) {
            return !requirements.isEmpty()&&requirements.stream().allMatch(g->g.stream().anyMatch(obtained::contains));
        }
    }
    private final Map<String,Definition> definitions;
    private final Map<String,Set<String>> itemTags;
    record Listener(Definition definition,Criterion criterion) {}
    private final Map<String,List<Listener>> triggers;
    final PlayerAdvancementLedger.LocationPlan locationPlan;
    private final Map<Integer,List<Listener>> inventoryPlans=new java.util.concurrent.ConcurrentHashMap<>();
    StockAdvancementCatalog(Map<String,Definition> defs,Map<String,Set<String>> tags) {this(defs,tags,false);}
    private StockAdvancementCatalog(Map<String,Definition> defs,Map<String,Set<String>> tags,boolean verifiedBundle) {
        definitions=Map.copyOf(defs);itemTags=Map.copyOf(tags);
        var byTrigger=new HashMap<String,List<Listener>>();
        for(var d:defs.values())for(var c:d.criteria())
            byTrigger.computeIfAbsent(c.trigger(),k->new ArrayList<>()).add(new Listener(d,c));
        byTrigger.replaceAll((k,v)->List.copyOf(v));
        triggers=Map.copyOf(byTrigger);
        // Advancements.build reads the registry in identifier order; Advancement.of reads
        // each criterion compound in JavaHashMap order, not JSON/ZIP member order.
        var location=new ArrayList<Listener>();
        for(var d:(verifiedBundle?new java.util.TreeMap<>(defs):defs).values()){
            if(d.criteria().stream().noneMatch(c->c.trigger().equals("minecraft:location")))continue;
            var criteria=new ArrayList<>(d.criteria());
            int mask=tableMask(criteria.size());
            criteria.sort(java.util.Comparator.comparingInt(c->bin(c.name().hashCode(),mask)));
            for(var c:criteria)if(c.trigger().equals("minecraft:location")&&d.requirements().stream().anyMatch(g->g.contains(c.name())))
                location.add(new Listener(d,c));
        }
        locationPlan=new PlayerAdvancementLedger.LocationPlan(List.copyOf(location));
    }
    static int tableMask(int count){int n=16;while(count>n-n/4)n*=2;return n-1;}
    static int bin(int hash,int mask){return (hash^(hash>>>16))&mask;}
    static int locationHash(Listener l){
        String id=l.definition().id();int split=id.indexOf(':');
        String ns=split<=0?"minecraft":id.substring(0,split),path=id.substring(split+1);
        return 31*(31*ns.hashCode()+path.hashCode())+l.criterion().name().hashCode();
    }
    public static StockAdvancementCatalog load(Path bundle,PinnedVanillaRegistrySnapshot registry)throws IOException {
        if(!registry.verifiedExport())throw new IOException("advancements require the verified stock registry");
        return load(VerifiedVanillaBundle.open(bundle),registry);
    }

    public static StockAdvancementCatalog load(VerifiedVanillaBundle bundle,PinnedVanillaRegistrySnapshot registry)throws IOException {
        if(!registry.verifiedExport())throw new IOException("advancements require the verified stock registry");
        var defs=new java.util.LinkedHashMap<String,Definition>();
        try(var zip=bundle.serverEntries()){
            for(var e=zip.getNextEntry();e!=null;e=zip.getNextEntry()){
                String path=e.getName(),prefix="data/minecraft/advancement/";
                if(!path.startsWith(prefix)||!path.endsWith(".json"))continue;
                String id="minecraft:"+path.substring(prefix.length(),path.length()-5);
                byte[] bytes=zip.readNBytes((1<<20)+1);
                if(bytes.length>1<<20)throw new IOException("advancement exceeds limit");
                Object parsed=JsonReader.parseTree(new String(bytes,StandardCharsets.UTF_8));
                if(!(parsed instanceof Map<?,?> root)||!(root.get("criteria") instanceof Map<?,?> criteria))
                    throw new IOException("invalid stock advancement "+id);
                var cs=new ArrayList<Criterion>();
                criteria.forEach((name,raw)->{
                    if(raw instanceof Map<?,?> c && c.get("trigger") instanceof String trigger)
                        cs.add(new Criterion((String)name,trigger,c.get("conditions") instanceof Map<?,?> m?m:Map.of()));
                });
                var requirements=new ArrayList<List<String>>();
                if(root.get("requirements") instanceof List<?> groups){
                    for(Object group:groups)if(group instanceof List<?> names)
                        requirements.add(names.stream().map(String.class::cast).toList());
                }else for(var c:cs)requirements.add(List.of(c.name));
                Map<?,?> reward=root.get("rewards") instanceof Map<?,?> r?r:Map.of();
                int xp=integer(reward.get("experience"),0);
                var recipes=new ArrayList<String>();
                if(reward.get("recipes") instanceof List<?> list)for(Object r:list)recipes.add((String)r);
                defs.put(id,new Definition(id,List.copyOf(cs),List.copyOf(requirements),xp,List.copyOf(recipes)));
            }
        }
        if(defs.size()!=1919)throw new IOException("unexpected stock advancement count");
        var tags=new HashMap<String,Set<String>>();
        for(var group:ConfigurationPackets.readTags(registry.tagPacket()))if(group.registry().equals("minecraft:item"))
            for(var tag:group.tags()){
                var names=new HashSet<String>();
                for(int id:tag.ids())names.add(StockItemData.name(id));
                tags.put("#"+tag.name(),Set.copyOf(names));
            }
        return new StockAdvancementCatalog(defs,tags,true);
    }
    Definition definition(String id){return definitions.get(id);}
    List<Listener> triggeredBy(String trigger){return triggers.getOrDefault(trigger,List.of());}
    private static int integer(Object value,int fallback){
        if(value instanceof NumberToken n)try{return Integer.parseInt(n.text());}catch(NumberFormatException ignored){}
        return fallback;
    }
    private static boolean range(Object value,int actual){
        if(value==null)return true;
        if(value instanceof NumberToken)return actual==integer(value,Integer.MIN_VALUE);
        if(!(value instanceof Map<?,?> r)||!Set.of("min","max").containsAll(r.keySet()))return false;
        return actual>=integer(r.get("min"),Integer.MIN_VALUE)&&actual<=integer(r.get("max"),Integer.MAX_VALUE);
    }
    boolean item(Object predicate,Stack stack){
        if(stack==null||!(predicate instanceof Map<?,?> p)||!Set.of("items","count").containsAll(p.keySet()))return false;
        if(!range(p.get("count"),stack.count()))return false;
        Object names=p.get("items");
        if(names==null)return true;
        return stack.item()<ScalarItemStacks.builtin().itemCount()&&matchesNames(names,StockItemData.name(stack.item()));
    }
    private boolean matchesNames(Object names,String item){
        if(names instanceof List<?> ids)return ids.stream().anyMatch(id->id instanceof String s&&hasItem(s,item));
        return names instanceof String s&&hasItem(s,item);
    }
    private boolean hasItem(String id,String item){
        boolean tag=id.startsWith("#");
        String raw=tag?id.substring(1):id;
        String key=raw.indexOf(':')<0?"minecraft:"+raw:raw.startsWith(":")?"minecraft"+raw:raw;
        return tag?itemTags.getOrDefault("#"+key,Set.of()).contains(item):key.equals(item);
    }
    List<Listener> inventoryCandidates(Stack changed){
        var all=triggeredBy("minecraft:inventory_changed");
        int item=changed==null?StockItemData.id("minecraft:air"):changed.item();
        if(item>=ScalarItemStacks.builtin().itemCount())return all;
        return inventoryPlans.computeIfAbsent(item,id->{
            String key=StockItemData.name(id);
            return all.stream().filter(row->{
                Object predicates=row.criterion().conditions().get("items");
                if(!(predicates instanceof List<?> list)||list.size()!=1||!(list.getFirst() instanceof Map<?,?> predicate))return true;
                Object ids=predicate.get("items");
                // Only a single explicit item selector can exclude a listener before full evaluation.
                if(!(ids instanceof String)&&!(ids instanceof List<?> l&&l.stream().allMatch(String.class::isInstance)))return true;
                return matchesNames(ids,key);
            }).toList();
        });
    }
    static final class InventoryEvent {
        final List<Stack> stacks;
        int occupied=-1,full;
        InventoryEvent(List<Stack> stacks){this.stacks=stacks;}
        void countSlots(){
            if(occupied>=0)return;
            occupied=0;
            for(var s:stacks)if(s!=null){
                occupied++;
                var max=ScalarItemStacks.builtin().effective(s,ScalarItemStacks.Component.MAX_STACK_SIZE);
                if(s.count()>=(max instanceof ScalarItemStacks.NumberValue n?n.value():1))full++;
            }
        }
    }
    boolean inventoryMatches(Map<?,?> cond,InventoryEvent inv,Stack changed){
        var stacks=inv.stacks;
        if(!Set.of("items","slots").containsAll(cond.keySet()))return false;
        if(cond.get("slots") instanceof Map<?,?> slots){
            if(!Set.of("occupied","empty","full").containsAll(slots.keySet()))return false;
            inv.countSlots();
            if(!range(slots.get("occupied"),inv.occupied)||!range(slots.get("empty"),stacks.size()-inv.occupied)
                    ||!range(slots.get("full"),inv.full))return false;
        }else if(cond.containsKey("slots"))return false;
        if(cond.get("items") instanceof List<?> predicates){
            if(predicates.size()==1)return item(predicates.getFirst(),changed);
            for(Object p:predicates)if(stacks.stream().noneMatch(s->item(p,s)))return false;
        }else if(cond.containsKey("items"))return false;
        return true;
    }
}
