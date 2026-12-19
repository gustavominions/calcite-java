package calcite.pack;

import calcite.command.BlockSavedText;
import calcite.command.CommandNbtPath;
import calcite.data.JsonReader.NumberToken;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.FloatTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import calcite.wire.RegistrySnapshotOracle;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static calcite.pack.OrdinaryRegistryCodec.*;

/** Passive saved enchantments with ordinary item damage and storage-backed chance conditions. */
final class SavedEnchantmentCodec {
    private static final Set<String> TARGETS=Set.of("attacker","damaging_entity","victim");
    private static final Set<String> SLOTS=Set.of("any","mainhand","offhand","hand","feet","legs","chest","head","armor","body","saddle");
    private static final String POST_ATTACK="minecraft:post_attack";
    private static final String CHANGE_DAMAGE="minecraft:change_item_damage";
    private static final String RANDOM_CHANCE="minecraft:random_chance";
    private static final String STORAGE="minecraft:storage";

    private SavedEnchantmentCodec() {}

    static Decoded read(Map<?,?> fields,RegistrySnapshotOracle stock)throws IOException {
        if(fields.containsKey("exclusive_set"))throw outside("exclusive holder set");
        var tag=new HashMap<String,Tag>();
        tag.put("description",new StringTag(plain(fields.get("description"))));
        tag.put("supported_items",items(fields.get("supported_items"),stock));
        if(fields.containsKey("primary_items"))tag.put("primary_items",items(fields.get("primary_items"),stock));
        tag.put("weight",integer(fields.get("weight"),1,1024));
        tag.put("max_level",integer(fields.get("max_level"),1,255));
        tag.put("min_cost",cost(fields.get("min_cost")));
        tag.put("max_cost",cost(fields.get("max_cost")));
        tag.put("anvil_cost",integer(fields.get("anvil_cost"),0,Integer.MAX_VALUE));
        var slots=new ArrayList<Tag>();
        for(var slot:list(fields.get("slots")))slots.add(named(slot,SLOTS));
        tag.put("slots",new ListTag(slots.isEmpty()?0:8,slots));
        if(fields.containsKey("effects")){
            var effects=map(fields.get("effects"));
            try{
                var projected=effects(effects);
                if(!projected.children().isEmpty())tag.put("effects",projected);
            }catch(PathFailure error){
                if(error.pastEnd)return new Decoded(null,"java.lang.StringIndexOutOfBoundsException: "+error.getMessage());
                return rejected(error.getMessage()+" missed input: "+show(effects));
            }
        }
        return new Decoded(NbtCodec.writeNetwork(new CompoundTag(tag)),null);
    }

    private static CompoundTag effects(Map<?,?> fields){
        var projected=new HashMap<String,Tag>();
        for(var entry:fields.entrySet()){
            String kind=identifier(string(entry.getKey()));
            if(!kind.equals(POST_ATTACK)||projected.containsKey(kind))throw outside("effect "+kind);
            var rows=new ArrayList<Tag>();
            for(Object item:list(entry.getValue())){
                var row=map(item);
                var result=new HashMap<String,Tag>();
                result.put("enchanted",named(row.get("enchanted"),TARGETS));
                result.put("affected",named(row.get("affected"),TARGETS));
                var change=map(row.get("effect"));
                if(!identifier(string(change.get("type"))).equals(CHANGE_DAMAGE))throw outside("entity effect");
                var amount=new HashMap<String,Tag>();
                amount.put("amount",real(change.get("amount")));
                amount.put("type",new StringTag(CHANGE_DAMAGE));
                result.put("effect",new CompoundTag(amount));
                if(row.containsKey("requirements"))result.put("requirements",condition(map(row.get("requirements"))));
                rows.add(new CompoundTag(result));
            }
            projected.put(kind,new ListTag(rows.isEmpty()?0:10,rows));
        }
        return new CompoundTag(projected);
    }

    private static CompoundTag condition(Map<?,?> fields){
        if(!identifier(string(fields.get("type"))).equals(RANDOM_CHANCE))throw outside("chance condition");
        var result=new HashMap<String,Tag>();
        Object chance=fields.get("chance");
        result.put("chance",chance instanceof NumberToken?real(chance):storage(map(chance)));
        result.put("type",new StringTag(RANDOM_CHANCE));
        return new CompoundTag(result);
    }

    private static CompoundTag storage(Map<?,?> fields){
        if(!identifier(string(fields.get("type"))).equals(STORAGE))throw outside("chance provider");
        String key=identifier(string(fields.get("storage"))), raw=string(fields.get("path"));
        var parsed=CommandNbtPath.savedPrefix(raw);
        if(parsed.error()!=null){
            if(parsed.pastEnd())throw new PathFailure(parsed.error(),true);
            throw new PathFailure("Failed to parse either. First: Not a number: "+show(fields)+
                    "; Second: Failed to parse path "+raw+": "+parsed.error(),false);
        }
        var result=new HashMap<String,Tag>();
        result.put("storage",new StringTag(key));
        result.put("path",new StringTag(parsed.path()));
        if(fields.containsKey("fallback")){
            var fallback=real(fields.get("fallback"));
            if(!fallback.equals(new FloatTag(0)))result.put("fallback",fallback);
        }
        result.put("type",new StringTag(STORAGE));
        return new CompoundTag(result);
    }

    private static CompoundTag cost(Object value){
        var fields=map(value);
        var result=new HashMap<String,Tag>();
        result.put("base",integer(fields.get("base"),Integer.MIN_VALUE,Integer.MAX_VALUE));
        result.put("per_level_above_first",integer(fields.get("per_level_above_first"),Integer.MIN_VALUE,Integer.MAX_VALUE));
        return new CompoundTag(result);
    }

    private static Tag items(Object raw,RegistrySnapshotOracle stock){
        if(raw instanceof List<?> list){
            var values=new ArrayList<Tag>();
            for(var entry:list)values.add(item(string(entry)));
            return new ListTag(values.isEmpty()?0:8,values);
        }
        var id=string(raw);
        if(!id.startsWith("#"))return new ListTag(8,List.of(item(id)));
        var normalized=identifier(id.substring(1));
        if(!stock.containsTag("minecraft:item",normalized))throw outside("unbound item tag");
        return new StringTag("#"+normalized);
    }

    private static StringTag item(String raw){
        var normalized=identifier(raw);
        if(!BlockSavedText.builtInName("minecraft:item",normalized))throw outside("unbound item");
        return new StringTag(normalized);
    }

    private static IntTag integer(Object value,int min,int max){
        int n=number(value).intValue();
        if(n<min||n>max)throw outside("integer range");
        return new IntTag(n);
    }

    private static FloatTag real(Object value){
        if(!(value instanceof NumberToken token))throw outside("float provider");
        float n=Float.parseFloat(token.text());
        if(!Float.isFinite(n))throw outside("non-finite float");
        return new FloatTag(n);
    }

    private static String plain(Object value){
        if(value instanceof String text)return text;
        throw outside("nonliteral description");
    }

    private static StringTag named(Object value,Set<String> values){
        var name=string(value);
        if(!values.contains(name))throw outside("enum value");
        return new StringTag(name);
    }

    private static Map<?,?> map(Object value){
        if(value instanceof Map<?,?> map)return map;
        throw outside("record");
    }

    private static List<?> list(Object value){
        if(value instanceof List<?> list&&list.size()<=128)return list;
        throw outside("list");
    }

    private static UnsupportedOperationException outside(String reason){
        return new UnsupportedOperationException("outside the saved enchantment slice: "+reason);
    }

    private static final class PathFailure extends RuntimeException {
        final boolean pastEnd;
        PathFailure(String reason,boolean pastEnd){super(reason,null,false,false);this.pastEnd=pastEnd;}
    }
}
