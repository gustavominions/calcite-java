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
    private final Map<String,List<StockAdvancementCatalog.Listener>> listening=new java.util.HashMap<>();
    private List<Stack> lastInventory;
    private boolean tickChecked;
    private boolean changed;
    PlayerAdvancementLedger(StockAdvancementCatalog catalog,HistoricalPlayerProgress.Loaded loaded)throws IOException {
        this.catalog=catalog;
        if(loaded!=null){
            if(loaded.fallback()!=HistoricalPlayerProgress.Fallback.NONE||loaded.version()==null
                    ||loaded.version()>MinecraftProtocol.DATA_VERSION)throw new IOException("advancement upgrade unavailable");
            try {SavedAdvancementProgress.read(loaded.data());}
            catch(IllegalArgumentException invalid){throw new IOException("invalid saved advancement claims",invalid);}
            if(loaded.data() instanceof Map<?,?> m)for(var e:m.entrySet())
                if(!e.getKey().equals("DataVersion"))document.put((String)e.getKey(),e.getValue());
        }
        for(String key:document.keySet()){
            String id=key.indexOf(':')<0?"minecraft:"+key:key.startsWith(":")?"minecraft"+key:key;
            savedKeys.putIfAbsent(id,key);
        }
    }
    record Reward(int experience,List<String> recipes) {}
    private String key(String id){return document.containsKey(id)?id:savedKeys.getOrDefault(id,id);}
    private boolean obtained(StockAdvancementCatalog.Listener row){
        Object saved=document.get(key(row.definition().id()));
        return saved instanceof Map<?,?> fields&&fields.get("criteria") instanceof Map<?,?> criteria
                &&criteria.containsKey(row.criterion().name());
    }
    private List<StockAdvancementCatalog.Listener> eligible(List<StockAdvancementCatalog.Listener> all){
        ArrayList<StockAdvancementCatalog.Listener> left=null;
        for(int i=0;i<all.size();i++){
            var row=all.get(i);
            if(obtained(row)){if(left==null)left=new ArrayList<>(all.subList(0,i));}
            else if(left!=null)left.add(row);
        }
        return left==null?all:List.copyOf(left);
    }
    private List<StockAdvancementCatalog.Listener> listeners(String trigger){
        return listening.computeIfAbsent(trigger,t->eligible(catalog.triggeredBy("minecraft:"+t)));
    }
    private List<Reward> event(String trigger,long now,java.util.function.Predicate<Map<?,?>> matches){
        var rows=listeners(trigger);
        if(rows.isEmpty())return List.of();
        var rewards=new ArrayList<Reward>();
        boolean claimed=false;
        for(var row:rows)if(matches.test(row.criterion().conditions())){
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
            public java.util.Optional<String> biome(calcite.game.BlockPos at){return level.biome(at);}
            public List<String> references(calcite.game.BlockPos at){return level.structureReferences(at);}
            public boolean piece(calcite.game.BlockPos at,String id){return level.structureContains(at,id,true,0);}
        },now);
    }
    List<Reward> location(int ownTicks,String dimension,calcite.game.AuthoritativeMovement.Physics physics,
                          calcite.game.PlayerInventory<Stack> inventory,TicketedStockLevel level,long now){
        return location(ownTicks,dimension,physics.position(),new LocationWorld(){
            public java.util.Optional<String> biome(calcite.game.BlockPos at){return level.biome(at);}
            public List<String> references(calcite.game.BlockPos at){return level.structureReferences(at);}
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
    /** A sweep only reads the stored column where a still-listened criterion asks, in listener order. */
    List<Reward> location(int ownTicks,String dimension,calcite.game.Vec3 position,LocationWorld world,long now){
        if(ownTicks%20!=0)return List.of();
        var rows=listeners("location");
        if(rows.isEmpty())return List.of();
        var reads=new LocationReads(position,world);
        var matched=new ArrayList<StockAdvancementCatalog.Listener>();
        for(var row:rows){
            if(locationMuted(row))continue;
            var query=LocationQuery.read(row.criterion().conditions());
            if(query!=null&&query.matches(dimension,position,reads,catalog))matched.add(row);
        }
        if(matched.isEmpty())return List.of();
        // The native trigger settles the matches in criterion order after it has read their conditions.
        var rewards=new ArrayList<Reward>();
        for(var row:matched)award(row.definition(),row.criterion().name(),now,rewards);
        listening.put("location",rows.stream().filter(row->!locationMuted(row)).toList());
        return List.copyOf(rewards);
    }
    private boolean locationMuted(StockAdvancementCatalog.Listener row){
        if(obtained(row))return true;
        Object saved=document.get(key(row.definition().id()));
        if(saved instanceof Map<?,?> fields&&fields.get("criteria") instanceof Map<?,?> criteria){
            var names=new java.util.HashSet<String>();
            for(Object name:criteria.keySet())if(name instanceof String text)names.add(text);
            return row.definition().done(names);
        }
        return false;
    }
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
        boolean biome(List<String> names){
            if(biome==null)biome=world.biome(at);
            return biome.isPresent()&&names.contains(biome.orElseThrow());
        }
        boolean stepped(List<String> names){
            if(steppingOn==null)steppingOn=world.steppingOn();
            return steppingOn.isPresent()&&names.contains(steppingOn.orElseThrow());
        }
        boolean structure(List<String> names){
            if(references==null)references=world.references(at);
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
    List<Reward> recipe(String id,long now){
        return event("recipe_unlocked",now,c->c.size()==1&&id.equals(c.get("recipes")));
    }
    List<Reward> placed(String state,long now){
        if(listeners("placed_block").isEmpty())return List.of();
        int bracket=state.indexOf('[');
        String block=bracket<0?state:state.substring(0,bracket);
        var properties=new java.util.HashMap<String,String>();
        if(bracket>=0)for(String part:state.substring(bracket+1,state.length()-1).split(",")){
            int equals=part.indexOf('=');if(equals>0)properties.put(part.substring(0,equals),part.substring(equals+1));
        }
        return event("placed_block",now,c->{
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
            for(var row:catalog.inventoryCandidates(changed)){
                if(obtained(row)||!catalog.inventoryMatches(row.criterion().conditions(),current,changed))continue;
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
        if(fields.get("criteria") instanceof Map<?,?> m)m.forEach((k,v)->criteria.put((String)k,v));
        if(criteria.containsKey(criterion))return;
        boolean wasDone=d.done(criteria.keySet());
        criteria.put(criterion,SavedAdvancementProgress.formatObtained(now,ZoneId.systemDefault()));
        boolean done=d.done(criteria.keySet());
        fields.put("criteria",criteria);fields.put("done",done);document.put(key,fields);changed=true;
        if(!wasDone&&done)rewards.add(new Reward(d.experience(),d.recipes()));
    }
    byte[] snapshot()throws IOException {
        if(!changed)return null;
        return ProgressJson.advancements(document,MinecraftProtocol.DATA_VERSION,PlayerProgressFiles.BYTES_LIMIT);
    }
}
