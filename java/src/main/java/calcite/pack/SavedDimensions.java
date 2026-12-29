package calcite.pack;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.DoubleTag;
import calcite.wire.NbtCodec.FloatTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

import static calcite.pack.OrdinaryRegistryCodec.identifier;
import static calcite.pack.OrdinaryRegistryCodec.number;
import static calcite.pack.OrdinaryRegistryCodec.show;
import static calcite.pack.OrdinaryRegistryCodec.string;

final class SavedDimensions {
    private static final ByteTag FALSE=new ByteTag((byte)0);
    private static final CompoundTag EMPTY=new CompoundTag(Map.of());
    private static final ListTag EMPTY_LIST=new ListTag(0,List.of());

    record Reference(String registry,String id,boolean tag) {}
    record Bindings(Predicate<String> blockTag,Set<String> blocks,List<Reference> deferred) {}
    private record Field(String key,boolean required,Tag defaults,Function<Object,Tag> read) {}

    private SavedDimensions() {}

    static boolean supports(String group){return group.equals("timeline")||group.equals("dimension_type");}

    static OrdinaryRegistryCodec.Decoded read(String group,Map<?,?> value,Bindings bindings)throws IOException {
        var block=new ArrayList<Field>();
        if(group.equals("timeline")){
            block.add(required("clock",v->holder("world_clock",v,bindings,false)));
            block.add(optional("period_ticks",v->boundedInt(v,1,Integer.MAX_VALUE,"Value must be positive: "),null));
            block.add(optional("tracks",SavedVisualAttributes::tracks,EMPTY));
            block.add(optional("time_markers",SavedDimensions::markers,EMPTY));
        }else{
            block.add(optional("has_fixed_time",SavedDimensions::flag,FALSE));
            for(var name:List.of("has_skylight","has_ceiling","has_ender_dragon_fight"))
                block.add(required(name,SavedDimensions::flag));
            block.add(required("coordinate_scale",SavedDimensions::scale));
            block.add(required("min_y",v->range(v,-2032,2031)));
            block.add(required("height",v->range(v,16,4064)));
            block.add(required("logical_height",v->range(v,0,4064)));
            block.add(required("infiniburn",v->holders("block",v,bindings)));
            block.add(required("ambient_light",v->new FloatTag(finiteFloat(v))));
            block.add(required("monster_spawn_light_level",SavedDimensions::constantLight));
            block.add(required("monster_spawn_block_light_limit",v->range(v,0,15)));
            block.add(optional("skybox",v->choice(v,Set.of("none","overworld","end")),new StringTag("overworld")));
            block.add(optional("cardinal_light",v->choice(v,Set.of("default","nether")),new StringTag("default")));
            block.add(optional("attributes",SavedVisualAttributes::attributes,EMPTY));
            block.add(optional("timelines",v->holders("timeline",v,bindings),EMPTY_LIST));
            block.add(optional("default_clock",v->holder("world_clock",v,bindings,false),null));
        }
        var out=new HashMap<String,Tag>();
        var errors=new ArrayList<String>();
        boolean whole=true;
        for(var field:block){
            if(!value.containsKey(field.key())){
                if(field.required()){
                    errors.add("No key "+field.key()+" in MapLike["+show(value)+"]");
                    whole=false;
                }
                continue;
            }
            try{
                var parsed=field.read().apply(value.get(field.key()));
                if(!parsed.equals(field.defaults()))out.put(field.key(),parsed);
            }catch(IllegalArgumentException invalid){
                errors.add(invalid.getMessage());
                whole&=!field.required();
            }
        }
        if(whole){
            if(group.equals("dimension_type")){
                String error=dimensionError(out);
                if(error!=null)return OrdinaryRegistryCodec.rejected("Caught exception decoding "+show(value)+": "+error);
            }else if(out.get("period_ticks") instanceof IntTag period){
                if(out.get("time_markers") instanceof CompoundTag markers)
                    for(var source:((Map<?,?>)value.get("time_markers")).keySet()){
                        String name=identifier((String)source);
                        Tag marker=markers.children().get(name);
                        int ticks=marker instanceof IntTag tick?tick.value():((IntTag)((CompoundTag)marker).children().get("ticks")).value();
                        if(ticks>=period.value()){
                            String error="Time Marker ResourceKey[minecraft:clock_time_marker / "+name
                                    +"] must be in range [0; "+period.value()+")";
                            return OrdinaryRegistryCodec.rejected(errors.isEmpty()?error:String.join("; ",errors.reversed())+"; "+error);
                        }
                    }
                if(out.get("tracks") instanceof CompoundTag tracks){
                    for(var source:((Map<?,?>)value.get("tracks")).keySet()){
                        String name=identifier((String)source);
                        var track=(CompoundTag)tracks.children().get(name);
                        var frames=(ListTag)track.children().get("keyframes");
                        for(Tag frame:frames.elements()){
                            int ticks=((IntTag)((CompoundTag)frame).children().get("ticks")).value();
                            if(ticks>period.value()){
                                errors.add("Keyframe at tick "+ticks+" must be in range [0; "+period.value()+"]");
                                break;
                            }
                        }
                    }
                }
            }
        }
        if(!errors.isEmpty())return OrdinaryRegistryCodec.rejected(String.join("; ",errors.reversed()));
        return new OrdinaryRegistryCodec.Decoded(NbtCodec.writeNetwork(new CompoundTag(out)),null);
    }

    private static String dimensionError(Map<String,Tag> fields){
        int min=((IntTag)fields.get("min_y")).value();
        int height=((IntTag)fields.get("height")).value();
        int logical=((IntTag)fields.get("logical_height")).value();
        if(min+height>2032)return "min_y + height cannot be higher than: 2032";
        if(logical>height)return "logical_height cannot be higher than height";
        if(height%16!=0)return "height has to be multiple of 16";
        if(min%16!=0)return "min_y has to be a multiple of 16";
        return null;
    }

    private static Field required(String key,Function<Object,Tag> read){return new Field(key,true,null,read);}
    private static Field optional(String key,Function<Object,Tag> read,Tag defaults){return new Field(key,false,defaults,read);}

    private static DoubleTag scale(Object value){
        double d=number(value).doubleValue();
        double min=0.00001f,max=30000000.0;
        if(d<min||d>max)throw new IllegalArgumentException("Value "+d+" outside of range ["+min+":"+max+"]");
        return new DoubleTag(d);
    }

    static float finiteFloat(Object value){
        float result=number(value).floatValue();
        if(!Float.isFinite(result))throw outside("non-finite dimension number");
        return result;
    }

    private static IntTag range(Object value,int min,int max){
        int dec=number(value).intValue();
        if(dec<min||dec>max)throw new IllegalArgumentException("Value "+dec+" outside of range ["+min+":"+max+"]");
        return new IntTag(dec);
    }

    static IntTag boundedInt(Object value,int min,int max,String message){
        int dec=number(value).intValue();
        if(dec<min||dec>max)throw new IllegalArgumentException(message+dec);
        return new IntTag(dec);
    }

    private static Tag constantLight(Object value){
        if(value instanceof Map<?,?>)throw outside("nonconstant light provider");
        return range(value,0,15);
    }

    static ByteTag flag(Object value){
        if(value instanceof Boolean b)return new ByteTag((byte)(b?1:0));
        if(value instanceof calcite.data.JsonReader.NumberToken)return new ByteTag((byte)(number(value).byteValue()==0?0:1));
        throw new IllegalArgumentException("Not a boolean: "+show(value));
    }

    private static Tag choice(Object value,Set<String> names){
        String text=string(value);
        if(!names.contains(text))throw new IllegalArgumentException("Unknown element name: "+text);
        return new StringTag(text);
    }

    static Tag holders(String group,Object value,Bindings bindings){
        if(value instanceof String name&&name.startsWith("#"))
            return holder(group,name.substring(1),bindings,true);
        if(value instanceof List<?> supplied){
            var keys=new ArrayList<Tag>();
            for(Object item:supplied)keys.add(holder(group,item,bindings,false));
            return keys.isEmpty()?EMPTY_LIST:keys.size()==1?keys.getFirst():new ListTag(8,keys);
        }
        return holder(group,value,bindings,false);
    }

    static Tag holder(String group,Object value,Bindings bindings,boolean tag){
        String id=identifier(string(value));
        if(group.equals("block")){
            if(tag){
                if(!bindings.blockTag().test(id))throw new IllegalArgumentException("Missing tag: '"+id+"' in 'minecraft:block'");
                // This preliminary predicate can see a declaration before it is built.
                // Retain the requested name for validation against the actual bound tags.
                bindings.deferred().add(new Reference(group,id,true));
            }
            if(!tag&&!bindings.blocks().contains(id))
                throw outside("missing direct block holder");
        }else bindings.deferred().add(new Reference(group,id,tag));
        return new StringTag(tag?"#"+id:id);
    }

    private static Tag markers(Object value){
        if(!(value instanceof Map<?,?> fields))throw new IllegalArgumentException("Not a JSON object: "+show(value));
        var out=new HashMap<String,Tag>();
        for(var field:fields.entrySet()){
            String id=identifier((String)field.getKey());
            Tag tag;
            if(field.getValue() instanceof Map<?,?> row){
                if(!row.containsKey("ticks"))throw outside("time marker without ticks");
                var ticks=boundedInt(row.get("ticks"),0,Integer.MAX_VALUE,"Value must be non-negative: ");
                if(row.containsKey("show_in_commands")&&flag(row.get("show_in_commands")).value()!=0){
                    var marker=new HashMap<String,Tag>();
                    marker.put("ticks",ticks);
                    marker.put("show_in_commands",new ByteTag((byte)1));
                    tag=new CompoundTag(marker);
                }else tag=ticks;
            }else tag=boundedInt(field.getValue(),0,Integer.MAX_VALUE,"Value must be non-negative: ");
            if(out.putIfAbsent(id,tag)!=null)throw outside("duplicate marker key");
        }
        return new CompoundTag(out);
    }

    private static UnsupportedOperationException outside(String reason){return new UnsupportedOperationException(reason);}
}
