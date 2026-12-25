package calcite.runtime;

import calcite.command.BlockSavedText;
import calcite.wire.NbtCodec.*;
import calcite.world.CommandSnbtPrefix;
import java.util.Set;
import java.util.List;
import java.util.ArrayList;
import java.util.HashMap;

/** Static literal visual metadata only. Neither selector/score resolution nor
 * click/hover actions are installed through this team component route. */
final class StockTeamText {
    private static final Set<String> FIELDS=Set.of("text","type","color","bold","italic","underlined","strikethrough","obfuscated","extra");
    private StockTeamText(){}
    static Tag read(String input){
        var parsed=CommandSnbtPrefix.read(input,0).orElseThrow(()->new IllegalArgumentException("invalid team visual text"));
        if(parsed.translation()!=null||parsed.end()!=input.length())throw new IllegalArgumentException("invalid team visual text");
        return canonical(parsed.value());
    }
    static Tag canonical(Tag input){
        staticShape(input,0);
        try{
            var result=BlockSavedText.read(input);
            if(result.error()!=null||result.tag()==null)throw new IllegalArgumentException("invalid saved team visual text");
            // Saved codec canonicalizes plain literals, booleans and nested extras.
            staticShape(result.tag(),0);
            return nativeFieldOrder(result.tag());
        }catch(UnsupportedOperationException unported){throw new IllegalArgumentException("unsupported team visual text",unported);}
    }
    private static Tag nativeFieldOrder(Tag tag){
        if(tag instanceof StringTag)return tag;
        var component=(CompoundTag)tag;
        // Component.to_nbt inserts contents, siblings, and style in this
        // sequence into a default JavaHashMap. Use the same default table
        // and preserve collision order, not the intermediate parser's map.
        var fields=new HashMap<String,Tag>();
        for(String key:List.of("text","extra","color","bold","italic","underlined","strikethrough","obfuscated")){
            Tag value=component.children().get(key);if(value==null)continue;
            if(key.equals("extra")){
                var children=new ArrayList<Tag>();
                for(Tag child:((ListTag)value).elements())children.add(nativeFieldOrder(BlockSavedText.unwrap(child)));
                value=BlockSavedText.list(children);
            }
            fields.put(key,value);
        }
        return new CompoundTag(fields);
    }
    private static void staticShape(Tag tag,int depth){
        if(depth>64)throw new IllegalArgumentException("team visual text depth");
        if(tag instanceof StringTag)return;
        if(tag instanceof ListTag l){
            if(l.elements().isEmpty())throw new IllegalArgumentException("empty component list");
            for(Tag entry:l.elements())staticShape(BlockSavedText.unwrap(entry),depth+1);
            return;
        }
        if(!(tag instanceof CompoundTag c)||!FIELDS.containsAll(c.children().keySet())
                ||!(c.children().get("text") instanceof StringTag))
            throw new IllegalArgumentException("unsupported team visual component");
        if(c.children().containsKey("type")&&!new StringTag("text").equals(c.children().get("type")))
            throw new IllegalArgumentException("unsupported team component type");
        if(c.children().containsKey("extra")){
            if(!(c.children().get("extra") instanceof ListTag l))throw new IllegalArgumentException("invalid team visual extra");
            for(Tag entry:l.elements())staticShape(BlockSavedText.unwrap(entry),depth+1);
        }
    }
}
