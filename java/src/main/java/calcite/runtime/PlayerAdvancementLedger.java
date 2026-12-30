package calcite.runtime;

import calcite.data.JsonReader;
import calcite.data.ProgressJson;
import calcite.world.HistoricalPlayerProgress;
import calcite.world.SavedAdvancementProgress;
import calcite.wire.MinecraftProtocol;
import calcite.wire.ScalarItemStacks.Stack;
import java.io.IOException;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Owner-lane advancement claims. Unsupported triggers leave their criteria untouched. */
final class PlayerAdvancementLedger {
    private final StockAdvancementCatalog catalog;
    private final LinkedHashMap<String,Object> document=new LinkedHashMap<>();
    private final Map<String,String> savedKeys=new java.util.HashMap<>();
    private final List<String> loadedOrder;
    private final Map<String,List<StockAdvancementCatalog.Listener>> listening=new java.util.HashMap<>();
    private final Set<String> completed=new java.util.HashSet<>();
    private final Map<String,List<StockAdvancementCatalog.Listener>> coldOrders;
    private final Map<StockAdvancementCatalog.Listener,Integer> coldInventoryRanks;
    private final Map<Integer,List<StockAdvancementCatalog.Listener>> coldInventoryPlans=new java.util.HashMap<>();
    private List<Stack> lastInventory;
    private final List<LocRow> ownLocationOrder;
    private java.util.BitSet activeLocations;
    private boolean tickChecked;
    private boolean noWaterEntries;
    private List<String> exclusiveCraftOrder;
    private boolean changed;
    PlayerAdvancementLedger(StockAdvancementCatalog catalog,HistoricalPlayerProgress.Loaded loaded)throws IOException {
        this.catalog=catalog;
        List<String> order=List.of();
        if(loaded!=null){
            if(loaded.fallback()!=HistoricalPlayerProgress.Fallback.NONE||loaded.version()==null
                    ||loaded.version()>MinecraftProtocol.DATA_VERSION)throw new IOException("advancement upgrade unavailable");
            try {order=SavedAdvancementProgress.read(loaded.data()).stream().map(SavedAdvancementProgress.Progress::id).toList();}
            catch(IllegalArgumentException invalid){throw new IOException("invalid saved advancement claims",invalid);}
            if(loaded.data() instanceof Map<?,?> m)for(var e:m.entrySet())
                if(!e.getKey().equals("DataVersion"))document.put((String)e.getKey(),e.getValue());
        }
        loadedOrder=order;
        for(String key:document.keySet()){
            String id=key.indexOf(':')<0?"minecraft:"+key:key.startsWith(":")?"minecraft"+key:key;
            savedKeys.putIfAbsent(id,key);
        }
        for(String id:savedKeys.keySet()){
            var d=catalog.definition(id);
            if(d!=null&&document.get(key(id)) instanceof Map<?,?> fields&&fields.get("criteria") instanceof Map<?,?> criteria
                    &&d.done(criteria.keySet()))completed.add(id);
        }
        coldOrders=document.isEmpty()?Map.of():catalog.coldOrders(savedKeys.keySet(),this::muted);
        var cold=coldOrders.get("minecraft:inventory_changed");
        if(cold==null)coldInventoryRanks=null;
        else{
            var ranks=new java.util.IdentityHashMap<StockAdvancementCatalog.Listener,Integer>();
            for(int i=0;i<cold.size();i++)ranks.put(cold.get(i),i);
            coldInventoryRanks=ranks;
        }
        // Native retains default ordinals for pre-reads after a cold open, but a
        // smaller player table settles matches in its own (rebuilt) bucket order.
        ownLocationOrder=document.isEmpty()?catalog.locationPlan.defaults:catalog.locationPlan.coldOrder(this);
    }
    record Reward(int experience,List<String> recipes) {}
    private String key(String id){return document.containsKey(id)?id:savedKeys.getOrDefault(id,id);}
    private boolean obtained(StockAdvancementCatalog.Listener row){
        Object saved=document.get(key(row.definition().id()));
        return saved instanceof Map<?,?> fields&&fields.get("criteria") instanceof Map<?,?> criteria
                &&criteria.containsKey(row.criterion().name());
    }
    private boolean muted(StockAdvancementCatalog.Listener row){
        return completed.contains(row.definition().id())||obtained(row);
    }
    private List<StockAdvancementCatalog.Listener> eligible(List<StockAdvancementCatalog.Listener> all){
        ArrayList<StockAdvancementCatalog.Listener> left=null;
        for(int i=0;i<all.size();i++){
            var row=all.get(i);
            if(muted(row)){if(left==null)left=new ArrayList<>(all.subList(0,i));}
            else if(left!=null)left.add(row);
        }
        return left==null?all:List.copyOf(left);
    }
    private List<StockAdvancementCatalog.Listener> sourceListeners(String trigger){
        String name="minecraft:"+trigger;
        return coldOrders.getOrDefault(name,catalog.triggeredBy(name));
    }
    private List<StockAdvancementCatalog.Listener> listeners(String trigger){
        return listening.computeIfAbsent(trigger,t->eligible(sourceListeners(t)));
    }
    private List<StockAdvancementCatalog.Listener> inventoryCandidates(Stack changed){
        var defaults=catalog.inventoryCandidates(changed);
        if(coldInventoryRanks==null)return defaults;
        int item=changed==null?-1:changed.item()<calcite.wire.ScalarItemStacks.builtin().itemCount()?changed.item():-2;
        return coldInventoryPlans.computeIfAbsent(item,key->{
            var selected=defaults.stream().filter(coldInventoryRanks::containsKey).collect(java.util.stream.Collectors.toCollection(ArrayList::new));
            selected.sort(java.util.Comparator.comparingInt(coldInventoryRanks::get));
            return List.copyOf(selected);
        });
    }
    private List<Reward> event(String trigger,long now,java.util.function.Predicate<Map<?,?>> matches){
        var rows=listeners(trigger);
        if(rows.isEmpty())return List.of();
        var rewards=new ArrayList<Reward>();
        boolean claimed=false;
        // All matches in this invocation are collected before the first award. A
        // simultaneously matching OR sibling can still be awarded (native award_all).
        var matchesNow=rows.stream().filter(r->matches.test(r.criterion().conditions())).toList();
        for(var row:matchesNow){
            award(row.definition(),row.criterion().name(),now,rewards);
            claimed=true;
        }
        if(claimed)listening.put(trigger,eligible(rows));
        return rewards;
    }
    List<Reward> tick(long now){
        if(tickChecked)return List.of();
        tickChecked=true;
        return event("tick",now,Map::isEmpty);
    }
    /** CAL-3051: the stock LOCATION trigger is polled on the player's own 20th ticks. */
    List<Reward> location(int ownTicks,String dimension,calcite.game.Vec3 position,TicketedStockLevel level,long now){
        return location(ownTicks,dimension,position,new LocationWorld(){
            public java.util.Optional<String> biome(calcite.game.BlockPos at){return level.locationBiome(at);}
            public List<String> references(calcite.game.BlockPos at){return level.locationReferences(at);}
            public boolean piece(calcite.game.BlockPos at,String id){return level.structureContains(at,id,true,0);}
        },now);
    }
    List<Reward> location(int ownTicks,String dimension,calcite.game.AuthoritativeMovement.Physics physics,
                          calcite.game.PlayerInventory<Stack> inventory,TicketedStockLevel level,long now){
        return location(ownTicks,dimension,physics.position(),new LocationWorld(){
            public java.util.Optional<String> biome(calcite.game.BlockPos at){return level.locationBiome(at);}
            public List<String> references(calcite.game.BlockPos at){return level.locationReferences(at);}
            public boolean piece(calcite.game.BlockPos at,String id){return level.structureContains(at,id,true,0);}
            public Stack wornFeet(){return inventory.worn(calcite.game.PlayerInventory.Equipment.FEET);}
            public java.util.Optional<String> steppingOn(){
                // Native stood_on_at: getOnPos at 1.0e-5F, not the .2F fall/sound block.
                if(!physics.onGround())return java.util.Optional.empty();
                var at=StockLanding.onBlock(level,physics.position(),physics.supportingBlock(),1.0e-5F);
                var state=level.block(at);
                if(state.isEmpty())return java.util.Optional.empty();
                var registry=calcite.world.VanillaWorldRegistries.v26_4_1();
                return java.util.Optional.of(registry.blockName(registry.blockType(state.getAsInt())));
            }
        },now);
    }
    interface LocationWorld {
        java.util.Optional<String> biome(calcite.game.BlockPos at);
        List<String> references(calcite.game.BlockPos at);
        boolean piece(calcite.game.BlockPos at,String id);
        default Stack wornFeet(){return null;}
        default java.util.Optional<String> steppingOn(){return java.util.Optional.empty();}
    }
    private record LocRow(int ord,StockAdvancementCatalog.Listener listener,LocationQuery query,
                          String directBiome,boolean structurePrecheck,boolean needsStructure,String fastBiome){}
    /** Shared per source catalog, never per player/tick. Only proved stock predicates enter
     * the execution lanes; unsupported predicates still occupy their native ordinal. */
    static final class LocationPlan {
        final List<LocRow> defaults,insertion,prereads,complexBiomes,general;
        final Map<String,List<LocRow>> byBiome,byDimension;
        LocationPlan(List<StockAdvancementCatalog.Listener> source){
            var ordered=new ArrayList<>(source);
            int mask=StockAdvancementCatalog.tableMask(ordered.size());
            ordered.sort(java.util.Comparator.comparingInt(l->StockAdvancementCatalog.bin(StockAdvancementCatalog.locationHash(l),mask)));
            var ranks=new java.util.IdentityHashMap<StockAdvancementCatalog.Listener,LocRow>();
            var all=new ArrayList<LocRow>();var pre=new ArrayList<LocRow>();var complex=new ArrayList<LocRow>();var any=new ArrayList<LocRow>();
            var byB=new java.util.HashMap<String,List<LocRow>>();var byD=new java.util.HashMap<String,List<LocRow>>();
            for(var l:ordered){
                var c=l.criterion().conditions();var q=LocationQuery.read(c);
                Map<?,?> place=Map.of(),entity=Map.of();
                Object root=c.get("player");
                if(root instanceof List<?> xs&&xs.size()==1)root=xs.getFirst();
                if(root instanceof Map<?,?> m&&m.get("predicate") instanceof Map<?,?> e){
                    entity=e;Object loc=e.containsKey("minecraft:location")?e.get("minecraft:location"):e.get("location");
                    if(loc instanceof Map<?,?> p)place=p;
                }
                String fast=q!=null&&q.biomes!=null&&place.get("biomes") instanceof String?q.biomes.getFirst():null;
                boolean biomeOnly=q!=null&&entity.size()==1&&place.size()==1&&fast!=null;
                if(fast!=null){
                    try{calcite.world.VanillaWorldRegistries.v26_4_1().biomes().decode(new calcite.wire.NbtCodec.StringTag(fast));}
                    catch(IllegalArgumentException unregistered){fast=null;}
                }
                boolean pure=biomeOnly&&fast!=null;
                boolean str=q!=null&&entity.size()==1&&q.structures!=null&&place.size()==1+(q.dimension!=null?1:0)+(fast!=null?1:0);
                boolean preStr=str&&q.dimension==null&&fast==null;
                var row=new LocRow(all.size(),l,q,pure?fast:null,preStr,str,fast);
                all.add(row);ranks.put(l,row);
                if(q==null)continue;
                if(preStr||pure)pre.add(row);
                if(pure)byB.computeIfAbsent(fast,k->new ArrayList<>()).add(row);
                else if(biomeOnly)complex.add(row);
                else if(q.dimension!=null)byD.computeIfAbsent(q.dimension,k->new ArrayList<>()).add(row);
                else any.add(row);
            }
            insertion=source.stream().map(ranks::get).toList();defaults=List.copyOf(all);
            prereads=List.copyOf(pre);complexBiomes=List.copyOf(complex);general=List.copyOf(any);byBiome=Map.copyOf(byB);byDimension=Map.copyOf(byD);
        }
        List<LocRow> coldOrder(PlayerAdvancementLedger owner){
            var mine=new ArrayList<LocRow>();
            for(var r:insertion)if(!owner.locationMuted(r.listener))mine.add(r);
            int mask=StockAdvancementCatalog.tableMask(mine.size());
            if(mask==StockAdvancementCatalog.tableMask(defaults.size()))return defaults;
            mine.sort(java.util.Comparator.comparingInt(r->StockAdvancementCatalog.bin(StockAdvancementCatalog.locationHash(r.listener),mask)));
            return List.copyOf(mine);
        }
    }
    List<Reward> location(int ownTicks,String dimension,calcite.game.Vec3 position,LocationWorld world,long now){
        if(ownTicks%20!=0)return List.of();
        var plan=catalog.locationPlan;
        if(activeLocations==null){
            activeLocations=new java.util.BitSet();
            for(var r:plan.defaults)if(r.query!=null&&!locationMuted(r.listener))activeLocations.set(r.ord);
        }
        var active=activeLocations;if(active.isEmpty())return List.of();
        var reads=new LocationReads(position,world);
        var hits=new java.util.BitSet();
        for(var r:plan.prereads){
            if(!active.get(r.ord))continue;
            if(r.structurePrecheck){reads.references();continue;}
            var biome=reads.biome();
            if(biome.isPresent())for(var b:plan.byBiome.getOrDefault(biome.get(),List.of()))if(active.get(b.ord))hits.set(b.ord);
            break;
        }
        evaluateLocation(plan.complexBiomes,active,dimension,position,reads,hits);
        evaluateLocation(plan.byDimension.getOrDefault(dimension,List.of()),active,dimension,position,reads,hits);
        evaluateLocation(plan.general,active,dimension,position,reads,hits);
        if(hits.isEmpty())return List.of();
        var rewards=new ArrayList<Reward>();
        for(var r:ownLocationOrder)if(hits.get(r.ord))award(r.listener.definition(),r.listener.criterion().name(),now,rewards);
        return List.copyOf(rewards);
    }
    private void evaluateLocation(List<LocRow> rows,java.util.BitSet active,String dim,calcite.game.Vec3 pos,LocationReads reads,java.util.BitSet hits){
        for(var r:rows)if(active.get(r.ord)){
            if(r.fastBiome!=null&&!r.fastBiome.equals(reads.biome().orElse(null)))continue;
            if(r.needsStructure&&reads.references().isEmpty())continue;
            if(r.query.matches(dim,pos,reads,catalog))hits.set(r.ord);
        }
    }
    private boolean locationMuted(StockAdvancementCatalog.Listener row){return muted(row);}
    private static final class LocationReads {
        final calcite.game.BlockPos at;
        final LocationWorld world;
        java.util.Optional<String> biome;
        List<String> references;
        java.util.Optional<String> steppingOn;
        final Map<String,Boolean> pieces=new java.util.HashMap<>();
        LocationReads(calcite.game.Vec3 position,LocationWorld w){
            at=new calcite.game.BlockPos((int)Math.floor(position.x()),(int)Math.floor(position.y()),(int)Math.floor(position.z()));
            world=w;
        }
        java.util.Optional<String> biome(){if(biome==null)biome=world.biome(at);return biome;}
        List<String> references(){if(references==null)references=world.references(at);return references;}
        boolean biome(List<String> names){
            biome();
            return biome.isPresent()&&names.contains(biome.orElseThrow());
        }
        boolean stepped(List<String> names){
            if(steppingOn==null)steppingOn=world.steppingOn();
            return steppingOn.isPresent()&&names.contains(steppingOn.orElseThrow());
        }
        boolean structure(List<String> names){
            references();
            boolean matched=false;
            // Each relevant reference is examined in the column's order, by piece not whole start bounds.
            for(String id:references)if(names.contains(id))
                matched|=pieces.computeIfAbsent(id,key->world.piece(at,key));
            return matched;
        }
    }
    private record LocationQuery(String dimension,Map<?,?> position,List<String> biomes,List<String> structures,
                                 Map<?,?> feet,List<String> steppingOn){
        static LocationQuery read(Map<?,?> condition){
            if(condition.isEmpty())return new LocationQuery(null,Map.of(),null,null,null,null);
            if(condition.size()!=1||!condition.containsKey("player"))return null;
            Object player=condition.get("player");
            if(player instanceof List<?> list){
                if(list.size()!=1)return null;
                player=list.getFirst();
            }
            if(!(player instanceof Map<?,?> predicate)||predicate.size()!=3
                    ||!"minecraft:entity_properties".equals(predicate.get("type"))||!"this".equals(predicate.get("entity"))
                    ||!(predicate.get("predicate") instanceof Map<?,?> entity)
                    ||!Set.of("minecraft:location","location","minecraft:equipment","minecraft:stepping_on").containsAll(entity.keySet())
                    ||entity.containsKey("minecraft:location")&&entity.containsKey("location"))return null;
            Map<?,?> location=Map.of();
            if(entity.containsKey("minecraft:location")||entity.containsKey("location")){
                Object value=entity.containsKey("minecraft:location")?entity.get("minecraft:location"):entity.get("location");
                if(!(value instanceof Map<?,?> loc)||!Set.of("dimension","position","biomes","structures").containsAll(loc.keySet()))
                    return null;
                location=loc;
            }
            Map<?,?> feet=null;
            if(entity.containsKey("minecraft:equipment")){
                if(!(entity.get("minecraft:equipment") instanceof Map<?,?> equipment)||equipment.size()!=1
                        ||!(equipment.get("feet") instanceof Map<?,?> item)||!Set.of("items","count").containsAll(item.keySet()))return null;
                feet=item;
            }
            List<String> steppingOn=null;
            if(entity.containsKey("minecraft:stepping_on")){
                if(!(entity.get("minecraft:stepping_on") instanceof Map<?,?> step)||step.size()!=1
                        ||!(step.get("block") instanceof Map<?,?> block)||block.size()!=1||!block.containsKey("blocks"))return null;
                steppingOn=names(block.get("blocks"));
                if(steppingOn==null)return null;
            }
            String dimension=null;
            if(location.containsKey("dimension")){
                if(!(location.get("dimension") instanceof String d)||resource(d)==null)return null;
                dimension=d; // native compares the exact dimension key.
            }
            Map<?,?> pos=Map.of();
            if(location.containsKey("position")){
                if(!(location.get("position") instanceof Map<?,?> p)||!Set.of("x","y","z").containsAll(p.keySet()))return null;
                pos=p;
            }
            List<String> biomes=location.containsKey("biomes")?names(location.get("biomes")):null;
            List<String> structures=location.containsKey("structures")?names(location.get("structures")):null;
            if(location.containsKey("biomes")&&biomes==null||location.containsKey("structures")&&structures==null)return null;
            return new LocationQuery(dimension,pos,biomes,structures,feet,steppingOn);
        }
        private static String resource(Object value){
            if(!(value instanceof String s)||s.startsWith("#"))return null; // no detached tag resolution here.
            int split=s.indexOf(':');
            String ns=split<=0?"minecraft":s.substring(0,split),path=split<0?s:s.substring(split+1);
            return ns.matches("[a-z0-9_.-]+")&&!ns.equals("..")&&path.matches("[a-z0-9/._-]+")?ns+":"+path:null;
        }
        private static List<String> names(Object value){
            var names=new ArrayList<String>();
            if(value instanceof List<?> list){
                for(Object item:list){String name=resource(item);if(name==null)return null;names.add(name);}
            }else{String name=resource(value);if(name==null)return null;names.add(name);}
            return List.copyOf(names);
        }
        boolean matches(String actual,calcite.game.Vec3 at,LocationReads reads,StockAdvancementCatalog catalog){
            return (dimension==null||dimension.equals(actual))
                    &&numberRange(position.get("x"),at.x())&&numberRange(position.get("y"),at.y())&&numberRange(position.get("z"),at.z())
                    &&(feet==null||catalog.item(feet,reads.world.wornFeet()))
                    &&(biomes==null||reads.biome(biomes))&&(structures==null||reads.structure(structures))
                    &&(steppingOn==null||reads.stepped(steppingOn));
        }
    }
    List<Reward> slept(long now){return event("slept_in_bed",now,Map::isEmpty);}
    /** Location/distance predicates used by the pinned fall_from_height criterion. */
    List<Reward> fell(calcite.game.Vec3 start,calcite.game.Vec3 end,long now){
        return event("fall_from_height",now,c->{
            if(!Set.of("start_position","distance","player").containsAll(c.keySet()))return false;
            if(c.containsKey("start_position")&&!height(c.get("start_position"),start.y()))return false;
            if(c.containsKey("distance")){
                if(!(c.get("distance") instanceof Map<?,?> d)||!Set.of("y").containsAll(d.keySet())
                        ||!numberRange(d.get("y"),Math.abs(start.y()-end.y())))return false;
            }
            if(!c.containsKey("player"))return true;
            if(!(c.get("player") instanceof Map<?,?> p)||p.size()!=3
                    ||!"minecraft:entity_properties".equals(p.get("type"))||!"this".equals(p.get("entity"))
                    ||!(p.get("predicate") instanceof Map<?,?> predicates)||predicates.size()!=1)return false;
            return height(predicates.get("minecraft:location"),end.y());
        });
    }
    private static boolean height(Object raw,double y){
        return raw instanceof Map<?,?> location&&location.size()==1
                &&location.get("position") instanceof Map<?,?> position&&Set.of("y").containsAll(position.keySet())
                &&numberRange(position.get("y"),y);
    }
    private static boolean numberRange(Object raw,double value){
        if(raw==null)return true;
        if(raw instanceof JsonReader.NumberToken number)return value==finite(number);
        if(!(raw instanceof Map<?,?> range)||!Set.of("min","max").containsAll(range.keySet()))return false;
        return (!range.containsKey("min")||value>=finite(range.get("min")))
                &&(!range.containsKey("max")||value<=finite(range.get("max")));
    }
    private static double finite(Object raw){
        if(!(raw instanceof JsonReader.NumberToken n))return Double.NaN;
        try{double v=Double.parseDouble(n.text());return Double.isFinite(v)?v:Double.NaN;}
        catch(NumberFormatException invalid){return Double.NaN;}
    }
    List<Reward> dimension(String from,String to,long now){
        return event("changed_dimension",now,c->Set.of("from","to").containsAll(c.keySet())
                &&(!c.containsKey("from")||from.equals(c.get("from")))&&(!c.containsKey("to")||to.equals(c.get("to"))));
    }
    List<Reward> consumed(Stack stack,long now){
        return event("consume_item",now,c->Set.of("item").containsAll(c.keySet())
                &&(!c.containsKey("item")||catalog.item(c.get("item"),stack)));
    }
    /** Only the already-consumed authentic stock totem issues this receipt. */
    List<Reward> usedTotem(Stack stack,long now){
        return event("used_totem",now,c->Set.of("item").containsAll(c.keySet())
                &&(!c.containsKey("item")||catalog.item(c.get("item"),stack)));
    }
    List<Reward> recipe(String id,long now){
        var candidates=catalog.recipeCandidates(id);
        if(candidates.isEmpty())return List.of();
        // The pinned stock catalog has one direct listener per recipe; if a
        // supported direct group has multiple matches, retain its cold rank.
        if(candidates.size()>1&&coldOrders.containsKey("minecraft:recipe_unlocked")){
            var selected=candidates;
            candidates=sourceListeners("recipe_unlocked").stream().filter(selected::contains).toList();
        }
        var matched=candidates.stream().filter(r->!muted(r)).toList();
        if(matched.isEmpty())return List.of();
        var rewards=new ArrayList<Reward>();
        for(var row:matched)award(row.definition(),row.criterion().name(),now,rewards);
        return rewards;
    }
    /** This is only called from owner-issued successful craft/result slot receipts,
     * not a client recipe-book action. Selected stock declarations only. */
    List<Reward> crafted(StockPlayInventoryOwner.CraftReceipt receipt,long now){
        return event("recipe_crafted",now,c->{
            var plan=catalog.craftedPlan(c);
            return plan!=null&&plan.holds(catalog,receipt.recipe(),receipt.grid());
        });
    }
    boolean hasWaterEntryListeners(){
        if(noWaterEntries)return false;
        for(var row:listeners("enter_block"))if(catalog.waterEntryPlan(row.criterion().conditions()))return true;
        noWaterEntries=true;return false;
    }
    /** Native SimpleCriterionTrigger collects its matches at the contact,
     * then awards each and settles its own recipe reward before the next. */
    void enteredWater(long now,java.util.function.Consumer<Reward> sink){
        if(!hasWaterEntryListeners())return;
        var rows=listeners("enter_block");
        var matched=rows.stream().filter(r->catalog.waterEntryPlan(r.criterion().conditions())).toList();
        for(var row:matched){
            var rewards=new ArrayList<Reward>(1);
            award(row.definition(),row.criterion().name(),now,rewards);
            for(var reward:rewards)sink.accept(reward);
        }
        listening.put("enter_block",eligible(rows));
    }
    /** Native PotionSlot.onTake reaches BREWED_POTION only where the
     * taken stack actually has the effective potion_contents component. */
    List<Reward> brewed(Stack stack,long now){
        if(!catalog.brewedPotionPlan()||stack==null||
                !(calcite.wire.ScalarItemStacks.builtin().effective(stack,calcite.wire.ScalarItemStacks.Component.POTION_CONTENTS)
                        instanceof calcite.wire.ScalarItemStacks.PotionValue))return List.of();
        return event("brewed_potion",now,Map::isEmpty);
    }
    List<Reward> placed(String state,long now){
        return placed(state,null,null,0,now);
    }
    /** Existing committed stock placement, queried only through its held no-load world view. */
    List<Reward> placedAt(calcite.game.BlockPos at,LivePlayWorld world,long now){
        return placedAt(at,null,world,now);
    }
    List<Reward> placedAt(calcite.game.BlockPos at,String captured,LivePlayWorld world,long now){
        if(listeners("placed_block").isEmpty())return List.of();
        var state=world.state(at);
        if(state.isEmpty())return captured==null?List.of():placed(captured,now);
        int actual=state.getAsInt();var r=calcite.world.VanillaWorldRegistries.v26_4_1();
        if(actual<0||actual>=r.blockStates().size())return captured==null?List.of():placed(captured,now);
        // Existing simple match_block callers keep their prior captured-state semantics.
        // Only the new exact location plans use the current committed origin/neighbor state.
        return placed(captured==null?r.commandText(actual):captured,at,world,actual,now);
    }
    private List<Reward> placed(String state,calcite.game.BlockPos at,LivePlayWorld world,int actual,long now){
        if(listeners("placed_block").isEmpty())return List.of();
        int bracket=state.indexOf('[');
        String block=bracket<0?state:state.substring(0,bracket);
        var properties=new java.util.HashMap<String,String>();
        if(bracket>=0)for(String part:state.substring(bracket+1,state.length()-1).split(",")){
            int equals=part.indexOf('=');if(equals>0)properties.put(part.substring(0,equals),part.substring(equals+1));
        }
        return event("placed_block",now,c->{
            if(world!=null){
                var plan=catalog.placedPlan(c);
                if(plan!=null)return plan.holds(actual,at,world::state);
            }
            if(c.size()!=1||!(c.get("location") instanceof Map<?,?> location)
                    ||!"minecraft:match_block".equals(location.get("type"))
                    ||!Set.of("type","blocks","state").containsAll(location.keySet()))return false;
            Object blocks=location.get("blocks");
            if(!(blocks==null||block.equals(blocks)||(blocks instanceof List<?> list&&list.contains(block))))return false;
            if(location.get("state") instanceof Map<?,?> required)
                for(var e:required.entrySet())if(!e.getValue().equals(properties.get(e.getKey())))return false;
            return true;
        });
    }
    List<Reward> killed(String type,long now){
        return event("player_killed_entity",now,c->{
            if(!Set.of("entity").containsAll(c.keySet()))return false;
            if(!c.containsKey("entity"))return true;
            if(!(c.get("entity") instanceof Map<?,?> entity)||!"minecraft:entity_properties".equals(entity.get("type"))
                    ||!"this".equals(entity.get("entity"))||!(entity.get("predicate") instanceof Map<?,?> predicate)
                    ||predicate.size()!=1)return false;
            return type.equals(predicate.get("minecraft:entity_type"));
        });
    }
    /** The owner's real visible slot listener, not a periodic inventory census.
     * Native pre-collects matches for this changed stack and processes each
     * completion's rewards (including nested recipe events) before the next. */
    void inventoryChanged(calcite.game.PlayerInventory<Stack> inv,Stack changed,long now,
                          java.util.function.Consumer<Reward> sink){
        if(listeners("inventory_changed").isEmpty())return;
        var stacks=new ArrayList<Stack>(43);
        for(int slot=5;slot<=45;slot++)stacks.add(inv.menuSlot(slot));
        stacks.add(inv.worn(calcite.game.PlayerInventory.Equipment.BODY));
        stacks.add(inv.worn(calcite.game.PlayerInventory.Equipment.SADDLE));
        // The existing unsupported guest-screen census must restart from the
        // last observed real owner view, not the player's join snapshot.
        lastInventory=stacks;
        var current=new StockAdvancementCatalog.InventoryEvent(stacks);
        var matched=new ArrayList<StockAdvancementCatalog.Listener>();
        for(var row:inventoryCandidates(changed))
            if(!muted(row)&&catalog.inventoryMatches(row.criterion().conditions(),current,changed))matched.add(row);
        for(var row:matched){
            var rewards=new ArrayList<Reward>(1);
            award(row.definition(),row.criterion().name(),now,rewards);
            for(var reward:rewards)sink.accept(reward);
        }
    }
    List<Reward> inventory(calcite.game.PlayerInventory<Stack> inv,long now){
        var rows=listeners("inventory_changed");
        if(rows.isEmpty())return List.of();
        var previous=lastInventory;
        int first=5;
        while(first<=45&&java.util.Objects.equals(previous==null?null:previous.get(first-5),inv.menuSlot(first)))first++;
        if(first>45)return List.of();
        var stacks=new ArrayList<Stack>(43);
        for(int slot=5;slot<=45;slot++)stacks.add(inv.menuSlot(slot));
        stacks.add(inv.worn(calcite.game.PlayerInventory.Equipment.BODY));
        stacks.add(inv.worn(calcite.game.PlayerInventory.Equipment.SADDLE));
        lastInventory=stacks;
        var current=new StockAdvancementCatalog.InventoryEvent(stacks);
        var rewards=new ArrayList<Reward>();
        boolean claimed=false;
        for(int slot=first;slot<=45;slot++){
            var changed=stacks.get(slot-5);
            if(java.util.Objects.equals(previous==null?null:previous.get(slot-5),changed))continue;
            ArrayList<StockAdvancementCatalog.Listener> matched=null;
            for(var row:inventoryCandidates(changed)){
                if(muted(row)||!catalog.inventoryMatches(row.criterion().conditions(),current,changed))continue;
                if(matched==null)matched=new ArrayList<>();
                matched.add(row);
            }
            if(matched==null)continue;
            for(var row:matched){
                award(row.definition(),row.criterion().name(),now,rewards);
                claimed=true;
            }
        }
        if(claimed)listening.put("inventory_changed",eligible(rows));
        return rewards;
    }
    private void award(StockAdvancementCatalog.Definition d,String criterion,long now,List<Reward> rewards){
        String key=key(d.id());
        Object old=document.get(key);
        var fields=new LinkedHashMap<String,Object>();
        if(old instanceof Map<?,?> m)m.forEach((k,v)->fields.put((String)k,v));
        var criteria=new LinkedHashMap<String,Object>();
        if(fields.get("criteria") instanceof Map<?,?> m)for(var e:m.entrySet())criteria.put((String)e.getKey(),e.getValue());
        if(criteria.containsKey(criterion))return;
        boolean wasDone=d.done(criteria.keySet());
        boolean exclusive=catalog.verifiedCraftExclusive(d);
        if(exclusive&&exclusiveCraftOrder==null)
            exclusiveCraftOrder=StockCraftedAdvancements.exclusiveOrder(criteria.keySet());
        criteria.put(criterion,SavedAdvancementProgress.formatObtained(now,ZoneId.systemDefault()));
        if(exclusive&&!exclusiveCraftOrder.isEmpty()){
            // Native Progress.to_json re-inserts the obtained names in the
            // stored progress table's order. All eight fit its sixteen bins.
            var ordered=new LinkedHashMap<String,Object>();
            for(var name:exclusiveCraftOrder)if(criteria.containsKey(name))ordered.put(name,criteria.get(name));
            criteria.forEach(ordered::putIfAbsent);
            criteria=ordered;
        }
        boolean done=d.done(criteria.keySet());
        fields.put("criteria",criteria);fields.put("done",done);document.put(key,fields);changed=true;
        if(done)completed.add(d.id());
        // A completed alternative can also remove listeners of other triggers.
        listening.clear();
        if(activeLocations!=null)for(var r:catalog.locationPlan.defaults)if(r.listener.definition()==d&&(done||r.listener.criterion().name().equals(criterion)))activeLocations.clear(r.ord);
        if(!wasDone&&done)rewards.add(new Reward(d.experience(),d.recipes()));
    }
    byte[] snapshot()throws IOException {
        if(!changed)return null;
        var registry=catalog.registryOrder();
        if(registry.isEmpty())return ProgressJson.advancements(document,MinecraftProtocol.DATA_VERSION,PlayerProgressFiles.BYTES_LIMIT);
        // Native PlayerAdvancements.to_json: progress already loaded, in first
        // obtained chronology, then newly started rows in registry order.
        var ordered=new LinkedHashMap<String,Object>();
        for(String id:loadedOrder){
            String key=key(id);if(document.containsKey(key))ordered.putIfAbsent(key,document.get(key));
        }
        for(String id:registry){
            String key=key(id);if(document.containsKey(key))ordered.putIfAbsent(key,document.get(key));
        }
        // Do not discard an out-of-scope historical/unknown saved record.
        document.forEach(ordered::putIfAbsent);
        return ProgressJson.advancements(ordered,MinecraftProtocol.DATA_VERSION,PlayerProgressFiles.BYTES_LIMIT);
    }
}
