package calcite.pack;

import calcite.command.BlockSavedText;
import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static calcite.pack.OrdinaryRegistryCodec.savedLabel;
import static calcite.pack.OrdinaryRegistryCodec.show;
import static calcite.pack.OrdinaryRegistryCodec.string;
import static calcite.pack.SavedNoticeItems.*;

final class SavedNoticeText {
    private static final Set<String> DYES=Set.of("black","red","green","brown","blue","purple","cyan","light_gray",
            "gray","pink","lime","yellow","light_blue","magenta","orange","white");

    private SavedNoticeText(){}

    static Tag book(Object value,boolean written){
        var row=map(value);
        var out=new HashMap<String,Tag>();
        var errors=new ArrayList<String>();
        if(written){
            read(out,errors,"title",()->filterable(required(row,"title"),v->sized(v,32)));
            read(out,errors,"author",()->new StringTag(string(required(row,"author"))));
            if(row.containsKey("generation"))read(out,errors,"generation",()->{
                var n=SavedDimensions.boundedInt(row.get("generation"),0,3,"Value must be within range [0;3]: ");
                return n.value()==0?null:n;
            });
        }
        if(row.containsKey("pages"))read(out,errors,"pages",()->{
            var pages=list(row.get("pages"));
            var read=new ArrayList<Tag>();
            var failures=new ArrayList<String>();
            for(Object page:pages){
                try{read.add(filterable(page,written?SavedNoticeText::pageText:v->sized(v,1024)));}
                catch(IllegalArgumentException bad){failures.add(bad.getMessage());}
            }
            if(!written&&pages.size()>100)throw invalid("List is too long: "+pages.size()+", expected range [0-100]");
            if(!failures.isEmpty())throw invalid(String.join("; ",failures.reversed()));
            return read.isEmpty()?null:new ListTag(10,read);
        });
        if(written&&row.containsKey("resolved"))read(out,errors,"resolved",()->{
            var resolved=SavedDimensions.flag(row.get("resolved"));
            return resolved.value()==0?null:resolved;
        });
        return finish(out,errors);
    }

    private static Tag sized(Object value,int max){
        String text=string(value);
        if(text.length()>max)throw invalid("String \""+text+"\" is too long: "+text.length()+", expected range [0-"+max+"]");
        return new StringTag(text);
    }

    private static Tag pageText(Object value){
        Tag saved=savedLabel(value);
        if(saved instanceof StringTag text){
            if(show(text.value()).length()>32767)throw invalid("Component was too large: greater than max size 32767");
        }else if(show(value).length()>32767)throw outside("long styled notice item book page");
        return saved;
    }

    private static Tag filterable(Object value,Function<Object,Tag> decode){
        if(value instanceof Map<?,?> row&&row.containsKey("raw")){
            var out=new HashMap<String,Tag>();
            out.put("raw",decode.apply(row.get("raw")));
            if(row.containsKey("filtered"))out.put("filtered",decode.apply(row.get("filtered")));
            return new CompoundTag(out);
        }
        try{return new CompoundTag(Map.of("raw",decode.apply(value)));}
        catch(IllegalArgumentException bad){
            throw invalid("Failed to parse either. First: "+(value instanceof Map<?,?> row
                    ? "No key raw in MapLike["+show(row)+"]":"Not a JSON object: "+show(value))+"; Second: "+bad.getMessage());
        }
    }

    static Tag sign(Object value){
        var row=map(value);
        var errors=new ArrayList<String>();
        var out=new HashMap<String,Tag>();
        read(out,errors,"messages",()->signLines(required(row,"messages")));
        if(row.containsKey("filtered_messages")){
            try{
                Tag filtered=signLines(row.get("filtered_messages"));
                if(!filtered.equals(out.get("messages")))out.put("filtered_messages",filtered);
            }catch(IllegalArgumentException ignored){}
        }
        if(row.containsKey("color"))read(out,errors,"color",()->{
            String color=string(row.get("color"));
            if(!DYES.contains(color))throw invalid("Unknown element name: "+color);
            return new StringTag(color);
        });
        else out.put("color",new StringTag("black"));
        read(out,errors,"has_glowing_text",()->row.containsKey("has_glowing_text")
                ?SavedDimensions.flag(row.get("has_glowing_text")):new ByteTag((byte)0));
        return finish(out,errors);
    }

    private static Tag signLines(Object value){
        var lines=list(value);
        if(lines.size()<4)throw invalid("List is too short: "+lines.size()+", expected range [4-4]");
        if(lines.size()>4)throw invalid("List is too long: "+lines.size()+", expected range [4-4]");
        var out=new ArrayList<Tag>();
        for(Object line:lines)out.add(savedLabel(line));
        return BlockSavedText.list(out);
    }

    private static List<?> list(Object value){
        if(value instanceof List<?> rows)return rows;
        throw invalid("Not a json array: "+show(value));
    }

    private static void read(Map<String,Tag> out,List<String> errors,String name,Supplier decode){
        try{
            Tag tag=decode.get();
            if(tag!=null)out.put(name,tag);
        }catch(IllegalArgumentException bad){errors.add(bad.getMessage());}
    }

    private static CompoundTag finish(Map<String,Tag> out,List<String> errors){
        if(!errors.isEmpty())throw invalid(String.join("; ",errors.reversed()));
        return new CompoundTag(out);
    }

    private interface Supplier {Tag get();}
}
