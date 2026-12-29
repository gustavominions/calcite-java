package calcite.pack;

import calcite.data.JsonReader.NumberToken;
import calcite.wire.NbtCodec.*;
import java.util.*;

import static calcite.pack.OrdinaryRegistryCodec.identifier;
import static calcite.pack.OrdinaryRegistryCodec.show;

/** Shared bounded native NETWORK_CODEC family. Never evaluates attributes or clocks. */
final class SavedVisualAttributes {
    private SavedVisualAttributes(){}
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
    private static final Set<String> EASE=Set.of("constant","linear","in_back","in_bounce","in_circ","in_cubic",
            "in_elastic","in_expo","in_quad","in_quart","in_quint","in_sine","in_out_back","in_out_bounce",
            "in_out_circ","in_out_cubic","in_out_elastic","in_out_expo","in_out_quad","in_out_quart","in_out_quint",
            "in_out_sine","out_back","out_bounce","out_circ","out_cubic","out_elastic","out_expo","out_quad",
            "out_quart","out_quint","out_sine");
    private static final int MAX_FRAMES=1024;

    /** Native positional and dimension visual maps share this identical subset. */
    static CompoundTag attributes(Object input){
        var out=new HashMap<String,Tag>();
        for(var field:map(input).entrySet()){
            String name=identifier((String)field.getKey());
            if(out.putIfAbsent(name,entry(name,field.getValue()))!=null)
                throw new UnsupportedOperationException("duplicate passive attribute");
        }
        return new CompoundTag(out);
    }

    private static Tag entry(String name,Object raw){
        Object value=raw;
        if(value instanceof Map<?,?> fields){
            if(!fields.keySet().equals(Set.of("modifier","argument"))||!"override".equals(fields.get("modifier")))
                throw new UnsupportedOperationException("unsupported passive attribute modifier");
            value=fields.get("argument");
        }
        return value(name,value);
    }

    private static Tag value(String name,Object value){
        if(COLORS.contains(name))return color(value,false);
        if(ALPHA_COLORS.contains(name))return color(value,true);
        if(VISUAL_FLOATS.contains(name)){
            float f=SavedDimensions.finiteFloat(value);
            if((NONNEGATIVE.contains(name)&&f<0)||(UNIT.contains(name)&&(f<0||f>1)))
                throw new UnsupportedOperationException("passive attribute outside range: "+name);
            return new FloatTag(f);
        }
        if(name.equals("minecraft:visual/has_sky_occluder"))return SavedDimensions.flag(value);
        throw new UnsupportedOperationException("unsupported passive attribute: "+name);
    }

    /** Native AttributeTrack default/explicit override, KeyframeTrack and EasingType.
     * Complex modifiers and solar/lunar/gameplay tracks cannot cross this projection. */
    static CompoundTag tracks(Object input){
        var out=new HashMap<String,Tag>();
        for(var element:map(input).entrySet()){
            String name=identifier((String)element.getKey());
            var track=map(element.getValue());
            if(!Set.of("modifier","keyframes","ease").containsAll(track.keySet())||
                    track.containsKey("modifier")&&!"override".equals(track.get("modifier")))
                throw new UnsupportedOperationException("unsupported passive track modifier or shape");
            if(!(track.get("keyframes") instanceof List<?> frames)||frames.isEmpty()||frames.size()>MAX_FRAMES)
                throw new UnsupportedOperationException("unsupported passive keyframe extent");
            var rows=new ArrayList<Tag>(frames.size());
            int prior=-1;
            for(Object frame:frames){
                var fields=map(frame);
                if(!fields.keySet().equals(Set.of("ticks","value")))throw new UnsupportedOperationException("unsupported passive keyframe shape");
                int tick=exactTicks(fields.get("ticks"));
                if(tick<prior)throw new IllegalArgumentException("Keyframes must be ordered by ticks field");
                prior=tick;
                var row=new HashMap<String,Tag>();row.put("ticks",new IntTag(tick));row.put("value",value(name,fields.get("value")));
                rows.add(new CompoundTag(row));
            }
            // Match native check_keyframes exactly, including its initial last-tick counter.
            if(rows.size()>1){int last=prior,repeats=0;
                for(Tag frame:rows){int tick=((IntTag)((CompoundTag)frame).children().get("ticks")).value();
                    if(tick==last){if(++repeats>2)throw new IllegalArgumentException("More than 2 keyframes on same tick: "+tick);}
                    else{repeats=0;last=tick;}
                }
            }
            var encoded=new HashMap<String,Tag>();encoded.put("keyframes",new ListTag(10,rows));
            if(track.containsKey("ease")){
                Tag ease=easing(track.get("ease"));
                if(!ease.equals(new StringTag("linear")))encoded.put("ease",ease);
            }
            if(out.putIfAbsent(name,new CompoundTag(encoded))!=null)throw new UnsupportedOperationException("duplicate passive track");
        }
        return new CompoundTag(out);
    }
    private static int exactTicks(Object raw){
        if(raw instanceof NumberToken token)try{
            var decimal=new java.math.BigDecimal(token.text());
            if(decimal.scale()>-10000&&decimal.scale()<10000){int tick=decimal.intValueExact();if(tick>=0)return tick;}
        }catch(ArithmeticException|NumberFormatException invalid){}
        throw new UnsupportedOperationException("unsupported passive keyframe tick");
    }
    private static Tag easing(Object raw){
        if(raw instanceof String name){
            if(!EASE.contains(name))throw new IllegalArgumentException("Unknown element id: "+name);
            return new StringTag(name);
        }
        var fields=map(raw);
        if(!fields.keySet().equals(Set.of("cubic_bezier"))||!(fields.get("cubic_bezier") instanceof List<?> list)||list.size()!=4)
            throw new UnsupportedOperationException("unsupported passive easing shape");
        var points=new ArrayList<Tag>(4);
        for(int i=0;i<4;i++){
            float f=SavedDimensions.finiteFloat(list.get(i));
            if(i%2==0&&(f<0||f>1))throw new IllegalArgumentException("x"+(i==0?1:2)+" must be in range [0; 1]");
            points.add(new FloatTag(f));
        }
        return new CompoundTag(Map.of("cubic_bezier",new ListTag(5,points)));
    }

    // STRING_RGB_COLOR and RGB/ARGB vector codecs yield lowercase encoded colors. The
    // vector's channels are red/green/blue[/alpha], each floor(f32*255) & 255.
    static Tag color(Object input,boolean alpha){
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
            }catch(ArithmeticException|NumberFormatException invalid){throw new UnsupportedOperationException("passive color integral range",invalid);}
        }else if(input instanceof List<?> values&&values.size()==(alpha?4:3)){
            int[] channels=new int[values.size()];
            for(int i=0;i<channels.length;i++){
                float v=SavedDimensions.finiteFloat(values.get(i));
                if(Math.abs(v)>1_000_000)throw new UnsupportedOperationException("passive color vector range");
                channels[i]=(int)Math.floor((double)(v*255.0f))&255;
            }
            packed=(channels[0]<<16)|(channels[1]<<8)|channels[2];
            if(alpha)packed|=channels[3]<<24;
        }else throw new UnsupportedOperationException("unsupported passive color");
        if(!alpha)packed&=0xffffff;
        return new StringTag(String.format(Locale.ROOT,"#%0"+n+"x",packed));
    }

    private static Map<?,?> map(Object raw){
        if(raw instanceof Map<?,?> fields)return fields;
        throw new IllegalArgumentException("Not a JSON object: "+show(raw));
    }
}
