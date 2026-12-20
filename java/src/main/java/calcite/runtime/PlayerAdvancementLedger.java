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
    }
    record Reward(int experience,List<String> recipes) {}
    private List<Reward> event(String trigger,long now,java.util.function.Predicate<Map<?,?>> matches){
        var rewards=new ArrayList<Reward>();
        for(var definition:catalog.triggeredBy("minecraft:"+trigger))for(var c:definition.criteria())
            if(c.trigger().equals("minecraft:"+trigger)&&matches.test(c.conditions()))award(definition,c.name(),now,rewards);
        return rewards;
    }
    List<Reward> tick(long now){
        if(tickChecked)return List.of();
        tickChecked=true;
        return event("tick",now,Map::isEmpty);
    }
    List<Reward> slept(long now){return event("slept_in_bed",now,Map::isEmpty);}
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
    List<Reward> inventory(List<Stack> stacks,long now){
        if(lastInventory!=null&&lastInventory.equals(stacks))return List.of();
        lastInventory=new ArrayList<>(stacks);
        var rewards=new ArrayList<Reward>();
        for(var definition:catalog.inventory()){
            for(var c:definition.criteria()){
                if(c.trigger().equals("minecraft:inventory_changed")&&catalog.inventoryMatches(c,stacks))
                    award(definition,c.name(),now,rewards);
            }
        }
        return rewards;
    }
    private void award(StockAdvancementCatalog.Definition d,String criterion,long now,List<Reward> rewards){
        String key=d.id();
        if(!document.containsKey(key)) {
            for(String existing:document.keySet()){
                String normalized=existing.indexOf(':')<0?"minecraft:"+existing:existing.startsWith(":")?"minecraft"+existing:existing;
                if(normalized.equals(key)){key=existing;break;}
            }
        }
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
