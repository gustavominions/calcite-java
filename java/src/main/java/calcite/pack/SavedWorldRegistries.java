package calcite.pack;

import calcite.data.JsonReader.NumberToken;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.FloatTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static calcite.pack.OrdinaryRegistryCodec.identifier;
import static calcite.pack.OrdinaryRegistryCodec.number;
import static calcite.pack.OrdinaryRegistryCodec.show;
import static calcite.pack.OrdinaryRegistryCodec.string;

final class SavedWorldRegistries {
    private record Field(String name,boolean required,Function<Object,Tag> read) {}
    private static final Set<String> COLORS=Set.of(
            "minecraft:visual/fog_color","minecraft:visual/water_fog_color","minecraft:visual/sky_color",
            "minecraft:visual/block_light_tint","minecraft:visual/sky_light_color",
            "minecraft:visual/night_vision_color","minecraft:visual/ambient_light_color");
    private static final Set<String> ALPHA_COLORS=Set.of("minecraft:visual/sunrise_sunset_color","minecraft:visual/cloud_color");
    private static final Set<String> VISUAL_FLOATS=Set.of(
            "minecraft:visual/fog_start_distance","minecraft:visual/fog_end_distance",
            "minecraft:visual/sky_fog_end_distance","minecraft:visual/cloud_fog_end_distance",
            "minecraft:visual/water_fog_start_distance","minecraft:visual/water_fog_end_distance",
            "minecraft:visual/cloud_height","minecraft:visual/moon_angle",
            "minecraft:visual/star_angle","minecraft:visual/star_brightness","minecraft:visual/sky_light_factor",
            "minecraft:audio/music_volume");
    private static final Set<String> NONNEGATIVE=Set.of("minecraft:visual/fog_end_distance","minecraft:visual/sky_fog_end_distance",
            "minecraft:visual/cloud_fog_end_distance","minecraft:visual/water_fog_end_distance");
    private static final Set<String> UNIT=Set.of("minecraft:visual/star_brightness","minecraft:visual/sky_light_factor","minecraft:audio/music_volume");
    private static final List<String> EFFECT_COLORS=List.of("water_color","foliage_color","dry_foliage_color","grass_color");

    private SavedWorldRegistries() {}

    static boolean supports(String group){return group.equals("cat_variant")||group.equals("worldgen/biome");}

    static OrdinaryRegistryCodec.Decoded read(String group,Map<?,?> row,SavedDimensions.Bindings bindings)throws IOException{
        var fields=group.equals("cat_variant")?List.of(
                req("asset_id",v->new StringTag(identifier(string(v)))),
                req("baby_asset_id",v->new StringTag(identifier(string(v)))),
                req("spawn_conditions",v->selectors(v,bindings))
        ):List.of(
                req("has_precipitation",SavedDimensions::flag),
                req("temperature",SavedWorldRegistries::floating),
                opt("temperature_modifier",v->choice(v,Set.of("none","frozen"))),
                req("downfall",SavedWorldRegistries::floating),
                opt("attributes",SavedWorldRegistries::attributes),
                req("effects",SavedWorldRegistries::effects),
                req("carvers",v->{references("worldgen/carver",v,bindings);return null;}),
                req("features",v->{for(Object step:list(v))references("worldgen/placed_feature",step,bindings);return null;})
        );
        var out=new HashMap<String,Tag>(16);
        var errors=new ArrayList<String>();
        for(var field:fields){
            try{
                if(row.containsKey(field.name())){
                    Tag parsed=field.read().apply(row.get(field.name()));
                    if(parsed!=null)out.put(field.name(),parsed);
                }else if(field.required())throw missing(field.name(),row);
            }catch(IllegalArgumentException invalid){errors.add(invalid.getMessage());}
        }
        if(!errors.isEmpty())return OrdinaryRegistryCodec.rejected(String.join("; ",errors.reversed()));
        return new OrdinaryRegistryCodec.Decoded(NbtCodec.writeNetwork(new CompoundTag(out)),null);
    }

    private static Field req(String name,Function<Object,Tag> read){return new Field(name,true,read);}
    private static Field opt(String name,Function<Object,Tag> read){return new Field(name,false,read);}

    private static IllegalArgumentException missing(String name,Map<?,?> row){
        return new IllegalArgumentException("No key "+name+" in MapLike["+show(row)+"]");
    }

    private static Object required(Map<?,?> row,String name){
        if(!row.containsKey(name))throw missing(name,row);
        return row.get(name);
    }

    private static Tag selectors(Object value,SavedDimensions.Bindings bindings){
        var errors=new ArrayList<String>();
        for(Object entry:list(value)){
            Map<?,?> row=map(entry);
            var local=new ArrayList<String>(2);
            if(row.containsKey("condition")){
                try{condition(map(row.get("condition")),bindings);}
                catch(IllegalArgumentException invalid){local.add(invalid.getMessage());}
            }
            try{number(required(row,"priority")).intValue();}
            catch(IllegalArgumentException invalid){local.add(invalid.getMessage());}
            if(!local.isEmpty())errors.add(String.join("; ",local.reversed()));
        }
        if(!errors.isEmpty())throw new IllegalArgumentException(String.join("; ",errors.reversed()));
        return null; // priorities and predicates are server-only
    }

    private static void condition(Map<?,?> row,SavedDimensions.Bindings bindings){
        String type=identifier(string(required(row,"type")));
        switch(type){
            case "minecraft:biome" -> references("worldgen/biome",required(row,"biomes"),bindings);
            case "minecraft:structure" -> references("worldgen/structure",required(row,"structures"),bindings);
            case "minecraft:moon_brightness" -> moon(required(row,"range"));
            default -> throw new IllegalArgumentException("Unknown registry key in ResourceKey[minecraft:root / minecraft:spawn_condition_type]: "+type);
        }
    }

    private static void moon(Object range){
        if(range instanceof Map<?,?> row){
            Double min=row.containsKey("min")?number(row.get("min")).doubleValue():null;
            Double max=row.containsKey("max")?number(row.get("max")).doubleValue():null;
            if(min!=null&&max!=null&&min>max)
                throw new IllegalArgumentException("Swapped bounds in range: Optional["+min+"] is higher than Optional["+max+"]");
        }else if(!(range instanceof NumberToken))
            throw new IllegalArgumentException("Failed to parse either. First: Not a JSON object: "+show(range)
                    +"; Second: Not a number: "+show(range));
    }

    private static void references(String registry,Object value,SavedDimensions.Bindings bindings){
        if(value instanceof List<?> rows){
            for(Object row:rows)reference(registry,row,bindings,false);
        }else reference(registry,value,bindings,true);
    }

    private static void reference(String registry,Object value,SavedDimensions.Bindings bindings,boolean allowsTag){
        if(!(value instanceof String raw))throw new UnsupportedOperationException("inline worldgen holder");
        boolean tag=allowsTag&&raw.startsWith("#");
        String id=identifier(tag?raw.substring(1):raw);
        bindings.deferred().add(new SavedDimensions.Reference(registry,id,tag));
    }

    private static Tag floating(Object input){return new FloatTag(SavedDimensions.finiteFloat(input));}

    private static Tag attributes(Object input){
        var out=new HashMap<String,Tag>();
        for(var field:map(input).entrySet()){
            String name=identifier((String)field.getKey());
            if(out.putIfAbsent(name,visualAttribute(name,field.getValue()))!=null)
                throw new UnsupportedOperationException("duplicate biome attribute");
        }
        return out.isEmpty()?null:new CompoundTag(out);
    }

    /** Bare positional visual attributes only, as NETWORK_CODEC keeps the synced fields.
     * Explicit override is normalized by native unwrap_override. Other modifiers or gameplay
     * attributes are still refused: this codec is not a server environment evaluator. */
    private static Tag visualAttribute(String name,Object raw){
        Object value=raw;
        if(value instanceof Map<?,?> fields){
            if(!fields.keySet().equals(Set.of("modifier","argument"))||!"override".equals(fields.get("modifier")))
                throw new UnsupportedOperationException("unsupported biome attribute modifier");
            value=fields.get("argument");
        }
        if(COLORS.contains(name))return color(value,false);
        if(ALPHA_COLORS.contains(name))return color(value,true);
        if(VISUAL_FLOATS.contains(name)){
            float f=SavedDimensions.finiteFloat(value);
            if((NONNEGATIVE.contains(name)&&f<0)||(UNIT.contains(name)&&(f<0||f>1)))
                throw new UnsupportedOperationException("biome attribute outside range: "+name);
            return new FloatTag(f);
        }
        if(name.equals("minecraft:visual/has_sky_occluder"))return SavedDimensions.flag(value);
        throw new UnsupportedOperationException("unsupported biome attribute: "+name);
    }

    private static Tag effects(Object input){
        var row=map(input);
        var out=new HashMap<String,Tag>();
        for(String name:EFFECT_COLORS)
            if(row.containsKey(name)||name.equals("water_color"))out.put(name,color(required(row,name),false));
        if(row.containsKey("grass_color_modifier")){
            Tag mod=choice(row.get("grass_color_modifier"),Set.of("none","dark_forest","swamp"));
            if(mod!=null)out.put("grass_color_modifier",mod);
        }
        return new CompoundTag(out);
    }

    private static Tag choice(Object input,Set<String> valid){
        String name=string(input);
        if(!valid.contains(name))throw new IllegalArgumentException("Unknown element name: "+name);
        return name.equals("none")?null:new StringTag(name);
    }

    // STRING_RGB_COLOR and RGB/ARGB vector codecs yield lowercase encoded colors. The
    // vector's channels are red/green/blue[/alpha], each floor(f32*255) & 255.
    private static Tag color(Object input,boolean alpha){
        int n=alpha?8:6;
        if(input instanceof String text&&text.matches(alpha?"#[0-9A-Fa-f]{8}":"#[0-9A-Fa-f]{6}"))
            return new StringTag(text.toLowerCase(Locale.ROOT));
        int packed;
        if(input instanceof NumberToken token){
            try{
                var decimal=new java.math.BigDecimal(token.text());
                if(decimal.scale()<=-10000||decimal.scale()>=10000)throw new ArithmeticException();
                long value=decimal.longValueExact();
                if(value<Integer.MIN_VALUE||value>0xffff_ffffL)throw new ArithmeticException();
                packed=(int)value;
            }catch(ArithmeticException|NumberFormatException invalid){throw new UnsupportedOperationException("biome color integral range",invalid);}
        }else if(input instanceof List<?> values&&values.size()==(alpha?4:3)){
            int[] channels=new int[values.size()];
            for(int i=0;i<channels.length;i++){
                float v=SavedDimensions.finiteFloat(values.get(i));
                if(Math.abs(v)>1_000_000)throw new UnsupportedOperationException("biome color vector range");
                channels[i]=(int)Math.floor((double)(v*255.0f))&255;
            }
            packed=(channels[0]<<16)|(channels[1]<<8)|channels[2];
            if(alpha)packed|=channels[3]<<24;
        }else throw new UnsupportedOperationException("unsupported biome color");
        if(!alpha)packed&=0xffffff;
        return new StringTag(String.format(Locale.ROOT,"#%0"+n+"x",packed));
    }

    private static Map<?,?> map(Object value){
        if(value instanceof Map<?,?> row)return row;
        throw new IllegalArgumentException("Not a JSON object: "+show(value));
    }

    private static List<?> list(Object value){
        if(value instanceof List<?> rows)return rows;
        throw new IllegalArgumentException("Not a json array: "+show(value));
    }
}
