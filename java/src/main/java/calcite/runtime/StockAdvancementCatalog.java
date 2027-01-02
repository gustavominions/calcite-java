package calcite.runtime;

import calcite.world.VerifiedVanillaBundle;
import calcite.data.JsonReader;
import calcite.data.JsonReader.NumberToken;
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
        boolean done(Set<?> obtained) {
            return !requirements.isEmpty()&&requirements.stream().allMatch(g->g.stream().anyMatch(obtained::contains));
        }
    }
    private final Map<String,Definition> definitions;
    private final Map<String,Set<String>> itemTags;
    private final Map<Object,ItemPlanSlot> itemPlans;
    record Listener(Definition definition,Criterion criterion) {}
    private final Map<String,List<Listener>> triggers;
    private final Map<String,List<Listener>> insertion;
    private final boolean verifiedBundle;
    private final List<String> registryOrder;
    final PlayerAdvancementLedger.LocationPlan locationPlan;
    private final Map<String,List<Listener>> recipes;
    private final Map<Map<?,?>,StockPlacedAdvancements.Plan> placedPlans;
    private final Map<Map<?,?>,StockCraftedAdvancements.Plan> craftedPlans;
    private final Set<Map<?,?>> waterEntryPlans;
    private final Map<Integer,List<Listener>> inventoryPlans=new java.util.concurrent.ConcurrentHashMap<>();
    StockAdvancementCatalog(Map<String,Definition> defs,Map<String,Set<String>> tags) {this(defs,tags,false);}
    private StockAdvancementCatalog(Map<String,Definition> defs,Map<String,Set<String>> tags,boolean verifiedBundle) {
        definitions=Map.copyOf(defs);itemTags=Map.copyOf(tags);this.verifiedBundle=verifiedBundle;
        var byTrigger=new HashMap<String,List<Listener>>();
        var source=new ArrayList<>(defs.values());
        // Registry resources are ordered by full file path (including .json).
        if(verifiedBundle)source.sort(java.util.Comparator.comparing(d->d.id()+".json"));
        registryOrder=verifiedBundle?source.stream().map(Definition::id).toList():List.of();
        for(var d:source){
            var criteria=new ArrayList<>(d.criteria());
            if(verifiedBundle){
                int mask=tableMask(criteria.size());
                criteria.sort(java.util.Comparator.comparingInt(c->bin(c.name().hashCode(),mask)));
            }
            var required=new HashSet<String>();
            d.requirements().forEach(required::addAll);
            for(var c:criteria)if(required.contains(c.name()))
                byTrigger.computeIfAbsent(c.trigger(),k->new ArrayList<>()).add(new Listener(d,c));
        }
        byTrigger.replaceAll((k,v)->List.copyOf(v));
        insertion=Map.copyOf(byTrigger);
        // Default and rebuilt trigger maps are the real native listener insertion sets;
        // each trigger's JavaHashMap capacity (not the global criterion count) orders keys.
        if(verifiedBundle)byTrigger.replaceAll((k,v)->bucketOrder(v));
        triggers=Map.copyOf(byTrigger);
        var unlocks=new HashMap<String,List<Listener>>();
        for(var row:triggeredBy("minecraft:recipe_unlocked")){
            var conditions=row.criterion().conditions();
            if(conditions.size()==1&&conditions.get("recipes") instanceof String id)
                unlocks.computeIfAbsent(id,k->new ArrayList<>()).add(row);
        }
        unlocks.replaceAll((k,v)->List.copyOf(v));recipes=Map.copyOf(unlocks);
        locationPlan=new PlayerAdvancementLedger.LocationPlan(insertion.getOrDefault("minecraft:location",List.of()));
        itemPlans=verifiedBundle?ownedItemPlans(source):Map.of();
        var placement=new java.util.IdentityHashMap<Map<?,?>,StockPlacedAdvancements.Plan>();
        if(verifiedBundle)for(var row:triggeredBy("minecraft:placed_block")){
            var plan=StockPlacedAdvancements.exact(row);
            if(plan!=null)placement.put(row.criterion().conditions(),plan);
        }
        placedPlans=java.util.Collections.unmodifiableMap(placement);
        var crafts=new java.util.IdentityHashMap<Map<?,?>,StockCraftedAdvancements.Plan>();
        if(verifiedBundle)for(var row:triggeredBy("minecraft:recipe_crafted")){
            var plan=StockCraftedAdvancements.exact(row);
            if(plan!=null)crafts.put(row.criterion().conditions(),plan);
        }
        craftedPlans=java.util.Collections.unmodifiableMap(crafts);
        var water=java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<Map<?,?>,Boolean>());
        if(verifiedBundle)for(var row:triggeredBy("minecraft:enter_block"))
            if(StockEnteredWater.exact(row))water.add(row.criterion().conditions());
        waterEntryPlans=java.util.Collections.unmodifiableSet(water);
    }
    private static List<Listener> bucketOrder(List<Listener> source){
        var ordered=new ArrayList<>(source);
        int mask=tableMask(ordered.size());
        ordered.sort(java.util.Comparator.comparingInt(l->bin(locationHash(l),mask)));
        return List.copyOf(ordered);
    }
    /** Native loaded rebuilds only trigger tables whose capacity changes. Live mutes
     * do not resize them again, and retained insertion order breaks equal-bin ties. */
    Map<String,List<Listener>> coldOrders(Set<String> loadedIds,java.util.function.Predicate<Listener> muted){
        if(!verifiedBundle)return Map.of();
        var removed=new HashMap<String,Integer>();
        // Like loaded() in the native owner, only look at advancements actually
        // named by the save before deciding which complete trigger maps to scan.
        for(String id:loadedIds){
            var d=definitions.get(id);
            if(d==null)continue;
            var required=new HashSet<String>();d.requirements().forEach(required::addAll);
            for(var c:d.criteria())if(required.contains(c.name())&&muted.test(new Listener(d,c)))
                removed.merge(c.trigger(),1,Integer::sum);
        }
        var rebuilt=new HashMap<String,List<Listener>>();
        for(var entry:removed.entrySet()){
            var rows=insertion.get(entry.getKey());
            int left=rows.size()-entry.getValue();
            if(left==0)rebuilt.put(entry.getKey(),List.of());
            else if(tableMask(left)!=tableMask(rows.size()))
                rebuilt.put(entry.getKey(),bucketOrder(rows.stream().filter(r->!muted.test(r)).toList()));
        }
        return Map.copyOf(rebuilt);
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
                        cs.add(new Criterion((String)name,trigger,c.get("conditions") instanceof Map<?,?> m?
                                (Map<?,?>)freezeCondition(m):Map.of()));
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
        for(var group:registry.tagGroups())if(group.registry().equals("minecraft:item"))
            for(var tag:group.tags()){
                var names=new HashSet<String>();
                for(int id:tag.ids())names.add(StockItemData.name(id));
                tags.put("#"+tag.name(),Set.copyOf(names));
            }
        return new StockAdvancementCatalog(defs,tags,true);
    }
    // These maps/lists came solely from the verified local JSON capture.
    // Wrap private parsed containers in place; package callers never acquire
    // mutable source predicates, and synthetic caller-owned maps stay untouched.
    @SuppressWarnings("unchecked")
    private static Object freezeCondition(Object value){
        if(value instanceof Map<?,?> raw){
            var map=(Map<String,Object>)raw;map.replaceAll((name,child)->freezeCondition(child));
            return java.util.Collections.unmodifiableMap(map);
        }
        if(value instanceof List<?> raw){
            var list=(List<Object>)raw;list.replaceAll(StockAdvancementCatalog::freezeCondition);
            return java.util.Collections.unmodifiableList(list);
        }
        return value;
    }

    private Map<Object,ItemPlanSlot> ownedItemPlans(List<Definition> source){
        var owned=new java.util.IdentityHashMap<Object,ItemPlanSlot>();
        for(var d:source)for(var c:d.criteria()){
            var cond=c.conditions();
            switch(c.trigger()){
                case "minecraft:inventory_changed" -> {
                    if(cond.get("items") instanceof List<?> items)for(var p:items)addPlan(owned,p);
                }
                case "minecraft:consume_item" -> addPlan(owned,cond.get("item"));
                case "minecraft:recipe_crafted" -> {
                    if(cond.get("ingredients") instanceof List<?> items)for(var p:items)addPlan(owned,p);
                }
                case "minecraft:location" -> {
                    Object player=cond.get("player");
                    if(player instanceof List<?> list&&list.size()==1)player=list.getFirst();
                    if(player instanceof Map<?,?> row&&row.get("predicate") instanceof Map<?,?> entity
                            &&entity.get("minecraft:equipment") instanceof Map<?,?> equipment)
                        addPlan(owned,equipment.get("feet"));
                }
                default -> { }
            }
        }
        return java.util.Collections.unmodifiableMap(owned);
    }
    private static void addPlan(Map<Object,ItemPlanSlot> owned,Object value){
        if(value instanceof Map<?,?> map)owned.computeIfAbsent(map,ignored->new ItemPlanSlot(map));
    }

    // Native ItemPredicate retains its typed holder set and count range.
    // Build lazily only for exact verified-source predicates, never for a
    // mutable/synthetic caller map or an unsupported feature.
    private static final class ItemPlanSlot {
        private final Map<?,?> source;
        private volatile ItemPlan compiled;
        ItemPlanSlot(Map<?,?> source){this.source=source;}
        ItemPlan get(StockAdvancementCatalog owner){
            var current=compiled;
            if(current!=null)return current;
            synchronized(this){
                if(compiled==null)compiled=owner.compileItem(source);
                return compiled;
            }
        }
    }
    private record ItemPlan(boolean valid,int min,int max,boolean any,int single,long[] members){
        boolean matches(Stack stack){
            if(!valid||stack.count()<min||stack.count()>max)return false;
            if(any)return true;
            int id=stack.item();
            if(single>=0)return id==single;
            int word=id>>>6;
            return word<members.length&&(members[word]&(1L<<(id&63)))!=0;
        }
    }
    private static final ItemPlan NO_ITEM=new ItemPlan(false,0,0,false,-1,new long[0]);
    private ItemPlan compileItem(Map<?,?> p){
        if(!Set.of("items","count").containsAll(p.keySet()))return NO_ITEM;
        int min=Integer.MIN_VALUE,max=Integer.MAX_VALUE;
        Object count=p.get("count");
        if(count instanceof NumberToken)min=max=integer(count,Integer.MIN_VALUE);
        else if(count!=null){
            if(!(count instanceof Map<?,?> r)||!Set.of("min","max").containsAll(r.keySet()))return NO_ITEM;
            min=integer(r.get("min"),Integer.MIN_VALUE);max=integer(r.get("max"),Integer.MAX_VALUE);
        }
        Object names=p.get("items");
        if(names==null)return new ItemPlan(true,min,max,true,-1,new long[0]);
        var bits=new java.util.BitSet();
        if(names instanceof List<?> list)for(Object id:list){if(id instanceof String name)addItems(bits,name);}
        else if(names instanceof String name)addItems(bits,name);
        int single=bits.cardinality()==1?bits.nextSetBit(0):-1;
        return new ItemPlan(true,min,max,false,single,single<0?bits.toLongArray():new long[0]);
    }
    private void addItems(java.util.BitSet bits,String id){
        boolean tag=id.startsWith("#");
        String key=canonicalItem(tag?id.substring(1):id);
        if(tag){for(String item:itemTags.getOrDefault("#"+key,Set.of()))addItem(bits,item);}
        else addItem(bits,key);
    }
    private static void addItem(java.util.BitSet bits,String name){
        try{int value=StockItemData.id(name);if(value>=0&&value<ScalarItemStacks.builtin().itemCount())bits.set(value);}
        catch(IllegalArgumentException absent){/* The old name test could not match it either. */}
    }
    private static String canonicalItem(String raw){
        return raw.indexOf(':')<0?"minecraft:"+raw:raw.startsWith(":")?"minecraft"+raw:raw;
    }

    Definition definition(String id){return definitions.get(id);}
    List<String> registryOrder(){return registryOrder;}
    StockPlacedAdvancements.Plan placedPlan(Map<?,?> conditions){return placedPlans.get(conditions);}
    StockCraftedAdvancements.Plan craftedPlan(Map<?,?> conditions){return craftedPlans.get(conditions);}
    boolean verifiedCraftExclusive(Definition d){
        if(!verifiedBundle||!StockCraftedAdvancements.ALL.equals(d.id()))return false;
        return d.criteria().size()==8&&d.criteria().stream().allMatch(c->craftedPlans.containsKey(c.conditions()));
    }
    // The pinned source currently has one unconditional BREWED_POTION listener.
    // An altered/synthetic catalog must not gain this event through this owner.
    boolean brewedPotionPlan(){
        if(!verifiedBundle)return false;
        var rows=triggeredBy("minecraft:brewed_potion");
        if(rows.size()!=1)return false;
        var row=rows.getFirst();var def=row.definition();var criterion=row.criterion();
        return def.id().equals("minecraft:nether/brew_potion")&&criterion.name().equals("potion")&&
                criterion.conditions().isEmpty()&&def.criteria().size()==1&&def.requirements().equals(List.of(List.of("potion")))&&
                def.experience()==0&&def.recipes().isEmpty();
    }
    /** The verified full stock catalog has no enter_block criterion for
     * lava. Unknown holder sets or custom definitions are not guesses. */
    boolean quietStockLavaEntry(){
        if(!verifiedBundle)return false;
        for(var row:triggeredBy("minecraft:enter_block")){
            Object blocks=row.criterion().conditions().get("blocks");
            if(!"minecraft:water".equals(blocks)&&!"minecraft:end_gateway".equals(blocks))return false;
        }
        return true;
    }
    /** No omitted hurt-player criteria for an unarmed attackerless
     * ordinary fire hit. The verified stock one requires blocking. */
    boolean quietStockFireHurt(){
        if(!verifiedBundle)return false;
        for(var row:triggeredBy("minecraft:entity_hurt_player")){
            if(!(row.criterion().conditions().get("damage") instanceof Map<?,?> damage)||
                    !Boolean.TRUE.equals(damage.get("blocked")))return false;
        }
        return true;
    }
    boolean waterEntryPlan(Map<?,?> conditions){return waterEntryPlans.contains(conditions);}
    List<Listener> recipeCandidates(String id){return recipes.getOrDefault(id,List.of());}
    List<Listener> triggeredBy(String trigger){return triggers.getOrDefault(trigger,List.of());}
    /** No omitted GENERATE_LOOT award on the fixed chest subset. The
     * pinned catalogue is complete; refuse unknown holder-set encodings,
     * including tags, rather than assuming they name no chest. */
    boolean quietSeededStockChests(){
        if(!verifiedBundle)return false;
        for(var row:triggeredBy("minecraft:player_generates_container_loot")){
            if(!(row.criterion().conditions().get("loot_tables") instanceof String id)||id.startsWith("#"))return false;
            String full=id.indexOf(':')<0?"minecraft:"+id:id;
            for(var table:StockBlockLoot.AuthoredEnchantedTable.values())
                if(table.key.startsWith("chests/")&&full.equals("minecraft:"+table.key))return false;
        }
        return true;
    }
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
        if(stack==null||predicate==null)return false;
        var plan=itemPlans.get(predicate);
        if(plan!=null)return plan.get(this).matches(stack);
        if(!(predicate instanceof Map<?,?> p)||!Set.of("items","count").containsAll(p.keySet()))return false;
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
        String key=canonicalItem(raw);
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
