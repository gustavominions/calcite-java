package calcite.pack;

import calcite.command.BlockSavedText;
import calcite.data.JsonReader.NumberToken;
import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.FloatTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static calcite.pack.OrdinaryRegistryCodec.identifier;
import static calcite.pack.OrdinaryRegistryCodec.number;
import static calcite.pack.OrdinaryRegistryCodec.savedLabel;
import static calcite.pack.OrdinaryRegistryCodec.show;
import static calcite.pack.OrdinaryRegistryCodec.string;

final class SavedNoticeItems {
    private static final Set<String> TRANSIENT=Set.of("minecraft:creative_slot_lock","minecraft:additional_trade_cost",
            "minecraft:map_post_processing");
    private static final Set<String> RARITIES=Set.of("common","uncommon","rare","epic");
    private static final Set<String> DYES=Set.of("white","orange","magenta","light_blue","yellow","lime",
            "pink","gray","light_gray","cyan","purple","blue","brown","green","red","black");
    private static final Set<String> ATTACK_KEYS=Set.of("min_reach","max_reach","min_creative_reach",
            "max_creative_reach","hitbox_margin","mob_factor");
    private static final Set<String> USE_KEYS=Set.of("can_sprint","interact_vibrations","speed_multiplier");
    private static final Set<String> STACK_KEYS=Set.of("id","count","components");
    private static final CompoundTag EMPTY=new CompoundTag(Map.of());
    private static final String MC="minecraft:";

    private SavedNoticeItems(){}

    static Tag stack(Object value,SavedDimensions.Bindings bindings,int depth){
        if(depth>8)throw outside("nested notice items");
        if(value instanceof String id)
            return new CompoundTag(Map.of("id",item(id)));
        var row=map(value);
        if(!STACK_KEYS.containsAll(row.keySet()))throw outside("unknown notice item field");
        var out=new HashMap<String,Tag>();
        out.put("id",item(required(row,"id")));
        if(row.containsKey("count")){
            var count=stockCount(row.get("count"));
            if(count.value()!=1)out.put("count",count);
        }
        if(row.containsKey("components")){
            var patch=patch(row.get("components"),true,bindings,depth+1);
            if(!patch.children().isEmpty())out.put("components",patch);
        }
        return new CompoundTag(out);
    }

    private static StringTag item(Object value){
        String id=known("item",value);
        if(id.equals(MC+"air"))throw invalid("Item must not be minecraft:air");
        return new StringTag(id);
    }

    private static CompoundTag patch(Object value,boolean removals,SavedDimensions.Bindings bindings,int depth){
        if(depth>8)throw outside("nested notice item components");
        var row=map(value);
        if(row.size()>256)throw outside("notice item component count");
        var entries=new LinkedHashMap<String,Tag>();
        var keys=new LinkedHashMap<String,String>();
        var seen=new HashSet<String>();
        var errors=new ArrayList<String>();
        var missed=new LinkedHashMap<String,Object>();
        for(var entry:row.entrySet()){
            String raw=(String)entry.getKey();
            boolean remove=removals&&raw.startsWith("!");
            String id;
            try{id=componentKey(raw,remove,removals);}
            catch(IllegalArgumentException bad){
                errors.add(bad.getMessage()+"; "+bad.getMessage());missed.put(raw,entry.getValue());continue;
            }
            String key=remove?"!"+id:id;
            try{
                Tag tag=remove?unit(entry.getValue()):component(id,entry.getValue(),bindings,depth);
                if(!seen.add(key))throw invalid("Duplicate entry for key: '"+key+"'");
                entries.put(id,tag);
                keys.put(id,key);
            }catch(IllegalArgumentException bad){errors.add(bad.getMessage());missed.put(raw,entry.getValue());}
        }
        if(!errors.isEmpty())throw invalid(String.join("; ",errors.reversed())+" missed input: "+show(missed));
        var out=new HashMap<String,Tag>(16);
        entries.forEach((id,tag)->out.put(keys.get(id),tag));
        return new CompoundTag(out);
    }

    private static String componentKey(String raw,boolean remove,boolean patch){
        String key;
        try{key=identifier(remove?raw.substring(1):raw);}
        catch(IllegalArgumentException bad){
            if(patch)throw invalid("No component with type: 'null'");
            throw bad;
        }
        if(TRANSIENT.contains(key))throw invalid(patch?"'"+key+"' is not a persistent component":"Encountered transient component "+key);
        if(!BlockSavedText.builtInName(MC+"data_component_type",key))
            throw invalid(patch?"No component with type: '"+key+"'":unknown("data_component_type",key));
        return key;
    }

    private static Tag component(String id,Object value,SavedDimensions.Bindings bindings,int depth){
        return switch(id){
            case "minecraft:max_stack_size" -> stockCount(value);
            case "minecraft:damage","minecraft:repair_cost" -> nonneg(value);
            case "minecraft:max_damage","minecraft:enchantable" -> SavedDimensions.boundedInt(value,1,Integer.MAX_VALUE,"Value must be positive: ");
            case "minecraft:rarity" -> choice(value,RARITIES);
            case "minecraft:unbreakable","minecraft:intangible_projectile","minecraft:glider","minecraft:waxed" -> unit(value);
            case "minecraft:enchantment_glint_override" -> SavedDimensions.flag(value);
            case "minecraft:custom_name","minecraft:item_name" -> savedLabel(value);
            case "minecraft:lore" -> BlockSavedText.list(list(value).stream().map(OrdinaryRegistryCodec::savedLabel).toList());
            case "minecraft:item_model","minecraft:tooltip_style","minecraft:note_block_sound" -> new StringTag(identifier(string(value)));
            case "minecraft:use_effects" -> useEffects(value);
            case "minecraft:attack_range" -> attackRange(value);
            case "minecraft:enchantments","minecraft:stored_enchantments" -> enchantments(value,bindings);
            case "minecraft:lock" -> lock(value,bindings,depth+1);
            case "minecraft:tool" -> tool(value);
            case "minecraft:container" -> container(value,bindings,depth+1);
            case "minecraft:can_break","minecraft:can_place_on" -> blockPredicate(value);
            case "minecraft:tooltip_display" -> tooltipDisplay(value);
            case "minecraft:dye","minecraft:base_color" -> choice(value,DYES);
            case "minecraft:dyed_color" -> rgb(value);
            case "minecraft:writable_book_content" -> SavedNoticeText.book(value,false);
            case "minecraft:written_book_content" -> SavedNoticeText.book(value,true);
            case "minecraft:sign_text_front","minecraft:sign_text_back" -> SavedNoticeText.sign(value);
            case "minecraft:profile" -> SavedNoticeProfile.profile(value);
            case "minecraft:minimum_attack_charge" -> floatRange(value,0,1,true);
            case "minecraft:attribute_modifiers" -> SavedNoticeDecorations.attributes(value);
            case "minecraft:equippable" -> SavedNoticeDecorations.equipment(value);
            case "minecraft:entity_data" -> SavedNoticeDecorations.entity(value);
            case "minecraft:potion_contents" -> SavedNoticeDecorations.potion(value);
            case "minecraft:firework_explosion" -> SavedNoticeDecorations.firework(value);
            case "minecraft:map_decorations" -> SavedNoticeDecorations.mapDecorations(value);
            case "minecraft:debug_stick_state" -> SavedNoticeDecorations.debugState(value);
            case "minecraft:consumable" -> SavedNoticeDecorations.consumable(value);
            default -> throw outside("unsupported passive component "+id);
        };
    }

    private static Tag useEffects(Object value){
        var row=map(value);
        if(!USE_KEYS.containsAll(row.keySet()))throw outside("unknown use effects field");
        var out=new HashMap<String,Tag>();
        var failures=new ArrayList<String>();
        put(out,failures,row,"can_sprint",SavedDimensions::flag,new ByteTag((byte)0));
        put(out,failures,row,"interact_vibrations",SavedDimensions::flag,new ByteTag((byte)1));
        put(out,failures,row,"speed_multiplier",v->floatRange(v,0,1,false),new FloatTag(0.2f));
        return finish(out,failures);
    }

    private static Tag attackRange(Object value){
        var row=map(value);
        if(!ATTACK_KEYS.containsAll(row.keySet()))throw outside("unknown attack range field");
        var out=new HashMap<String,Tag>();
        var failures=new ArrayList<String>();
        for(String name:List.of("min_reach","max_reach","min_creative_reach","max_creative_reach")){
            float defaults=switch(name){case "max_reach"->3.0f;case "max_creative_reach"->5.0f;default->0.0f;};
            put(out,failures,row,name,v->floatRange(v,0,64,true),new FloatTag(defaults));
        }
        put(out,failures,row,"hitbox_margin",v->floatRange(v,0,1,true),new FloatTag(0.3f));
        put(out,failures,row,"mob_factor",v->floatRange(v,0,2,false),new FloatTag(1.0f));
        return finish(out,failures);
    }

    private static Tag enchantments(Object value,SavedDimensions.Bindings bindings){
        var row=map(value);
        var out=new HashMap<String,Tag>();
        var bad=new LinkedHashMap<String,Object>();
        var errors=new ArrayList<String>();
        for(var entry:row.entrySet()){
            String raw=(String)entry.getKey();
            try{
                String key=identifier(raw);
                bindings.deferred().add(new SavedDimensions.Reference("enchantment",key,false));
                int n=number(entry.getValue()).intValue();
                if(n<1||n>255)throw invalid("Value "+n+" outside of range [1:255]");
                if(out.putIfAbsent(key,new IntTag(n))!=null)
                    throw invalid("Duplicate entry for key: 'ResourceKey[minecraft:enchantment / "+key+"]'");
            }catch(IllegalArgumentException failure){errors.add(failure.getMessage());bad.put(raw,entry.getValue());}
        }
        if(!errors.isEmpty())throw invalid(String.join("; ",errors.reversed())+" missed input: "+show(bad));
        return new CompoundTag(out);
    }

    private static Tag lock(Object value,SavedDimensions.Bindings bindings,int depth){
        var row=map(value);
        if(!Set.of("items","components").containsAll(row.keySet()))throw outside("unsupported notice item predicate fields");
        var out=new HashMap<String,Tag>();
        if(row.containsKey("items"))out.put("items",stockHolders("item",row.get("items")));
        if(row.containsKey("components")){
            var components=patch(row.get("components"),false,bindings,depth);
            if(!components.children().isEmpty())out.put("components",components);
        }
        return new CompoundTag(out);
    }

    private static Tag container(Object value,SavedDimensions.Bindings bindings,int depth){
        var children=new ArrayList<Tag>();
        var errors=new ArrayList<String>();
        for(Object entry:list(value)){
            try{
                var row=map(entry);
                int n=number(required(row,"slot")).intValue();
                if(n<0||n>255)throw invalid("Value "+n+" outside of range [0:255]");
                var out=new HashMap<String,Tag>();
                out.put("slot",new IntTag(n));
                out.put("item",stack(required(row,"item"),bindings,depth));
                children.add(new CompoundTag(out));
            }catch(IllegalArgumentException failure){errors.add(failure.getMessage());}
        }
        if(!errors.isEmpty())throw invalid(String.join("; ",errors.reversed()));
        return new ListTag(children.isEmpty()?0:10,children);
    }

    private static Tag blockPredicate(Object value){
        List<?> rows=value instanceof List<?> l?l:List.of(value);
        if(rows.isEmpty())throw invalid("Failed to parse either. First: List must have contents; Second: Not a JSON object: []");
        var out=new ArrayList<Tag>();
        for(Object raw:rows){
            var row=map(raw);
            if(!Set.of("blocks").containsAll(row.keySet()))throw outside("extended notice block predicate fields");
            if(row.containsKey("blocks"))out.add(new CompoundTag(Map.of("blocks",stockHolders("block",row.get("blocks")))));
            else out.add(EMPTY);
        }
        return out.size()==1?out.getFirst():new ListTag(10,out);
    }

    private static Tag tool(Object value){
        var row=map(value);
        Object rules=required(row,"rules");
        if(!list(rules).isEmpty()||row.size()>1)throw outside("extended notice tool configuration");
        return new CompoundTag(Map.of("rules",new ListTag(0,List.of())));
    }

    private static Tag tooltipDisplay(Object value){
        var row=map(value);
        if(!Set.of("hide_tooltip","hidden_components").containsAll(row.keySet()))throw outside("extended notice tooltip fields");
        var out=new HashMap<String,Tag>();
        if(row.containsKey("hide_tooltip")){
            var flag=SavedDimensions.flag(row.get("hide_tooltip"));
            if(flag.value()!=0)out.put("hide_tooltip",flag);
        }
        if(row.containsKey("hidden_components")){
            var names=new java.util.LinkedHashSet<Tag>();
            for(Object raw:list(row.get("hidden_components")))names.add(new StringTag(known("data_component_type",raw)));
            if(!names.isEmpty())out.put("hidden_components",new ListTag(8,List.copyOf(names)));
        }
        return new CompoundTag(out);
    }

    private static Tag rgb(Object value){
        if(value instanceof NumberToken)return new IntTag(number(value).intValue());
        if(!(value instanceof List<?> f))throw invalid("Failed to parse either. First: Not a number: "+show(value)
                +"; Second: Not a json array: "+show(value));
        if(f.size()!=3)throw invalid("Failed to parse either. First: Not a number: "+show(value)
                +"; Second: Input is not a list of 3 elements");
        int color=0;
        for(Object entry:f)color=color<<8|((int)(SavedDimensions.finiteFloat(entry)*255.0f)&255);
        return new IntTag(color);
    }

    private static Tag stockHolders(String registry,Object value){
        if(value instanceof List<?> rows){
            var ids=rows.stream().map(row->(Tag)new StringTag(known(registry,row))).toList();
            return ids.size()==1?ids.getFirst():new ListTag(ids.isEmpty()?0:8,ids);
        }
        String raw=string(value);
        if(raw.startsWith("#"))throw outside("unverified notice item or block tag");
        return new StringTag(known(registry,raw));
    }

    static String known(String registry,Object value){
        String name=identifier(string(value));
        if(!BlockSavedText.hasRegistry(MC+registry))throw outside("unavailable stock registry "+registry);
        if(!BlockSavedText.builtInName(MC+registry,name))throw invalid(unknown(registry,name));
        return name;
    }

    static String unknown(String registry,String id){
        return "Unknown registry key in ResourceKey[minecraft:root / minecraft:"+registry+"]: "+id;
    }

    static Tag choice(Object raw,Set<String> names){
        String name=string(raw);
        if(!names.contains(name))throw invalid("Unknown element name: "+name);
        return new StringTag(name);
    }

    private static Tag unit(Object value){
        map(value);
        return EMPTY;
    }

    private static IntTag stockCount(Object value){return SavedDimensions.boundedInt(value,1,99,"Value must be within range [1;99]: ");}
    private static IntTag nonneg(Object value){return SavedDimensions.boundedInt(value,0,Integer.MAX_VALUE,"Value must be non-negative: ");}

    private static FloatTag floatRange(Object value,float min,float max,boolean semicolon){
        float f=SavedDimensions.finiteFloat(value);
        if(f<min||f>max)throw invalid(semicolon
                ?"Value must be within range ["+min+";"+max+"]: "+f
                :"Value "+f+" outside of range ["+min+":"+max+"]");
        return new FloatTag(f);
    }

    private static void put(Map<String,Tag> out,List<String> failures,Map<?,?> fields,String name,
            Function<Object,Tag> decode,Tag defaults){
        if(fields.containsKey(name)){
            try{
                Tag value=decode.apply(fields.get(name));
                if(!value.equals(defaults))out.put(name,value);
            }catch(IllegalArgumentException bad){failures.add(bad.getMessage());}
        }
    }

    private static CompoundTag finish(Map<String,Tag> out,List<String> failures){
        if(!failures.isEmpty())throw invalid(String.join("; ",failures.reversed()));
        return new CompoundTag(out);
    }

    static Map<?,?> map(Object value){
        if(value instanceof Map<?,?> row)return row;
        throw invalid("Not a JSON object: "+show(value));
    }

    private static List<?> list(Object value){
        if(value instanceof List<?> rows)return rows;
        throw invalid("Not a json array: "+show(value));
    }

    static Object required(Map<?,?> row,String name){
        if(!row.containsKey(name))throw invalid("No key "+name+" in MapLike["+show(row)+"]");
        return row.get(name);
    }

    static IllegalArgumentException invalid(String reason){return new IllegalArgumentException(reason);}
    static UnsupportedOperationException outside(String reason){return new UnsupportedOperationException(reason);}
}
