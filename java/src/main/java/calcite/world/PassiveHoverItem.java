package calcite.world;

import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** The detached tooltip can borrow stock item codecs only for explicitly passive fields. */
public final class PassiveHoverItem {
    private static final Set<String> TEMPLATE=Set.of("id","count","components");
    private static final Set<String> TOOLTIP=Set.of("hide_tooltip","split_lines","hidden_components");

    private PassiveHoverItem(){}

    public static CompoundTag project(String id,int count,CompoundTag patch) {
        requirePassive(patch,0,new int[1]);
        var input=Map.of("id",new StringTag(id),"count",new IntTag(count),"components",patch);
        var read=StockItemData.fromOracleFields(input,true);
        if(read.status()!=StockItemData.Read.DecodedStatus.OK||read.stack()==null)throw outside();
        var saved=new HashMap<String,Tag>();
        for(var change:read.stack().patch()){
            if(change.value()==null)throw outside();
            saved.put(change.component().key(),StockItemData.savedComponent(change.value()));
        }
        return new CompoundTag(saved);
    }

    private static void requirePassive(CompoundTag patch,int depth,int[] nodes){
        if(depth>ScalarItemStacks.BUNDLE_DEPTH||++nodes[0]>ScalarItemStacks.STOCK_TREE_NODES)throw outside();
        for(var entry:patch.children().entrySet()){
            String id=entry.getKey();
            if(id.indexOf(':')<0)id="minecraft:"+id;
            Tag value=entry.getValue();
            switch(id){
                case "minecraft:custom_name" -> {
                    // A plain display label only, never click metadata, profiles or contextual text.
                    if(!(value instanceof StringTag))throw outside();
                }
                case "minecraft:enchantment_glint_override" -> {if(!flag(value))throw outside();}
                case "minecraft:enchantments","minecraft:stored_enchantments" -> {
                    if(!(value instanceof CompoundTag levels)||levels.children().values().stream().anyMatch(v->!integer(v)))
                        throw outside();
                }
                case "minecraft:tooltip_display" -> {
                    if(!(value instanceof CompoundTag tooltip)||!TOOLTIP.containsAll(tooltip.children().keySet()))
                        throw outside();
                    for(var field:tooltip.children().entrySet()){
                        if(field.getKey().equals("hidden_components")){
                            if(!(field.getValue() instanceof ListTag ids)||ids.elements().stream().anyMatch(v->!(v instanceof StringTag)))
                                throw outside();
                        }else if(!flag(field.getValue()))throw outside();
                    }
                }
                case "minecraft:bundle_contents" -> {
                    if(!(value instanceof ListTag items)||items.elements().size()>ScalarItemStacks.BUNDLE_ENTRIES)throw outside();
                    for(var child:items.elements()){
                        if(!(child instanceof CompoundTag item)||!TEMPLATE.containsAll(item.children().keySet())
                                ||!(item.children().get("id") instanceof StringTag)
                                ||item.children().containsKey("count")&&!integer(item.children().get("count")))throw outside();
                        if(item.children().containsKey("components")){
                            if(!(item.children().get("components") instanceof CompoundTag nested))throw outside();
                            requirePassive(nested,depth+1,nodes);
                        }
                    }
                }
                default -> throw outside();
            }
        }
    }

    private static boolean flag(Tag tag){return tag instanceof ByteTag b&&(b.value()==0||b.value()==1);}
    private static boolean integer(Tag tag){return tag instanceof ByteTag||tag instanceof ShortTag||tag instanceof IntTag||tag instanceof LongTag;}
    private static UnsupportedOperationException outside(){return new UnsupportedOperationException("outside the passive hover item patch");}
}
