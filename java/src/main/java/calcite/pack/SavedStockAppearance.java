package calcite.pack;

import calcite.data.JsonReader;
import calcite.data.JsonReader.NumberToken;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.StockAnimalVariant;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

import static calcite.pack.OrdinaryRegistryCodec.identifier;
import static calcite.pack.OrdinaryRegistryCodec.string;

/** Native variant NETWORK_CODEC, but only existing stock texture fields with exact stock
 * spawn-selector/model facts. No gameplay variant selector or new registry ID is established. */
final class SavedStockAppearance {
    private record Rule(String name,int ordinal,String model,String biome) {}
    private static final Map<String,StockAnimalVariant> FAMILIES=Map.of(
            "wolf_variant",StockAnimalVariant.WOLF_VARIANT,"pig_variant",StockAnimalVariant.PIG_VARIANT,
            "frog_variant",StockAnimalVariant.FROG_VARIANT,"cow_variant",StockAnimalVariant.COW_VARIANT,
            "chicken_variant",StockAnimalVariant.CHICKEN_VARIANT,"zombie_nautilus_variant",StockAnimalVariant.ZOMBIE_NAUTILUS_VARIANT);
    private static final class Facts { static final Map<String,Map<String,Rule>> RULES=load(); }
    private SavedStockAppearance(){}
    static boolean supports(String group){return FAMILIES.containsKey(group);}
    private static Map<String,Map<String,Rule>> load(){
        var groups=new HashMap<String,Map<String,Rule>>();int count=0;
        try(var in=SavedStockAppearance.class.getResourceAsStream("/calcite/pack/stock-appearance-rules-26.4.1.tsv")){
            if(in==null)throw new IOException("missing pinned stock variant facts");
            var reader=new BufferedReader(new InputStreamReader(in,StandardCharsets.UTF_8));
            for(String line;(line=reader.readLine())!=null;){
                var fields=line.split("\\t",-1);
                if(fields.length!=5||!supports(fields[0]))throw new IOException("invalid stock variant facts");
                var family=FAMILIES.get(fields[0]);var choice=family.fromSaved(fields[1]);int ordinal=Integer.parseInt(fields[2]);
                if(choice==null||!choice.saved().equals(fields[1])||choice.index()!=ordinal||!models(fields[0]).contains(fields[3])||
                        !fields[4].equals("-")&&!fields[4].matches("#?minecraft:[a-z0-9_./-]+"))throw new IOException("invalid stock variant identity");
                var rule=new Rule(fields[1],ordinal,fields[3],fields[4]);
                if(groups.computeIfAbsent(fields[0],key->new HashMap<>()).putIfAbsent(fields[1],rule)!=null)throw new IOException("duplicate stock variant fact");
                count++;
            }
            if(count!=23||!groups.keySet().equals(FAMILIES.keySet()))throw new IOException("incomplete stock variant facts");
            var sealed=new HashMap<String,Map<String,Rule>>();groups.forEach((k,v)->sealed.put(k,Map.copyOf(v)));return Map.copyOf(sealed);
        }catch(IOException|RuntimeException invalid){throw new IllegalStateException("stock appearance facts unavailable",invalid);}
    }

    private static Set<String> models(String group){return switch(group){
        case "pig_variant","chicken_variant"->Set.of("normal","cold");
        case "cow_variant"->Set.of("normal","cold","warm");
        case "zombie_nautilus_variant"->Set.of("normal","warm");
        default->Set.of("normal");
    };}
    private static boolean modelled(String group){return !group.equals("wolf_variant")&&!group.equals("frog_variant");}
    private static boolean baby(String group){return modelled(group)&&!group.equals("zombie_nautilus_variant");}
    private static Map<?,?> map(Object value){if(value instanceof Map<?,?> map)return map;throw outside("invalid stock appearance object");}
    private static String model(Map<?,?> row){return row.containsKey("model")?string(row.get("model")):"normal";}
    private static String condition(Map<?,?> row){
        if(!(row.get("spawn_conditions") instanceof List<?> list)||list.size()!=1)throw outside("stock appearance requires its original one selector");
        var selector=map(list.getFirst());
        if(!(selector.get("priority") instanceof NumberToken priority))throw outside("stock appearance priority differs");
        if(selector.keySet().equals(Set.of("priority"))&&priority.text().equals("0"))return "-";
        if(!selector.keySet().equals(Set.of("priority","condition"))||!priority.text().equals("1"))throw outside("stock appearance selector differs");
        var condition=map(selector.get("condition"));
        if(!condition.keySet().equals(Set.of("type","biomes"))||!"minecraft:biome".equals(condition.get("type"))||
                !(condition.get("biomes") instanceof String biome))throw outside("stock appearance biome selector differs");
        return biome;
    }
    private static void shape(String group,Map<?,?> row){
        Set<String> keys=group.equals("wolf_variant")?Set.of("assets","baby_assets","spawn_conditions"):
                group.equals("frog_variant")?Set.of("asset_id","spawn_conditions"):
                baby(group)?Set.of("asset_id","baby_asset_id","model","spawn_conditions"):
                Set.of("asset_id","model","spawn_conditions");
        if(!keys.containsAll(row.keySet())||!models(group).contains(model(row)))throw outside("unsupported stock appearance shape");
    }

    /** One actual selected-pack prerequisite per open; no repeated scans for different
     * appearance families, and no potentially different live biome-selector inputs. */
    static void verifyStockInputs(PinnedVanillaRegistrySnapshot base,ServerDataPacks packs)throws IOException{
        if(!base.pristineVerifiedExport())throw new IOException("stock appearance requires the pristine verified registry");
        if(!packs.resources("worldgen/biome",".json").isEmpty()||!packs.resources("tags/worldgen/biome",".json").isEmpty())
            throw new IOException("custom biome data/tag changes cannot share the stock appearance owner");
        var tags=base.namedTags("minecraft:worldgen/biome");
        for(var rules:Facts.RULES.values())for(Rule rule:rules.values())
            if(rule.biome().startsWith("#")&&!tags.containsKey(rule.biome().substring(1)))
                throw new IOException("stock appearance biome tag not verified: "+rule.biome());
        for(String tag:tags.keySet()){
            int split=tag.indexOf(':');String ns=tag.substring(0,split),path=tag.substring(split+1);
            if(!packs.includesStock(ns,"tags/worldgen/biome/"+path+".json"))throw new IOException("filtered stock biome tag cannot share the appearance owner");
        }
    }

    /** Actual world pack gate: exact stock identities and selectors. */
    static void verifyReplacements(String group,Map<String,byte[]> replacements,PinnedVanillaRegistrySnapshot base)throws IOException{
        var rules=Facts.RULES.get(group);String registry="minecraft:"+group;
        if(!rules.keySet().equals(base.entryNames(registry)))throw new IOException("stock appearance registry names differ: "+registry);
        for(Rule rule:rules.values())if(base.networkId(registry,rule.name()).orElse(-1)!=rule.ordinal())
            throw new IOException("stock appearance registry ordinal differs: "+rule.name());
        for(var entry:replacements.entrySet()){
            Rule rule=rules.get(entry.getKey());
            if(rule==null)throw new IOException("new appearance registry ID is unsupported: "+registry+" / "+entry.getKey());
            try{
                if(entry.getValue().length>65536)throw outside("stock appearance metadata extent");
                var row=map(JsonReader.parseDocument(new String(entry.getValue(),StandardCharsets.UTF_8)));
                shape(group,row);
                if(!rule.model().equals(model(row))||!rule.biome().equals(condition(row)))throw outside("stock model or spawn selector differs");
            }catch(IllegalArgumentException|UnsupportedOperationException invalid){throw new IOException("stock appearance selector/model refused: "+registry+" / "+entry.getKey(),invalid);}
        }
    }

    /** Detached codec checks the same finite rule shapes (the production owner separately
     * binds them to the exact registry name and verifies stock biome tags). */
    static OrdinaryRegistryCodec.Decoded read(String group,Map<?,?> row,SavedDimensions.Bindings bindings)throws IOException{
        shape(group,row);String model=model(row),biome=condition(row);
        if(Facts.RULES.get(group).values().stream().noneMatch(r->r.model().equals(model)&&r.biome().equals(biome)))
            throw outside("unsupported stock appearance selector/model");
        if(!biome.equals("-")){
            boolean tag=biome.startsWith("#");bindings.deferred().add(new SavedDimensions.Reference("worldgen/biome",tag?biome.substring(1):biome,tag));
        }
        var out=new HashMap<String,Tag>(16);
        if(group.equals("wolf_variant")){
            out.put("assets",wolf(row.get("assets")));out.put("baby_assets",wolf(row.get("baby_assets")));
        }else{
            if(!model.equals("normal"))out.put("model",new StringTag(model));
            out.put("asset_id",asset(row.get("asset_id")));
            if(baby(group))out.put("baby_asset_id",asset(row.get("baby_asset_id")));
        }
        return new OrdinaryRegistryCodec.Decoded(NbtCodec.writeNetwork(new CompoundTag(out)),null);
    }
    private static Tag wolf(Object value){
        var assets=map(value);if(!assets.keySet().equals(Set.of("wild","tame","angry")))throw outside("unsupported stock wolf assets");
        var out=new HashMap<String,Tag>();for(String key:List.of("wild","tame","angry"))out.put(key,asset(assets.get(key)));
        return new CompoundTag(out);
    }
    private static Tag asset(Object value){return new StringTag(identifier(string(value)));}
    private static UnsupportedOperationException outside(String what){return new UnsupportedOperationException(what);}
}
