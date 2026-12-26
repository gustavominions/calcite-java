package calcite.runtime;

import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.StockItemTuning;
import calcite.world.StockItemData;
import calcite.world.VanillaWorldRegistries;
import java.util.Map;

/** Pinned stock copper trapdoor transformations (CAL-434), dry ordinary owner only. */
final class LiveCopperTrapdoorTransforms {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final int HONEYCOMB=StockItemData.id("minecraft:honeycomb");
    record Plan(int state,boolean wax,int event,String sound){}
    private LiveCopperTrapdoorTransforms(){}
    static boolean handles(int state){int type=R.blockType(state);return type>=1198&&type<=1205;}
    static Plan plan(int state,Stack held){
        if(held==null||held.count()<=0)return null;
        int type=R.blockType(state);
        if(type<1198||type>1205)return null;
        var encoded=R.blockStates().encode(state);
        var props=encoded instanceof CompoundTag named?(CompoundTag)named.children().get("properties"):
                new CompoundTag(Map.of("facing",new StringTag("north"),"half",new StringTag("bottom"),
                        "open",new StringTag("false"),"powered",new StringTag("false"),"waterlogged",new StringTag("false")));
        if(!new StringTag("false").equals(props.children().get("waterlogged")))return null;
        // Native HoneycombItem.getWaxed preserves all state properties. Stock
        // wet transform shape scheduling is deliberately left to a later slice.
        int to,event;boolean wax;String sound;
        if(held.item()==HONEYCOMB){
            if(type>=1202)return null;
            to=type+4;wax=true;event=3003;sound="minecraft:item.honeycomb.wax_on";
        }else{
            // Pinned axe.json has deterministic copy_properties rules.
            // Do not approximate inline/modified transformers, enchanted
            // durability RNG or tool-break side effects with this ordinary path.
            if(held.count()!=1||!StockItemData.name(held.item()).endsWith("_axe")||
                    held.patch().stream().anyMatch(p->p.component()!=Component.DAMAGE)||
                    !(ITEMS.effective(held,Component.BLOCK_TRANSFORMER) instanceof StockItemTuning.Transformer transformer)||
                    !transformer.name().equals("minecraft:axe")||
                    !(ITEMS.effective(held,Component.MAX_DAMAGE) instanceof NumberValue max))return null;
            if(!(ITEMS.effective(held,Component.DAMAGE) instanceof NumberValue value)||
                    held.patch().stream().anyMatch(p->p.value()==null))return null;
            int damage=value.value();
            if(damage<0||damage>=max.value()-1||type==1198)return null;
            wax=false;
            if(type>=1202){to=type-4;event=3004;sound="minecraft:item.axe.wax_off";}
            else {to=type-1;event=3005;sound="minecraft:item.axe.scrape";}
        }
        int next=R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag(R.blockName(to)),"properties",props)));
        return new Plan(next,wax,event,sound);
    }
}
