package calcite.world;

import calcite.command.BlockSavedText;
import calcite.wire.NbtCodec.*;
import java.util.*;

/** Read-only stock content of the existing display own-data projection.
 * This does not construct a display, resolve text against a world, render,
 * send, mutate or save an entity. Unknown source bodies stay opaque. */
final class StockDisplayContent {
    private static final String M="minecraft:";
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final Set<String> BLOCK_FIELDS=Set.of("id","properties");
    private static final Set<String> ITEM_FIELDS=Set.of("id","count","components");
    private static final Set<String> STATIC_ITEM_PATCH=Set.of("damage","max_damage","repair_cost","max_stack_size",
            "rarity","waxed","unbreakable","enchantment_glint_override","custom_name","item_name","lore","dyed_color","custom_model_data");
    private static final Set<String> LITERAL_FIELDS=Set.of("type","text","extra","color","shadow_color",
            "bold","italic","underlined","strikethrough","obfuscated","font");
    private static final Set<String> FONTS=Set.of("minecraft:default","minecraft:uniform","minecraft:alt","minecraft:illageralt");
    private StockDisplayContent(){}

    static Optional<CompoundTag> read(StockDisplayPayload.Kind kind,Tag given){
        try{
            return switch(kind){
                case BLOCK -> stockBlock(given);
                case ITEM -> stockItem(given);
                case TEXT -> stockText(given);
            };
        }catch(IllegalArgumentException|UnsupportedOperationException invalid){
            return Optional.empty();
        }
    }

    private static String stockId(String name){
        String id=name.contains(":")?name:M+name;
        return id.startsWith(M)?id:null;
    }
    private static Optional<CompoundTag> stockBlock(Tag given){
        // Native block display's constructor default, with no given state.
        if(given==null)return Optional.of(new CompoundTag(Map.of("block_state",new StringTag(M+"air"))));
        Tag id=given;Tag props=null;
        if(given instanceof CompoundTag c){
            if(!BLOCK_FIELDS.containsAll(c.children().keySet()))return Optional.empty();
            id=c.children().get("id");props=c.children().get("properties");
        }
        if(!(id instanceof StringTag name))return Optional.empty();
        String key=stockId(name.value());if(key==null)return Optional.empty();
        var block=REG.definedBlock(key);if(block==null)return Optional.empty();
        if(props!=null){
            if(!(props instanceof CompoundTag supplied))return Optional.empty();
            // Accept only the known stock property view. Native reads its
            // exact property values/defaults; do not interpret foreign ones.
            for(var e:supplied.children().entrySet()){
                if(!(e.getValue() instanceof StringTag value))return Optional.empty();
                boolean found=false;
                for(var prop:block.props())if(prop.name().equals(e.getKey())){
                    found=prop.index(value.value())>=0;break;
                }
                if(!found)return Optional.empty();
            }
        }
        int state=REG.blockStates().decode(given);
        return Optional.of(new CompoundTag(Map.of("block_state",REG.blockStates().encode(state))));
    }
    private static Optional<CompoundTag> stockItem(Tag given){
        // Native absent item: no saved item field. Distinct from unknown.
        if(given==null)return Optional.of(new CompoundTag(Map.of()));
        if(!(given instanceof CompoundTag item)||!ITEM_FIELDS.containsAll(item.children().keySet())
                ||!(item.children().get("id") instanceof StringTag id)||stockId(id.value())==null)return Optional.empty();
        ListTag mixedLore=null;String mixedLoreKey=null;
        if(item.children().containsKey("components")){
            if(!(item.children().get("components") instanceof CompoundTag patch))return Optional.empty();
            var seen=new HashSet<String>();
            for(var e:patch.children().entrySet()){
                String raw=e.getKey();boolean removed=raw.startsWith("!");
                String key=stockId(removed?raw.substring(1):raw);
                if(key==null||!STATIC_ITEM_PATCH.contains(key.substring(M.length()))||!seen.add(key)
                        ||!staticItemShape(key.substring(M.length()),e.getValue(),removed))return Optional.empty();
                if(!removed&&(key.equals(M+"custom_name")||key.equals(M+"item_name"))&&!literal(e.getValue(),0))return Optional.empty();
                if(!removed&&key.equals(M+"lore")){
                    if(!(e.getValue() instanceof ListTag lore)||!allLiteral(lore,0))return Optional.empty();
                    var values=new ArrayList<Tag>();
                    for(Tag line:lore.elements()){
                        var decoded=BlockSavedText.read(BlockSavedText.unwrap(line));
                        if(decoded.error()!=null||decoded.tag()==null)return Optional.empty();
                        values.add(decoded.tag());
                    }
                    // Native text lists can encode heterogeneous canonical
                    // strings/compounds using anonymous wrappers. The older
                    // generic saved item list helper accepts only homogeneous
                    // results. Keep this missing exact subpath local to the
                    // passive display projection, not a live item decoder.
                    if(!values.isEmpty()&&values.stream().anyMatch(v->v.type()!=values.getFirst().type())){
                        mixedLore=BlockSavedText.list(values);mixedLoreKey=raw;
                    }
                }
            }
            if(mixedLore!=null){
                var rest=new LinkedHashMap<>(patch.children());rest.remove(mixedLoreKey);
                var body=new LinkedHashMap<>(item.children());
                if(rest.isEmpty())body.remove("components");else body.put("components",new CompoundTag(rest));
                item=new CompoundTag(body);
            }
        }
        // Native ItemStack.CODEC's persistent stack, only where our supported
        // stock input reads in full. No partial repair of an opaque item.
        var decoded=BlockSavedItems.stack(item);
        if(decoded.error()!=null||!(decoded.value() instanceof CompoundTag canonical))return Optional.empty();
        if(!(canonical.children().get("count") instanceof IntTag amount)||amount.value()<=0
                ||new StringTag(M+"air").equals(canonical.children().get("id")))return Optional.empty();
        if(mixedLore!=null){
            var fields=new LinkedHashMap<>(canonical.children());
            var components=new LinkedHashMap<String,Tag>();
            if(fields.get("components") instanceof CompoundTag existing)components.putAll(existing.children());
            components.put(M+"lore",mixedLore);
            fields.put("components",new CompoundTag(components));
            canonical=new CompoundTag(fields);
        }
        return Optional.of(new CompoundTag(Map.of("item",canonical)));
    }
    private static boolean staticItemShape(String key,Tag value,boolean removed){
        if(removed||key.equals("waxed")||key.equals("unbreakable"))
            return value instanceof CompoundTag c&&c.children().isEmpty();
        if(key.equals("custom_name")||key.equals("item_name")||key.equals("lore"))return true;
        if(key.equals("rarity"))return value instanceof StringTag;
        if(key.equals("custom_model_data")){
            if(!(value instanceof CompoundTag model)||!Set.of("floats","flags","strings","colors").containsAll(model.children().keySet()))return false;
            for(var e:model.children().entrySet()){
                var entries=ChunkSidecarNbt.elements(e.getValue());if(entries==null)return false;
                for(Tag t:entries)if(e.getKey().equals("strings")?!(t instanceof StringTag):ChunkSidecarNbt.number(t)==null)return false;
            }
            return true;
        }
        return ChunkSidecarNbt.number(value)!=null;
    }
    private static Optional<CompoundTag> stockText(Tag given){
        if(given==null)return Optional.of(new CompoundTag(Map.of("text",new StringTag(""))));
        // Do not enter the native prop_read name-resolution branch, including
        // nested selectors, NBT, score, click/hover or nonliteral contents.
        if(!literal(given,0))return Optional.empty();
        var read=BlockSavedText.read(given);
        if(read.error()!=null||read.tag()==null)return Optional.empty();
        return Optional.of(new CompoundTag(Map.of("text",read.tag())));
    }
    private static boolean allLiteral(ListTag list,int depth){
        for(Tag child:list.elements())if(!literal(BlockSavedText.unwrap(child),depth+1))return false;
        return true;
    }
    private static boolean literal(Tag t,int depth){
        if(depth>32)return false;
        if(t instanceof StringTag)return true;
        if(t instanceof ListTag list)return !list.elements().isEmpty()&&allLiteral(list,depth);
        if(!(t instanceof CompoundTag c)||!LITERAL_FIELDS.containsAll(c.children().keySet())
                ||!(c.children().get("text") instanceof StringTag))return false;
        var f=c.children();
        if(f.containsKey("type")&&!new StringTag("text").equals(f.get("type")))return false;
        if(f.containsKey("color")&&!(f.get("color") instanceof StringTag))return false;
        for(String flag:List.of("bold","italic","underlined","strikethrough","obfuscated"))
            if(f.containsKey(flag)&&ChunkSidecarNbt.number(f.get(flag))==null)return false;
        if(f.containsKey("shadow_color")&&ChunkSidecarNbt.number(f.get("shadow_color"))==null){
            if(!(f.get("shadow_color") instanceof ListTag color)||color.elements().size()!=4)return false;
            for(Tag channel:color.elements())if(ChunkSidecarNbt.number(BlockSavedText.unwrap(channel))==null)return false;
        }
        if(f.containsKey("font")){
            if(!(f.get("font") instanceof StringTag name))return false;
            String id=stockId(name.value());if(id==null||!FONTS.contains(id))return false;
        }
        return !f.containsKey("extra")||f.get("extra") instanceof ListTag extra&&allLiteral(extra,depth);
    }
}
