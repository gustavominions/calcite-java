package calcite.pack;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.Tag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.ListTag;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static calcite.pack.OrdinaryRegistryCodec.identifier;
import static calcite.pack.OrdinaryRegistryCodec.savedLabel;
import static calcite.pack.OrdinaryRegistryCodec.string;
import static calcite.pack.SavedNoticeItems.*;

/** Pack resource decoding only; actions, inputs and all dispatch are outside this codec. */
final class SavedNotices {
    private static final Set<String> NOTICE_KEYS=Set.of("type","title","external_title","can_close_with_escape","pause","body");

    private SavedNotices(){}

    static OrdinaryRegistryCodec.Decoded read(Map<?,?> fields,SavedDimensions.Bindings bindings)throws IOException{
        if(!NOTICE_KEYS.containsAll(fields.keySet()))throw outside("nonpassive or unsupported notice fields");
        try{
            if(!identifier(string(required(fields,"type"))).equals("minecraft:notice"))throw outside("nonpassive dialog type");
            var out=new HashMap<String,Tag>();
            out.put("title",savedLabel(required(fields,"title")));
            if(fields.containsKey("external_title"))out.put("external_title",savedLabel(fields.get("external_title")));
            flag(out,fields,"can_close_with_escape");
            flag(out,fields,"pause");
            if(fields.containsKey("body")){
                Object supplied=fields.get("body");
                if(supplied instanceof List<?> rows){
                    if(rows.size()>128)throw outside("passive notice body size");
                    var bodies=new ArrayList<Tag>();
                    var errors=new ArrayList<String>();
                    for(Object body:rows){
                        try{bodies.add(body(body,bindings));}
                        catch(IllegalArgumentException bad){errors.add(bad.getMessage());}
                    }
                    if(!errors.isEmpty())throw invalid(String.join("; ",errors.reversed()));
                    if(bodies.size()==1)out.put("body",bodies.getFirst());
                    else if(!bodies.isEmpty())out.put("body",new ListTag(10,bodies));
                }else out.put("body",body(supplied,bindings));
            }
            out.put("type",new StringTag("minecraft:notice"));
            return new OrdinaryRegistryCodec.Decoded(NbtCodec.writeNetwork(new CompoundTag(out)),null);
        }catch(IllegalArgumentException bad){return OrdinaryRegistryCodec.rejected(bad.getMessage());}
    }

    private static Tag body(Object supplied,SavedDimensions.Bindings bindings){
        var form=map(supplied);
        String kind=identifier(string(required(form,"type")));
        var out=new HashMap<String,Tag>();
        switch(kind){
            case "minecraft:plain_message" -> message(form,out);
            case "minecraft:item" -> {
                var errors=new ArrayList<String>();
                capture(errors,()->out.put("item",stack(required(form,"item"),bindings,0)));
                if(form.containsKey("description"))capture(errors,()->out.put("description",description(form.get("description"))));
                capture(errors,()->flag(out,form,"show_decorations"));
                capture(errors,()->flag(out,form,"show_tooltip"));
                capture(errors,()->size(out,form,"width",16,256));
                capture(errors,()->size(out,form,"height",16,256));
                if(!errors.isEmpty())throw invalid(String.join("; ",errors.reversed()));
            }
            default -> throw invalid("Unknown registry key in ResourceKey[minecraft:root / minecraft:dialog_body_type]: "+kind);
        }
        out.put("type",new StringTag(kind));
        return new CompoundTag(out);
    }

    private static Tag description(Object value){
        var out=new HashMap<String,Tag>();
        if(value instanceof Map<?,?> form&&form.containsKey("contents"))message(form,out);
        else out.put("contents",savedLabel(value));
        return new CompoundTag(out);
    }

    private static void message(Map<?,?> form,Map<String,Tag> out){
        out.put("contents",savedLabel(required(form,"contents")));
        size(out,form,"width",200,1024);
    }

    private static void flag(Map<String,Tag> out,Map<?,?> form,String name){
        if(form.containsKey(name)){
            var flag=SavedDimensions.flag(form.get(name));
            if(flag.value()==0)out.put(name,flag);
        }
    }

    private static void size(Map<String,Tag> out,Map<?,?> form,String name,int defaults,int max){
        if(form.containsKey(name)){
            var size=SavedDimensions.boundedInt(form.get(name),1,max,"Value must be within range [1;"+max+"]: ");
            if(size.value()!=defaults)out.put(name,size);
        }
    }

    private static void capture(List<String> errors,Runnable read){
        try{read.run();}catch(IllegalArgumentException bad){errors.add(bad.getMessage());}
    }
}
