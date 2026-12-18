package calcite.world;

// Saved book codecs from pinned MIT Calcite registry/components.calx.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.command.BlockSavedText;
import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import static calcite.world.BlockEntitySaveOracle.*;
import static calcite.world.BlockSavedItems.*;

final class BlockSavedMedia {
    private BlockSavedMedia() {}

    static int pageCount(CompoundTag book) {
        if(book.children().get("components") instanceof CompoundTag map) {
            for(String type:List.of("minecraft:written_book_content","minecraft:writable_book_content")) {
                if(map.children().get(type) instanceof CompoundTag body)
                    return body.children().get("pages") instanceof ListTag pages ? pages.elements().size() : 0;
            }
        }
        return 0;
    }

    static Decoded book(Tag value,boolean written) {
        if(!(value instanceof CompoundTag body)) return new Decoded(null,notMap(value));
        var out=new LinkedHashMap<String,Tag>();
        var errors=new ArrayList<String>();
        var fields=body.children();
        if(written) {
            put(out,errors,"title",fields.containsKey("title") ? filterable(fields.get("title"),BlockSavedMedia::title)
                    : new Decoded(null,missing(body,"title")));
            put(out,errors,"author",fields.containsKey("author") ? limited(fields.get("author"),Integer.MAX_VALUE)
                    : new Decoded(null,missing(body,"author")));
            if(fields.containsKey("generation")) {
                Number n=number(fields.get("generation"));
                if(n==null) errors.add("Not a number");
                else if(n.intValue()<0 || n.intValue()>3)
                    errors.add("Value must be within range [0;3]: "+n.intValue());
                else if(n.intValue()!=0) out.put("generation",new IntTag(n.intValue()));
            }
        }
        if(fields.containsKey("pages")) {
            Tag pages=fields.get("pages");
            List<Tag> supplied=elements(pages);
            if(supplied==null) errors.add("Not a list: "+print(pages));
            else {
                var kept=new ArrayList<Tag>();
                var failures=new ArrayList<String>();
                for(Tag page:supplied) {
                    if(!written && kept.size()==100) break;
                    var read=filterable(BlockSavedText.unwrap(page),written?BlockSavedMedia::writtenPage:BlockSavedMedia::writablePage);
                    if(read.value()!=null) kept.add(read.value());
                    if(read.error()!=null) failures.add(read.error());
                }
                if(!written && supplied.size()>100)
                    errors.add("List is too long: "+supplied.size()+", expected range [0-100]");
                else if(!failures.isEmpty()) errors.add(join(failures));
                if(!kept.isEmpty()) out.put("pages",new ListTag(10,kept));
            }
        }
        if(written && fields.containsKey("resolved")) {
            Number v=number(fields.get("resolved"));
            if(v==null) errors.add("Not a number");
            else if(v.doubleValue()!=0) out.put("resolved",flag(true));
        }
        return new Decoded(!written || out.containsKey("title") && out.containsKey("author")
                ? new CompoundTag(out):null,join(errors));
    }

    private static Decoded filterable(Tag value,Function<Tag,Decoded> codec) {
        String recordError;
        if(value instanceof CompoundTag map) {
            var fields=map.children();
            var raw=fields.containsKey("raw")?codec.apply(fields.get("raw")):new Decoded(null,missing(map,"raw"));
            var filtered=fields.containsKey("filtered")?codec.apply(fields.get("filtered")):new Decoded(null,null);
            if(raw.value()!=null) {
                var newFields=new LinkedHashMap<String,Tag>();
                newFields.put("raw",raw.value());
                if(filtered.value()!=null) newFields.put("filtered",filtered.value());
                var errors=new ArrayList<String>();
                if(raw.error()!=null) errors.add(raw.error());
                if(filtered.error()!=null) errors.add(filtered.error());
                return new Decoded(new CompoundTag(newFields),join(errors));
            }
            recordError=filtered.error()==null?raw.error():filtered.error()+"; "+raw.error();
        } else recordError=notMap(value);
        var bare=codec.apply(value);
        if(bare.value()!=null) return new Decoded(new CompoundTag(Map.of("raw",bare.value())),bare.error());
        return new Decoded(null,either(recordError,bare.error()));
    }

    private static Decoded title(Tag raw) { return limited(raw,32); }
    private static Decoded writablePage(Tag raw) { return limited(raw,1024); }
    private static Decoded writtenPage(Tag raw) {
        // Below this conservative detached budget the corresponding flat JSON fits the 32,767
        // UTF-16-unit source limit. Do not make up a diagnostic for a larger text serialization.
        if(print(raw).length()>4000) throw new UnsupportedOperationException("large saved written page boundary");
        var text=BlockSavedText.read(raw);
        return new Decoded(text.tag(),text.error());
    }

    private static Decoded limited(Tag raw,int max) {
        if(!(raw instanceof StringTag text)) return new Decoded(null,"Not a string");
        if(text.value().length()>max)
            return new Decoded(null,"String \""+text.value()+"\" is too long: "+text.value().length()+", expected range [0-"+max+"]");
        return new Decoded(raw,null);
    }
}
