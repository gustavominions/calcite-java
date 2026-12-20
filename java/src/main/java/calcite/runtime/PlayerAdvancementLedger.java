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

/** Owner-lane advancement claims. Unsupported triggers leave their criteria untouched. */
final class PlayerAdvancementLedger {
    private final StockAdvancementCatalog catalog;
    private final LinkedHashMap<String,Object> document=new LinkedHashMap<>();
    private List<Stack> lastInventory;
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
