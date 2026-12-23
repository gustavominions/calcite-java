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
