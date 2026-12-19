package calcite.pack;

import calcite.command.BlockSavedText;
import calcite.data.JsonReader.NumberToken;
import calcite.wire.NbtCodec.*;
import calcite.wire.RegistrySnapshotOracle;
import calcite.world.CommandSnbtPrefix;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static calcite.pack.OrdinaryRegistryCodec.*;

/** Data-only loot conditions and context checks for supported saved enchantments. */
final class SavedLootConditions {
    private static final String MC="minecraft:";
    private static final Set<String> FLOAT_ATTRIBUTES=Set.of(
            "visual/fog_start_distance","visual/fog_end_distance","visual/sky_fog_end_distance","visual/cloud_fog_end_distance",
            "visual/water_fog_start_distance","visual/water_fog_end_distance","visual/cloud_height","visual/sun_angle",
            "visual/moon_angle","visual/star_angle","visual/star_brightness","visual/sky_light_factor","audio/music_volume",
            "gameplay/sky_light_level","gameplay/turtle_egg_hatch_chance","gameplay/surface_slime_spawn_chance",
            "gameplay/cat_waking_up_gift_chance","gameplay/creature_world_gen_spawn_probability");
    private static final Map<String,String> TARGET_PARAMETERS=Map.of("this","this_entity","attacker","attacking_entity",
            "direct_attacker","direct_attacking_entity","attacking_player","last_damage_player",
            "target_entity","target_entity","interacting_entity","interacting_entity");
    private final RegistrySnapshotOracle stock;
    private final Set<String> context;
    private final Function<Map<?,?>,CompoundTag> storage;
    private final Map<String,List<String>> errors=new HashMap<>(16);

    SavedLootConditions(RegistrySnapshotOracle stock,Set<String> context,Function<Map<?,?>,CompoundTag> storage){
        this.stock=stock;this.context=context;this.storage=storage;
    }

    CompoundTag read(Object raw,String path,boolean validate,int depth){
        guard(depth);
        var input=object(raw);
        String kind=kind(input);
        var out=new HashMap<String,Tag>();
        switch(kind){
            case "killed_by_player","survives_explosion" -> {}
            case "match_tool","damage_source_properties" -> absent(input,"predicate");
            case "location_check" -> {
                absent(input,"predicate");
                for(String axis:List.of("offsetX","offsetY","offsetZ"))if(input.containsKey(axis)){
                    int offset=number(input.get(axis)).intValue();
                    if(offset!=0)out.put(axis,new IntTag(offset));
                }
            }
            case "weather_check" -> {
                for(String flag:List.of("raining","thundering"))if(input.containsKey(flag))out.put(flag,flag(input.get(flag)));
            }
            case "enchantment_active_check" -> out.put("active",flag(input.get("active")));
            case "entity_properties" -> {
                absent(input,"predicate");
                out.put("entity",new StringTag(target(input.get("entity"))));
            }
            case "match_block" -> {
                absent(input,"blocks","state","components","predicates");
                if(input.containsKey("nbt")){
                    var text=string(input.get("nbt"));
                    var parsed=CommandSnbtPrefix.read(text,0).orElseThrow(()->outside("block predicate SNBT"));
                    if(!(parsed.value() instanceof CompoundTag)||parsed.translation()!=null||!text.substring(parsed.end()).isBlank())
                        throw outside("block predicate SNBT");
                    out.put("nbt",new StringTag(CommandSnbtPrefix.print(parsed.value())));
                }
            }
            case "inverted" -> out.put("term",read(input.get("term"),path+".term",validate,depth+1));
            case "any_of","all_of" -> {
                var terms=input.get("terms");
                if(terms instanceof List<?>){
                    var rows=new ArrayList<Tag>();
                    for(var term:list(terms))rows.add(read(term,path+".terms["+rows.size()+"]",validate,depth+1));
                    out.put("terms",rows.size()==1?rows.getFirst():tags(10,rows));
                }else out.put("terms",read(terms,path+".terms[0]",validate,depth+1));
            }
            case "random_chance" -> out.put("chance",provider(input.get("chance"),false,path+".chance",false,depth+1));
            case "random_chance_with_enchanted_bonus" -> {
                var chance=(FloatTag)constant(input.get("unenchanted_chance"),false);
                if(chance.value()<0||chance.value()>1)throw outside("unenhanted chance range");
                out.put("unenchanted_chance",chance);
                out.put("enchanted_chance",constant(input.get("enchanted_chance"),false));
                var id=identifier(string(input.get("enchantment")));
                if(!stock.entryNames(MC+"enchantment").contains(id))throw outside("enchantment holder");
                out.put("enchantment",new StringTag(id));
            }
            case "float_value_check","int_value_check" -> {
                boolean integer=kind.equals("int_value_check");
                out.put("value",provider(input.get("value"),integer,path+".value",validate,depth+1));
                out.put("test",range(input.get("test"),integer,path+".range",validate,depth+1));
            }
            case "time_check" -> {
                var id=identifier(string(input.get("clock")));
                if(!stock.entryNames(MC+"world_clock").contains(id))throw outside("world clock holder");
                out.put("clock",new StringTag(id));
                if(input.containsKey("period"))out.put("period",new LongTag(number(input.get("period")).longValue()));
                out.put("value",range(input.get("value"),true,path+".value",validate,depth+1));
            }
            case "entity_scores" -> {
                var scores=new LinkedHashMap<String,Tag>();
                for(var row:object(input.get("scores")).entrySet()){
                    String score=string(row.getKey());
                    scores.put(score,range(row.getValue(),true,path+".scores["+score+"]",validate,depth+1));
                }
                out.put("scores",new CompoundTag(scores));
                out.put("entity",new StringTag(target(input.get("entity"))));
            }
            default -> throw outside("condition "+kind);
        }
        return typed(out,kind);
    }

    private Tag provider(Object raw,boolean integers,String path,boolean validate,int depth){
        guard(depth);
        if(raw instanceof NumberToken)return constant(raw,integers);
        var input=object(raw);
        String kind=kind(input);
        var out=new HashMap<String,Tag>();
        switch(kind){
            case "storage" -> {
                if(integers)throw outside("integer storage provider");
                return storage.apply(input);
            }
            case "abs","ceil","cos","floor","negate","round","sin","sqrt","truncate" ->
                    out.put("input",provider(input.get("input"),integers,path+".input",validate,depth+1));
            case "add","avg","length","max","min","mul" -> {
                var values=new ArrayList<Tag>();
                for(var next:list(input.get("inputs")))values.add(provider(next,integers,
                        path+".inputs["+values.size()+"]",validate,depth+1));
                out.put("inputs",BlockSavedText.list(values));
            }
            case "enchantment_level" -> {
                if(integers)throw outside("integer enchantment level provider");
                uses(path,"enchantment_level",validate);
                out.put("amount",constant(input.get("amount"),false));
            }
            case "environment_attribute" -> {
                var key=identifier(string(input.get("attribute")));
                if(!BlockSavedText.builtInName(MC+"environment_attribute",key))throw outside("environment attribute holder");
                boolean floatKind=FLOAT_ATTRIBUTES.contains(key.substring(MC.length()));
                if(integers||!floatKind)throw new Rejected("Failed to parse either. First: Not a number: "+show(input)+
                        "; Second: "+key+" cannot be converted to "+(integers?"an integer":"a float"));
                if(!key.equals(MC+"gameplay/sky_light_level"))uses(path,"origin",validate);
                out.put("attribute",new StringTag(key));
            }
            case "conditional" -> {
                out.put("condition",read(input.get("condition"),path+".condition",validate,depth+1));
                out.put("on_true",provider(input.get("on_true"),integers,path+".on_true",validate,depth+1));
                if(input.containsKey("on_false")){
                    var alt=provider(input.get("on_false"),integers,path+".on_false",validate,depth+1);
                    if(!alt.equals(zero(integers)))out.put("on_false",alt);
                }
            }
            case "number_dispatcher" -> {
                var rows=new ArrayList<Tag>();
                for(var row:list(input.get("cases"))){
                    var item=object(row);var fields=new HashMap<String,Tag>();
                    var child=path+".cases["+rows.size()+"]";
                    fields.put("condition",read(item.get("condition"),child+".condition",validate,depth+1));
                    fields.put("value",provider(item.get("value"),integers,child+".value",validate,depth+1));
                    rows.add(new CompoundTag(fields));
                }
                out.put("cases",tags(10,rows));
                if(input.containsKey("default")){
                    var alt=provider(input.get("default"),integers,path+".default",validate,depth+1);
                    if(!alt.equals(zero(integers)))out.put("default",alt);
                }
            }
            case "score" -> {
                if(!integers)throw outside("float score provider");
                var target=target(input.get("target"));
                uses(path+".target",TARGET_PARAMETERS.get(target),validate);
                out.put("target",new StringTag(target));
                out.put("score",new StringTag(string(input.get("score"))));
                if(input.containsKey("fallback")){
                    var alt=provider(input.get("fallback"),true,path+".fallback",validate,depth+1);
                    if(!alt.equals(zero(true)))out.put("fallback",alt);
                }
            }
            default -> throw outside("number provider "+kind);
        }
        return typed(out,kind);
    }

    private Tag range(Object raw,boolean integers,String path,boolean validate,int depth){
        if(raw instanceof Map<?,?> input&&!input.containsKey("type")){
            var out=new HashMap<String,Tag>();
            for(String end:List.of("min","max"))if(input.containsKey(end))
                out.put(end,provider(input.get(end),integers,path+"."+end,validate,depth+1));
            return new CompoundTag(out);
        }
        return provider(raw,integers,path,validate,depth);
    }

    private void uses(String path,String parameter,boolean validate){
        if(validate&&!context.contains(parameter))errors.computeIfAbsent(path,k->new ArrayList<>()).add(parameter);
    }

    void validate(){
        if(errors.isEmpty())return;
        var rows=new ArrayList<String>();
        errors.forEach((path,missing)->{
            var messages=missing.stream().map(p->"[Error] Parameters [<parameter minecraft:"+p+">] are not provided in this context").toList();
            rows.add(" at "+path+": "+String.join("; ",messages));
        });
        throw new Rejected("Validation error: "+String.join("\n",rows));
    }

    private static Tag constant(Object value,boolean integers){
        if(!(value instanceof NumberToken token))throw outside("constant number");
        if(integers)return new IntTag(number(value).intValue());
        float n=Float.parseFloat(token.text());
        if(!Float.isFinite(n))throw outside("non-finite number");
        return new FloatTag(n);
    }

    private static Tag zero(boolean integers){return integers?new IntTag(0):new FloatTag(0);}
    private static ListTag tags(int type,List<Tag> entries){return new ListTag(entries.isEmpty()?0:type,entries);}

    private static CompoundTag typed(Map<String,Tag> fields,String kind){
        fields.put("type",new StringTag(MC+kind));
        return new CompoundTag(fields);
    }

    private static String kind(Map<?,?> fields){
        var key=identifier(string(fields.get("type")));
        if(!key.startsWith(MC))throw outside("nonstock type");
        return key.substring(MC.length());
    }

    private static String target(Object raw){
        var name=string(raw);
        if(!TARGET_PARAMETERS.containsKey(name))throw outside("loot target");
        return name;
    }

    private static ByteTag flag(Object value){
        if(!(value instanceof Boolean flag))throw outside("condition flag");
        return new ByteTag((byte)(flag?1:0));
    }

    private static Map<?,?> object(Object value){
        if(value instanceof Map<?,?> map)return map;
        throw outside("condition record");
    }

    private static List<?> list(Object value){
        if(value instanceof List<?> list&&list.size()<=128)return list;
        throw outside("condition list");
    }

    private static void absent(Map<?,?> fields,String... keys){
        for(String key:keys)if(fields.containsKey(key))throw outside("condition field "+key);
    }

    private static void guard(int depth){if(depth>24)throw outside("condition depth");}

    private static UnsupportedOperationException outside(String reason){
        return new UnsupportedOperationException("outside the saved loot condition slice: "+reason);
    }

    static final class Rejected extends RuntimeException {
        Rejected(String reason){super(reason,null,false,false);}
    }
}
