package calcite.pack;

import calcite.data.JsonReader;
import calcite.data.JsonReader.NumberToken;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.FloatTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import calcite.wire.RegistrySnapshotOracle;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Network codecs for stock-shaped entries with no deferred holder references. */
final class OrdinaryRegistryCodec {
    private record Field(String name,Value value,boolean required,Tag defaults) {}
    private enum Value { STRING, IDENTIFIER, PAINTING_SIZE, FLOAT, DAMAGE_SCALING, DAMAGE_EFFECT, DEATH_MESSAGE, LITERAL }
    private static final Map<String,List<Field>> SCHEMAS=Map.of(
            "painting_variant",List.of(required("width",Value.PAINTING_SIZE),required("height",Value.PAINTING_SIZE),
                    required("asset_id",Value.IDENTIFIER),optional("title",Value.LITERAL),optional("author",Value.LITERAL)),
            "damage_type",List.of(required("message_id",Value.STRING),required("scaling",Value.DAMAGE_SCALING),
                    required("exhaustion",Value.FLOAT),defaults("effects",Value.DAMAGE_EFFECT,"hurt"),
                    defaults("death_message_type",Value.DEATH_MESSAGE,"default")),
            "banner_pattern",List.of(required("asset_id",Value.IDENTIFIER),required("translation_key",Value.STRING)),
            "decorated_pot_pattern",List.of(required("asset_id",Value.IDENTIFIER)),
            "world_clock",List.of());

    private OrdinaryRegistryCodec() {}

    static boolean supports(String registry){return SCHEMAS.containsKey(registry)||registry.equals("enchantment");}

    private static Field required(String name,Value value){return new Field(name,value,true,null);}
    private static Field optional(String name,Value value){return new Field(name,value,false,null);}
    private static Field defaults(String name,Value value,String plain){return new Field(name,value,false,new StringTag(plain));}

    record Decoded(byte[] packet,String error) {}

    static Decoded read(String registry,byte[] bytes,RegistrySnapshotOracle stock)throws IOException {
        var schema=SCHEMAS.get(registry);
        if(!supports(registry)||bytes.length>65536)throw new UnsupportedOperationException("outside the ordinary registry codec");
        String json=new String(bytes,StandardCharsets.UTF_8);
        Object decoded;
        try{decoded=JsonReader.parseDocument(json);}
        catch(IllegalArgumentException syntax){return new Decoded(null,"com.google.gson.JsonSyntaxException");}
        if(!(decoded instanceof Map<?,?> fields))return rejected("Not a JSON object: "+show(decoded));
        if(registry.equals("enchantment")){
            try{return SavedEnchantmentCodec.read(fields,stock);}
            catch(IllegalArgumentException invalid){throw new UnsupportedOperationException("saved enchantment field diagnostic",invalid);}
        }
        var output=new HashMap<String,Tag>(16);
        var errors=new ArrayList<String>();
        for(var field:schema){
            if(!fields.containsKey(field.name())){
                if(field.required())errors.add("No key "+field.name()+" in MapLike["+show(fields)+"]");
                continue;
            }
            try{
                var value=read(field.value(),fields.get(field.name()));
                if(!value.equals(field.defaults()))output.put(field.name(),value);
            }catch(IllegalArgumentException invalid){errors.add(invalid.getMessage());}
        }
        if(!errors.isEmpty())return rejected(String.join("; ",errors.reversed()));
        return new Decoded(NbtCodec.writeNetwork(new CompoundTag(output)),null);
    }

    static Decoded rejected(String message){return new Decoded(null,"java.lang.IllegalStateException: "+message);}

    private static Tag read(Value kind,Object value){
        return switch(kind){
            case STRING -> new StringTag(string(value));
            case IDENTIFIER -> new StringTag(identifier(string(value)));
            case PAINTING_SIZE -> {
                int n=number(value).intValue();
                if(n<1||n>16)throw new IllegalArgumentException("Value must be within range [1;16]: "+n);
                yield new IntTag(n);
            }
            case FLOAT -> {
                if(!(value instanceof NumberToken token))throw new IllegalArgumentException("Not a number: "+show(value));
                float n=Float.parseFloat(token.text());
                if(!Float.isFinite(n))throw new UnsupportedOperationException("non-finite registry number");
                yield new FloatTag(n);
            }
            case DAMAGE_SCALING -> name(value,Set.of("never","when_caused_by_living_non_player","always"));
            case DAMAGE_EFFECT -> name(value,Set.of("hurt","thorns","drowning","burning","poking","freezing"));
            case DEATH_MESSAGE -> name(value,Set.of("default","fall_variants","intentional_game_design"));
            case LITERAL -> {
                if(!(value instanceof String text))throw new UnsupportedOperationException("nonliteral registry label");
                yield new StringTag(text);
            }
        };
    }

    private static StringTag name(Object value,Set<String> known){
        String id=string(value);
        if(!known.contains(id))throw new IllegalArgumentException("Unknown element name: "+id);
        return new StringTag(id);
    }

    static String string(Object value){
        if(value instanceof String text)return text;
        throw new IllegalArgumentException("Not a string: "+show(value));
    }

    static BigDecimal number(Object value){
        if(value instanceof NumberToken token)try{return new BigDecimal(token.text());}
        catch(NumberFormatException invalid){throw new UnsupportedOperationException("unrepresentable registry number");}
        throw new IllegalArgumentException("Not a number: "+show(value));
    }

    static String identifier(String value){
        int colon=value.indexOf(':');
        String namespace=colon<=0?"minecraft":value.substring(0,colon);
        String path=value.substring(colon+1);
        String qualified=namespace+":"+path;
        if(!namespace.matches("[a-z0-9_.-]*"))throw new IllegalArgumentException(
                "Not a valid resource location: "+value+" Non [a-z0-9_.-] character in namespace of identifier: "+qualified);
        if(!path.matches("[a-z0-9/._-]*"))throw new IllegalArgumentException(
                "Not a valid resource location: "+value+" Non [a-z0-9/._-] character in path of location: "+qualified);
        return qualified;
    }

    static String show(Object value){
        var output=new StringBuilder();
        appendJson(output,value);
        return output.toString();
    }

    private static void appendJson(StringBuilder out,Object value){
        if(value instanceof String text){
            out.append('"');
            for(int i=0;i<text.length();i++)switch(text.charAt(i)){
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    char c=text.charAt(i);
                    if(c<32||c=='\u2028'||c=='\u2029')out.append(String.format("\\u%04x",(int)c));
                    else out.append(c);
                }
            }
            out.append('"');
        }else if(value instanceof NumberToken number)out.append(number.text());
        else if(value instanceof Map<?,?> map){
            out.append('{');
            boolean first=true;
            for(var field:map.entrySet()){
                if(!first)out.append(',');
                first=false;
                appendJson(out,field.getKey());out.append(':');appendJson(out,field.getValue());
            }
            out.append('}');
        }else if(value instanceof List<?> list){
            out.append('[');
            for(int i=0;i<list.size();i++){
                if(i>0)out.append(',');
                appendJson(out,list.get(i));
            }
            out.append(']');
        }else out.append(value);
    }
}
