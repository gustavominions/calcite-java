package calcite.pack;

import calcite.command.BlockSavedText;
import calcite.data.JsonReader;
import calcite.data.JsonReader.NumberToken;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.FloatTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.ListTag;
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
    private enum Value { STRING, IDENTIFIER, PAINTING_SIZE, FLOAT, DAMAGE_SCALING, DAMAGE_EFFECT, DEATH_MESSAGE,
        VISUAL_LABEL, BOOL_ALWAYS, SOUND, POSITIVE_FLOAT, NONNEGATIVE_FLOAT, NONNEGATIVE_INT, REDSTONE_LEVEL }
    private static final Set<String> LABEL_STRINGS=Set.of("text","translate","fallback","color","font");
    private static final Set<String> LABEL_FLAGS=Set.of("bold","italic","underlined","strikethrough","obfuscated");
    private static final List<String> LABEL_WIRE_ORDER=List.of("text","translate","fallback","with","extra",
            "color","bold","italic","underlined","strikethrough","obfuscated","font");
    private static final Map<String,List<Field>> SCHEMAS=Map.of(
            "painting_variant",List.of(required("width",Value.PAINTING_SIZE),required("height",Value.PAINTING_SIZE),
                    required("asset_id",Value.IDENTIFIER),optional("title",Value.VISUAL_LABEL),optional("author",Value.VISUAL_LABEL)),
            "damage_type",List.of(required("message_id",Value.STRING),required("scaling",Value.DAMAGE_SCALING),
                    required("exhaustion",Value.FLOAT),defaults("effects",Value.DAMAGE_EFFECT,"hurt"),
                    defaults("death_message_type",Value.DEATH_MESSAGE,"default")),
            "banner_pattern",List.of(required("asset_id",Value.IDENTIFIER),required("translation_key",Value.STRING)),
            "decorated_pot_pattern",List.of(required("asset_id",Value.IDENTIFIER)),
            "jukebox_song",List.of(required("sound_event",Value.SOUND),required("description",Value.VISUAL_LABEL),
                    required("length_in_seconds",Value.POSITIVE_FLOAT),required("comparator_output",Value.REDSTONE_LEVEL)),
            "trim_pattern",List.of(required("asset_id",Value.IDENTIFIER),required("description",Value.VISUAL_LABEL),optional("decal",Value.BOOL_ALWAYS)),
            "trim_material",List.of(required("palette_id",Value.IDENTIFIER),required("description",Value.VISUAL_LABEL)),
            "world_clock",List.of());

    private static final List<Field> STOCK_INSTRUMENT=List.of(
            required("sound_event",Value.SOUND),required("use_duration",Value.NONNEGATIVE_FLOAT),
            required("range",Value.POSITIVE_FLOAT),new Field("durability_damage",Value.NONNEGATIVE_INT,false,new IntTag(0)),
            required("description",Value.VISUAL_LABEL));

    private OrdinaryRegistryCodec() {}

    static boolean supports(String registry){
        return SCHEMAS.containsKey(registry)||registry.equals("enchantment")||SavedDimensions.supports(registry)
                ||SavedWorldRegistries.supports(registry)||SavedStockAppearance.supports(registry)||registry.equals("dialog");
    }

    private static Field required(String name,Value value){return new Field(name,value,true,null);}
    private static Field optional(String name,Value value){return new Field(name,value,false,null);}
    private static Field defaults(String name,Value value,String plain){return new Field(name,value,false,new StringTag(plain));}

    record Decoded(byte[] packet,String error) {}

    static Decoded read(String registry,byte[] bytes,RegistrySnapshotOracle stock,SavedDimensions.Bindings bindings)throws IOException {
        return read(registry,bytes,stock,bindings,false);
    }

    /** Only the stock-ID physical owner may ask for this codec. It verifies
     * that the decoded non-description fields match the authenticated stock value. */
    static Decoded readStockInstrument(byte[] bytes)throws IOException{
        return read("instrument",bytes,null,null,true);
    }

    private static Decoded read(String registry,byte[] bytes,RegistrySnapshotOracle stock,SavedDimensions.Bindings bindings,
                                boolean stockInstrument)throws IOException {
        var schema=stockInstrument?STOCK_INSTRUMENT:SCHEMAS.get(registry);
        if((!stockInstrument&&!supports(registry))||bytes.length>65536)
            throw new UnsupportedOperationException("outside the ordinary registry codec");
        String json=new String(bytes,StandardCharsets.UTF_8);
        Object decoded;
        try{decoded=JsonReader.parseDocument(json);}
        catch(IllegalArgumentException syntax){return new Decoded(null,"com.google.gson.JsonSyntaxException");}
        if(!(decoded instanceof Map<?,?> fields))return rejected("Not a JSON object: "+show(decoded));
        if(SavedDimensions.supports(registry))return SavedDimensions.read(registry,fields,bindings);
        if(SavedWorldRegistries.supports(registry))return SavedWorldRegistries.read(registry,fields,bindings);
        if(SavedStockAppearance.supports(registry))return SavedStockAppearance.read(registry,fields,bindings);
        if(registry.equals("dialog"))return SavedNotices.read(fields,bindings);
        if(registry.equals("enchantment")){
            try{return SavedEnchantmentCodec.read(fields,stock);}
            catch(IllegalArgumentException invalid){throw new UnsupportedOperationException("saved enchantment field diagnostic",invalid);}
        }
        var output=new HashMap<String,Tag>(16);
        var errors=new ArrayList<String>();
        for(var field:schema){
            if(!fields.containsKey(field.name())){
                if(field.required())errors.add("No key "+field.name()+" in MapLike["+show(fields)+"]");
                else if(field.value()==Value.BOOL_ALWAYS)output.put(field.name(),new ByteTag((byte)0));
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
            case VISUAL_LABEL -> visualLabel(value);
            case BOOL_ALWAYS -> SavedDimensions.flag(value);
            case SOUND -> sound(value);
            case POSITIVE_FLOAT -> {
                float result=SavedDimensions.finiteFloat(value);
                if(result<=0.0f)throw new IllegalArgumentException("Value must be positive: "+result);
                yield new FloatTag(result);
            }
            case NONNEGATIVE_FLOAT -> {
                float result=SavedDimensions.finiteFloat(value);
                if(result<0.0f)throw new IllegalArgumentException("Value must be non-negative: "+result);
                yield new FloatTag(result);
            }
            case NONNEGATIVE_INT -> SavedDimensions.boundedInt(value,0,Integer.MAX_VALUE,"Value must be non-negative: ");
            case REDSTONE_LEVEL -> SavedDimensions.boundedInt(value,0,15,"Value must be within range [0;15]: ");
        };
    }

    static Tag savedLabel(Object value){
        var saved=BlockSavedText.read(label(value,0));
        if(saved.error()!=null)throw new UnsupportedOperationException("unsupported saved registry label");
        return labelWire(saved.tag());
    }

    /** Existing ordinary registry visual labels only. Preserve the old text subset and
     * extend the data-only fallback with the already bounded passive pack description parser.
     * The notice/item codecs still call savedLabel and keep their original admission. */
    private static Tag visualLabel(Object value){
        try{return savedLabel(value);}catch(UnsupportedOperationException notOldSubset){
            return visualLabelWire(PackMetadata.passiveNbtDescription(value));
        }
    }
    private static Tag visualLabelWire(Tag value){
        if(value instanceof ListTag list)
            return new ListTag(list.elementType(),list.elements().stream().map(OrdinaryRegistryCodec::visualLabelWire).toList());
        if(!(value instanceof CompoundTag row))return value;
        if(row.children().containsKey(""))return new CompoundTag(Map.of("",visualLabelWire(row.children().get(""))));
        var out=new HashMap<String,Tag>(16);
        for(String key:List.of("text","translate","keybind","atlas","sprite","fallback","with","extra","color","shadow_color", "bold","italic",
                "underlined","strikethrough","obfuscated","insertion","font")){
            Tag child=row.children().get(key);
            if(child!=null)out.put(key,visualLabelWire(child));
        }
        if(out.size()!=row.children().size())throw new UnsupportedOperationException("outside passive registry label");
        return new CompoundTag(out);
    }

    static Tag sound(Object value){
        if(value instanceof String name){
            String id=identifier(name);
            if(!BlockSavedText.builtInName("minecraft:sound_event",id))
                throw new UnsupportedOperationException("unknown stock sound event");
            return new StringTag(id);
        }
        if(!(value instanceof Map<?,?> fields)||!(fields.get("sound_id") instanceof String name))
            throw new UnsupportedOperationException("unsupported inline sound event");
        var out=new HashMap<String,Tag>();
        out.put("sound_id",new StringTag(identifier(name)));
        if(fields.get("range") instanceof NumberToken)out.put("range",new FloatTag(SavedDimensions.finiteFloat(fields.get("range"))));
        return new CompoundTag(out);
    }

    private static Tag label(Object value,int depth){
        if(depth>16)throw new UnsupportedOperationException("registry label depth");
        if(value instanceof String text)return new StringTag(text);
        if(value instanceof List<?> children){
            if(children.size()>256)throw new UnsupportedOperationException("registry label width");
            return BlockSavedText.list(children.stream().map(child->label(child,depth+1)).toList());
        }
        if(value instanceof Map<?,?> fields){
            var out=new HashMap<String,Tag>();
            for(var field:fields.entrySet()){
                String key=(String)field.getKey();
                Object child=field.getValue();
                if(LABEL_STRINGS.contains(key)&&child instanceof String text)out.put(key,new StringTag(text));
                else if(LABEL_FLAGS.contains(key)&&child instanceof Boolean flag)out.put(key,new ByteTag((byte)(flag?1:0)));
                else if((key.equals("with")||key.equals("extra"))&&child instanceof List<?>)out.put(key,label(child,depth+1));
                else throw new UnsupportedOperationException("unsupported registry label field");
            }
            return new CompoundTag(out);
        }
        throw new UnsupportedOperationException("unsupported registry label");
    }

    private static Tag labelWire(Tag value){
        if(value instanceof ListTag list)
            return new ListTag(list.elementType(),list.elements().stream().map(OrdinaryRegistryCodec::labelWire).toList());
        if(!(value instanceof CompoundTag row))return value;
        if(row.children().containsKey(""))return new CompoundTag(Map.of("",labelWire(row.children().get(""))));
        var out=new HashMap<String,Tag>(16);
        for(String key:LABEL_WIRE_ORDER){
            Tag child=row.children().get(key);
            if(child!=null)out.put(key,labelWire(child));
        }
        return new CompoundTag(out);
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
