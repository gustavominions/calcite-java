package calcite.pack;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntArrayTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static calcite.pack.OrdinaryRegistryCodec.identifier;
import static calcite.pack.OrdinaryRegistryCodec.number;
import static calcite.pack.OrdinaryRegistryCodec.show;
import static calcite.pack.OrdinaryRegistryCodec.string;
import static calcite.pack.SavedNoticeItems.*;

final class SavedNoticeProfile {
    private static final Set<String> FIELDS=Set.of("id","name","properties","texture","model","cape","elytra");

    private SavedNoticeProfile(){}

    static Tag profile(Object value){
        if(!(value instanceof Map<?,?> row)){
            try{return new CompoundTag(Map.of("name",name(value)));}
            catch(IllegalArgumentException bad){throw either("Not a JSON object: "+show(value),bad.getMessage());}
        }
        if(!FIELDS.containsAll(row.keySet()))throw outside("unknown decorative profile field");
        var out=new HashMap<String,Tag>();
        var errors=new LinkedHashMap<String,String>();
        read(row,out,errors,"id",SavedNoticeProfile::uuid);
        read(row,out,errors,"name",SavedNoticeProfile::name);
        read(row,out,errors,"properties",SavedNoticeProfile::properties);
        var appearance=new LinkedHashMap<String,String>();
        for(String field:List.of("texture","cape","elytra"))
            read(row,out,appearance,field,v->new StringTag(identifier(string(v))));
        read(row,out,appearance,"model",value0->{
            String model=string(value0);
            if(!model.equals("slim")&&!model.equals("wide"))throw invalid("Unknown element name: "+model);
            return new StringTag(model);
        });
        if(!errors.isEmpty()||!appearance.isEmpty()){
            var full=new ArrayList<String>();
            var partial=new ArrayList<String>();
            for(String field:List.of("id","name","properties")){
                if(errors.containsKey(field))full.add(errors.get(field));
                else if(!row.containsKey(field)&&!field.equals("properties"))full.add("No key "+field+" in MapLike["+show(row)+"]");
            }
            for(String field:List.of("name","id","properties"))
                if(errors.containsKey(field))partial.add(errors.get(field));
            var joined=new ArrayList<String>();
            joined.addAll(new ArrayList<>(appearance.values()).reversed());
            joined.addAll(partial.reversed());
            if(!errors.isEmpty())joined.addAll(full.reversed());
            throw either(String.join("; ",joined),"Not a string: "+show(value));
        }
        return new CompoundTag(out);
    }

    private static Tag name(Object value){
        String s=sized(value,16);
        if(s.chars().anyMatch(c->c<=32||c>=127))throw invalid("Player name contained disallowed characters: '"+s+"'");
        return new StringTag(s);
    }

    private static String sized(Object value,int max){
        String s=string(value);
        if(s.length()>max)throw invalid("String \""+s+"\" is too long: "+s.length()+", expected range [0-"+max+"]");
        return s;
    }

    private static Tag uuid(Object raw){
        int[] words=new int[4];
        if(raw instanceof List<?> values&&values.size()==4){
            for(int i=0;i<4;i++)words[i]=number(values.get(i)).intValue();
        }else if(raw instanceof String text){
            if(!text.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"))
                throw outside("noncanonical display profile identifier");
            var uuid=UUID.fromString(text);
            words[0]=(int)(uuid.getMostSignificantBits()>>>32);
            words[1]=(int)uuid.getMostSignificantBits();
            words[2]=(int)(uuid.getLeastSignificantBits()>>>32);
            words[3]=(int)uuid.getLeastSignificantBits();
        }else throw outside("noncanonical display profile identifier");
        return new IntArrayTag(words);
    }

    private static Tag properties(Object raw){
        var grouped=new LinkedHashMap<String,List<Tag>>();
        var errors=new ArrayList<String>();
        if(raw instanceof Map<?,?> rows){
            var missed=new LinkedHashMap<String,Object>();
            for(var entry:rows.entrySet()){
                String name=(String)entry.getKey();
                try{
                    var values=list(entry.getValue());
                    var group=grouped.computeIfAbsent(name,k->new ArrayList<>());
                    for(Object v:values)group.add(property(name,string(v),null));
                }catch(IllegalArgumentException bad){errors.add(bad.getMessage());missed.put(name,entry.getValue());}
            }
            if(grouped.size()>16)throw either("Cannot have more than 16 properties, but was "+grouped.size(),
                    "Not a json array: "+show(raw));
            if(!errors.isEmpty())throw invalid(String.join("; ",errors.reversed())+" missed input: "+show(missed));
        }else if(raw instanceof List<?> rows){
            for(Object entry:rows){
                try{
                    var row=map(entry);
                    if(!Set.of("name","value","signature").containsAll(row.keySet()))throw outside("nonpassive profile properties");
                    String name=sized(required(row,"name"),64);
                    String value=sized(required(row,"value"),32767);
                    String signature=row.containsKey("signature")?sized(row.get("signature"),1024):null;
                    grouped.computeIfAbsent(name,k->new ArrayList<>()).add(property(name,value,signature));
                }catch(IllegalArgumentException bad){errors.add(bad.getMessage());}
            }
            if(rows.size()>16)throw invalid("List is too long: "+rows.size()+", expected range [0-16]");
            if(!errors.isEmpty())throw invalid(String.join("; ",errors.reversed()));
        }else throw either("Not a JSON object: "+show(raw),"Not a json array: "+show(raw));
        var out=grouped.values().stream().flatMap(List::stream).toList();
        return out.isEmpty()?null:new ListTag(10,out);
    }

    private static Tag property(String name,String value,String signature){
        var out=new HashMap<String,Tag>();
        out.put("name",new StringTag(name));
        out.put("value",new StringTag(value));
        if(signature!=null)out.put("signature",new StringTag(signature));
        return new CompoundTag(out);
    }

    private static List<?> list(Object value){
        if(value instanceof List<?> rows)return rows;
        throw invalid("Not a json array: "+show(value));
    }

    private static void read(Map<?,?> raw,Map<String,Tag> out,Map<String,String> errors,String field,
            java.util.function.Function<Object,Tag> decode){
        if(raw.containsKey(field)){
            try{
                Tag tag=decode.apply(raw.get(field));
                if(tag!=null)out.put(field,tag);
            }catch(IllegalArgumentException bad){errors.put(field,bad.getMessage());}
        }
    }

    private static IllegalArgumentException either(String a,String b){
        return invalid("Failed to parse either. First: "+a+"; Second: "+b);
    }
}
