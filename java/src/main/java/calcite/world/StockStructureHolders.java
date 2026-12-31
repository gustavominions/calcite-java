package calcite.world;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Native wanted_structures/structure_tag over one authenticated stock
 * registry snapshot. It resolves identities only; it cannot search starts,
 * load chunks, install a registry or grant any placement authority. */
final class StockStructureHolders {
    sealed interface Wanted permits One,Many,Tag {}
    record One(String name) implements Wanted {}
    record Many(List<String> names) implements Wanted {
        Many{names=List.copyOf(names);}
    }
    record Tag(String name) implements Wanted {}
    record Resolved(Optional<List<String>> names,Optional<String> problem) {
        Resolved{names=names.map(List::copyOf);}
    }
    private static final Resolved ABSENT=new Resolved(Optional.empty(),Optional.empty());
    private final Set<String> structures;
    private final Map<String,List<Object>> tags;
    // Only StructureAssets' verified stock archive constructs the runtime
    // owner; private source witnesses can supply detached parser controls.
    StockStructureHolders(Set<String> structures,Map<String,List<Object>> tags){
        this.structures=Set.copyOf(structures);this.tags=Map.copyOf(tags);
    }
    Set<String> tagNames(){return tags.keySet();}
    Resolved resolve(Wanted wanted){
        if(wanted instanceof Tag t){
            try{
                var out=new LinkedHashSet<String>();
                into(identifier(t.name),out,new ArrayList<>());
                return success(List.copyOf(out));
            }catch(IllegalArgumentException error){return new Resolved(Optional.empty(),Optional.of(error.getMessage()));}
        }
        if(wanted instanceof One one){
            try{String name=identifier(one.name);return structures.contains(name)?success(List.of(name)):ABSENT;}
            catch(IllegalArgumentException invalid){return ABSENT;}
        }
        if(wanted instanceof Many many){
            var out=new ArrayList<String>();
            for(String raw:many.names){
                try{String name=identifier(raw);if(structures.contains(name))out.add(name);}
                catch(IllegalArgumentException invalid){/* native direct list skips invalid identities */}
            }
            return success(out);
        }
        return ABSENT;
    }
    private static Resolved success(List<String> out){return new Resolved(Optional.of(out),Optional.empty());}
    private record Row(String name,boolean required){}
    private void into(String name,LinkedHashSet<String> out,List<String> visiting){
        if(visiting.contains(name))throw new IllegalArgumentException("Tag "+name+" is part of a cycle");
        visiting.add(name);
        var layers=tags.get(name);
        if(layers==null||layers.isEmpty())throw new IllegalArgumentException("Missing tag "+name+" in minecraft:worldgen/structure");
        int colon=name.indexOf(':');
        String path="data/"+name.substring(0,colon)+"/tags/worldgen/structure/"+name.substring(colon+1)+".json";
        var raw=new ArrayList<Row>();
        for(Object layer:layers){
            if(!(layer instanceof Map<?,?> map))throw new IllegalArgumentException(path+" isn't an object");
            if(Boolean.TRUE.equals(map.get("replace")))raw.clear();
            if(!map.containsKey("values"))throw new IllegalArgumentException("No key values in "+path);
            Object value=map.get("values");
            if(!(value instanceof List<?> entries))throw new IllegalArgumentException("Not a list: "+nativeJson(value));
            for(Object entry:entries){
                String named=entry instanceof String s?s:null;boolean required=true;
                if(entry instanceof Map<?,?> item){
                    if(item.get("id") instanceof String s)named=s;
                    if(item.get("required") instanceof Boolean b)required=b;
                }
                if(named==null)throw new IllegalArgumentException("Not a tag entry: "+nativeJson(entry));
                raw.add(new Row(named,required));
            }
        }
        for(var row:raw){
            if(row.name.startsWith("#")){
                // Invalid identifier fails before the optional nested call.
                String nested=identifier(row.name.substring(1));
                try{into(nested,out,visiting);}
                catch(IllegalArgumentException error){if(row.required)throw error;}
                // Native retains any rows already emitted by an optional
                // failed nested expansion, and only pops on successful return.
            }else{
                String full=identifier(row.name);
                if(structures.contains(full))out.add(full);
                else if(row.required)throw new IllegalArgumentException("Missing element "+full+" in tag "+name);
            }
        }
        visiting.removeLast();
    }
    // Native json.tree diagnostic scalars retain their enum case and
    // exact numeric lexeme. Verified production documents have only valid
    // holder entries; malformed non-stock inputs are not exposed here.
    private static String nativeJson(Object value){
        if(value==null)return "Null";
        if(value instanceof calcite.data.JsonReader.NumberToken n)return "Number("+n.text()+")";
        if(value instanceof Boolean b)return "Bool("+b+")";
        if(value instanceof String s)return "Str("+s+")";
        if(value instanceof List<?> list)return "Array("+list.stream().map(StockStructureHolders::nativeJson).toList()+")";
        return String.valueOf(value);
    }
    private static String identifier(String text){
        int colon=text.indexOf(':');
        String ns=colon<=0?"minecraft":text.substring(0,colon),path=colon<0?text:text.substring(colon+1);
        String prefix="Not a valid resource location: "+text+" ";
        if(ns.equals("..")||!allowed(ns,false))
            throw new IllegalArgumentException(prefix+escape("Non [a-z0-9_.-] character in namespace of identifier: "+ns+":"+path));
        if(!allowed(path,true))
            throw new IllegalArgumentException(prefix+escape("Non [a-z0-9/._-] character in path of location: "+ns+":"+path));
        return ns+":"+path;
    }
    private static boolean allowed(String s,boolean path){
        for(int i=0;i<s.length();i++){
            char c=s.charAt(i);
            if(c=='_'||c=='-'||c=='.'||c>='a'&&c<='z'||c>='0'&&c<='9'||path&&c=='/')continue;
            return false;
        }
        return true;
    }
    private static String escape(String s){
        var out=new StringBuilder();
        for(int i=0;i<s.length();i++){
            char c=s.charAt(i);
            switch(c){
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\n' -> out.append("\\n");
                case '\t' -> out.append("\\t");
                case '\f' -> out.append("\\f");
                case '\r' -> out.append("\\r");
                default -> {if(c<32||c>127)out.append(String.format(java.util.Locale.ROOT,"\\u%04X",(int)c));else out.append(c);}
            }
        }
        return out.toString();
    }
}
