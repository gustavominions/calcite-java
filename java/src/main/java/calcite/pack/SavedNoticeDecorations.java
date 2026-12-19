package calcite.pack;

import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.DoubleTag;
import calcite.wire.NbtCodec.FloatTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import calcite.world.VanillaWorldRegistries;

import java.util.ArrayList;
import java.util.HashMap;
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
import static calcite.pack.SavedNoticeItems.*;

final class SavedNoticeDecorations {
    private static final Set<String> OPERATIONS=Set.of("add_value","add_multiplied_base","add_multiplied_total");
    private static final Set<String> SLOTS=Set.of("mainhand","offhand","feet","legs","chest","head","body","saddle");
    private static final Set<String> MODIFIER_SLOTS=Set.of("any","mainhand","offhand","hand","feet","legs","chest","head","armor","body","saddle");
    private static final Set<String> SHAPES=Set.of("small_ball","large_ball","star","creeper","burst");
    private static final Set<String> ICONS=Set.of("player","frame","red_marker","blue_marker","target_x","target_point",
            "player_off_map","player_off_limits","mansion","monument","banner_white","banner_orange","banner_magenta",
            "banner_light_blue","banner_yellow","banner_lime","banner_pink","banner_gray","banner_light_gray","banner_cyan",
            "banner_purple","banner_blue","banner_brown","banner_green","banner_red","banner_black","red_x","village_desert",
            "village_plains","village_savanna","village_snowy","village_taiga","jungle_temple","swamp_hut","trial_chambers",
            "abandoned_camp","ancient_city","desert_pyramid","mineshaft","ocean_ruin_warm");
    private static final ByteTag OFF=new ByteTag((byte)0),ON=new ByteTag((byte)1);

    private SavedNoticeDecorations(){}

    static Tag attributes(Object value){
        return listOf(value,10,entry->{
            var row=new Row(entry);
            row.required("type",v->new StringTag(known("attribute",v)));
            row.required("id",SavedNoticeDecorations::id);
            row.required("amount",SavedNoticeDecorations::decimal);
            row.required("operation",v->choice(v,OPERATIONS));
            row.optional("slot",v->choice(v,MODIFIER_SLOTS),new StringTag("any"));
            row.optional("display",raw->{
                var form=new Row(raw);
                var kind=choice(required(form.fields,"type"),Set.of("default","hidden","override"));
                if(kind.equals(new StringTag("override")))form.required("value",OrdinaryRegistryCodec::savedLabel);
                form.out.put("type",kind);
                return form.result();
            },new CompoundTag(Map.of("type",new StringTag("default"))));
            return row.result();
        });
    }

    static Tag equipment(Object value){
        var row=new Row(value);
        row.required("slot",v->choice(v,SLOTS));
        row.optional("equip_sound",v->new StringTag(known("sound_event",v)),null);
        row.optional("asset_id",SavedNoticeDecorations::id,null);
        row.optional("camera_overlay",SavedNoticeDecorations::id,null);
        row.optional("allowed_entities",raw->{
            if(raw instanceof String text&&!text.startsWith("#"))return new StringTag(known("entity_type",raw));
            if(raw instanceof List<?> fields){
                var entries=fields.stream().map(x->(Tag)new StringTag(known("entity_type",x))).toList();
                return entries.size()==1?entries.getFirst():new ListTag(entries.isEmpty()?0:8,entries);
            }
            throw outside("unverified decorative equipment entity tag");
        },null);
        for(String field:List.of("dispensable","swappable","damage_on_hurt"))row.optional(field,SavedDimensions::flag,ON);
        for(String field:List.of("equip_on_interact","can_be_sheared"))row.optional(field,SavedDimensions::flag,OFF);
        row.optional("shearing_sound",v->new StringTag(known("sound_event",v)),null);
        return row.result();
    }

    static Tag entity(Object value){
        var row=map(value);
        if(!row.containsKey("id"))throw invalid("Expected 'id' field in "+show(value));
        String kind=known("entity_type",row.get("id"));
        if(row.size()>1)throw outside("extended decorative entity data");
        return new CompoundTag(Map.of("id",new StringTag(kind)));
    }

    static Tag potion(Object value){
        if(value instanceof String raw)return new CompoundTag(Map.of("potion",new StringTag(known("potion",raw))));
        var row=new Row(value);
        row.optional("potion",v->new StringTag(known("potion",v)),null);
        row.optional("custom_color",SavedNoticeDecorations::integer,null);
        row.optional("custom_effects",v->listOf(v,10,effect->effect(effect,true,0)),new ListTag(0,List.of()));
        row.optional("custom_name",v->new StringTag(string(v)),null);
        return row.result();
    }

    private static Tag effect(Object raw,boolean outer,int depth){
        if(depth>8)throw outside("nested decorative potion effect");
        var row=new Row(raw);
        if(outer)row.required("id",v->new StringTag(known("mob_effect",v)));
        row.optional("amplifier",v->new ByteTag((byte)number(v).intValue()),OFF);
        row.optional("duration",SavedNoticeDecorations::integer,new IntTag(0));
        row.optional("ambient",SavedDimensions::flag,OFF);
        row.optional("show_particles",SavedDimensions::flag,ON);
        row.optional("show_icon",SavedDimensions::flag,null);
        row.optional("hidden_effect",v->effect(v,false,depth+1),null);
        row.out.putIfAbsent("show_icon",row.out.getOrDefault("show_particles",ON));
        if(outer)row.out.remove("hidden_effect");
        return row.result();
    }

    static Tag firework(Object value){
        var row=new Row(value);
        row.required("shape",v->choice(v,SHAPES));
        row.optional("colors",v->listOf(v,3,SavedNoticeDecorations::integer),new ListTag(0,List.of()));
        row.optional("fade_colors",v->listOf(v,3,SavedNoticeDecorations::integer),new ListTag(0,List.of()));
        row.optional("has_trail",SavedDimensions::flag,OFF);
        row.optional("has_twinkle",SavedDimensions::flag,OFF);
        return row.result();
    }

    static Tag mapDecorations(Object value){
        return mapped(value,(name,payload)->{
            var row=new Row(payload);
            row.required("type",v->{
                String id=identifier(string(v));
                if(!id.startsWith("minecraft:")||!ICONS.contains(id.substring(10)))throw invalid(unknown("map_decoration_type",id));
                return new StringTag(id);
            });
            row.required("x",SavedNoticeDecorations::decimal);
            row.required("z",SavedNoticeDecorations::decimal);
            row.required("rotation",v->new FloatTag(SavedDimensions.finiteFloat(v)));
            return row.result();
        });
    }

    static Tag debugState(Object value){
        var ordered=new HashMap<String,Tag>();
        var missed=new LinkedHashMap<String,Object>();
        var failures=new ArrayList<String>();
        for(var e:map(value).entrySet()){
            String raw=(String)e.getKey();
            String block;
            try{block=known("block",raw);}
            catch(IllegalArgumentException bad){
                missed.put(raw,e.getValue());failures.add(bad.getMessage()+"; "+bad.getMessage());continue;
            }
            try{
                String prop=string(e.getValue());
                if(!VanillaWorldRegistries.v26_4_1().hasBlockProperty(block,prop))
                    throw invalid("No property on "+block+" with name: "+prop);
                if(ordered.putIfAbsent(block,new StringTag(prop))!=null)throw invalid("Duplicate entry for key: '"+block+"'");
            }catch(IllegalArgumentException bad){missed.put(raw,e.getValue());failures.add(bad.getMessage());}
        }
        return completeMap(ordered,missed,failures);
    }

    static Tag consumable(Object value){
        var row=new Row(value);
        row.optional("consume_seconds",v->{
            float t=SavedDimensions.finiteFloat(v);
            if(t<0)throw invalid("Value must be non-negative: "+t);
            return new FloatTag(t);
        },new FloatTag(1.6f));
        row.optional("animation",v->choice(v,Set.of("none","eat","drink","block","bow","trident","crossbow",
                "spyglass","toot_horn","brush","bundle","spear")),new StringTag("eat"));
        row.optional("sound",v->new StringTag(known("sound_event",v)),null);
        row.optional("has_consume_particles",SavedDimensions::flag,ON);
        row.optional("on_consume_effects",v->listOf(v,10,entry->{
            var data=map(entry);
            known("consume_effect_type",required(data,"type"));
            throw outside("notice effect payloads are not decoded");
        }),new ListTag(0,List.of()));
        return row.result();
    }

    private interface EntryReader {Tag read(String key,Object value);}

    private static Tag mapped(Object value,EntryReader read){
        var out=new HashMap<String,Tag>();
        var missed=new LinkedHashMap<String,Object>();
        var errors=new ArrayList<String>();
        for(var e:map(value).entrySet()){
            String key=(String)e.getKey();
            try{out.put(key,read.read(key,e.getValue()));}
            catch(IllegalArgumentException bad){missed.put(key,e.getValue());errors.add(bad.getMessage());}
        }
        return completeMap(out,missed,errors);
    }

    private static Tag completeMap(Map<String,Tag> out,Map<String,Object> missed,List<String> errors){
        if(!errors.isEmpty())throw invalid(String.join("; ",errors.reversed())+" missed input: "+show(missed));
        return new CompoundTag(out);
    }

    private static Tag listOf(Object value,int tagType,Function<Object,Tag> read){
        if(!(value instanceof List<?> rows))throw invalid("Not a json array: "+show(value));
        var out=new ArrayList<Tag>();
        var errors=new ArrayList<String>();
        for(Object row:rows){
            try{out.add(read.apply(row));}
            catch(IllegalArgumentException bad){errors.add(bad.getMessage());}
        }
        if(!errors.isEmpty())throw invalid(String.join("; ",errors.reversed()));
        return new ListTag(out.isEmpty()?0:tagType,out);
    }

    private static Tag id(Object input){return new StringTag(identifier(string(input)));}
    private static Tag integer(Object input){return new IntTag(number(input).intValue());}
    private static Tag decimal(Object input){
        double n=number(input).doubleValue();
        if(!Double.isFinite(n))throw outside("nonfinite decorative position or attribute");
        return new DoubleTag(n);
    }

    private static final class Row {
        final Map<?,?> fields;
        final Map<String,Tag> out=new HashMap<>();
        final List<String> errors=new ArrayList<>();
        Row(Object input){fields=map(input);}
        void required(String key,Function<Object,Tag> decode){
            try{out.put(key,decode.apply(SavedNoticeItems.required(fields,key)));}
            catch(IllegalArgumentException bad){errors.add(bad.getMessage());}
        }
        void optional(String key,Function<Object,Tag> decode,Tag defaults){
            if(!fields.containsKey(key))return;
            try{
                Tag value=decode.apply(fields.get(key));
                if(!value.equals(defaults))out.put(key,value);
            }catch(IllegalArgumentException bad){errors.add(bad.getMessage());}
        }
        CompoundTag result(){
            if(!errors.isEmpty())throw invalid(String.join("; ",errors.reversed()));
            return new CompoundTag(out);
        }
    }
}
