package calcite.runtime;

import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.PlayerBlockUse.Hand;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockItemTuning;
import calcite.world.StockItemData;
import calcite.world.VanillaWorldRegistries;
import java.util.*;

/** Pinned first vanilla axe transformer: all 25 authored log/stem copy-properties rules. */
final class StockAxeStrip {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final String[] SOURCE={"oak_wood","oak_log","dark_oak_wood","dark_oak_log",
            "pale_oak_wood","pale_oak_log","poplar_wood","poplar_log","acacia_wood","acacia_log",
            "cherry_wood","cherry_log","birch_wood","birch_log","jungle_wood","jungle_log",
            "spruce_wood","spruce_log","warped_stem","warped_hyphae","crimson_stem","crimson_hyphae",
            "mangrove_wood","mangrove_log","bamboo_block"};
    private static final Set<Integer> AXES=Set.of("wooden_axe","stone_axe","copper_axe","iron_axe",
            "golden_axe","diamond_axe","netherite_axe").stream().map(n->StockItemData.id("minecraft:"+n))
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
    private static final int[] TARGET=new int[R.blockStates().size()];
    static {
        Arrays.fill(TARGET,-1);var names=new String[R.blockTypeCount()];
        for(String key:SOURCE){
            int type=R.blockTypeId("minecraft:"+key);
            if(type<0||names[type]!=null||R.blockTypeId("minecraft:stripped_"+key)<0)
                throw new IllegalStateException("missing named stock axe transform "+key);
            names[type]=key;
        }
        int mapped=0;
        for(int s=0;s<TARGET.length;s++){
            String key=names[R.blockType(s)];if(key==null)continue;
            // Native copy_properties only projects the pillar's axis into
            // the exact target default. Verify the complete property text.
            var raw=R.blockStates().encode(s);
            CompoundTag props;
            if(raw instanceof StringTag&&R.commandText(s).equals("minecraft:"+key+"[axis=y]"))
                props=new CompoundTag(Map.of("axis",new StringTag("y")));
            else if(raw instanceof CompoundTag row&&row.children().get("properties") instanceof CompoundTag actual&&
                    actual.children().size()==1&&actual.children().get("axis") instanceof StringTag)props=actual;
            else throw new IllegalStateException("stock axe axis changed: "+key);
            String id="minecraft:stripped_"+key;
            int next=R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag(id),"properties",props)));
            if(!R.commandText(next).equals(id+R.commandText(s).substring(("minecraft:"+key).length())))
                throw new IllegalStateException("stock axe projection changed: "+key);
            TARGET[s]=next;mapped++;
        }
        if(mapped!=75)throw new IllegalStateException("stock axe rule count changed");
    }
    static int target(int state){return state>=0&&state<TARGET.length?TARGET[state]:-1;}
    static boolean valid(int before,int after){return target(before)>=0&&target(before)==after;}
    static int plan(int state,Stack tool,Hand hand,Stack offhand,boolean shift,Mode mode){
        int after=target(state);
        if(after<0||tool==null||tool.count()!=1||!AXES.contains(tool.item())||
                (mode!=Mode.SURVIVAL&&mode!=Mode.CREATIVE)||
                tool.patch().stream().anyMatch(c->c.component()!=Component.DAMAGE||c.value()==null)||
                !(ITEMS.effective(tool,Component.BLOCK_TRANSFORMER) instanceof StockItemTuning.Transformer t)||
                !t.name().equals("minecraft:axe")||
                !(ITEMS.effective(tool,Component.MAX_DAMAGE) instanceof NumberValue max)||
                !(ITEMS.effective(tool,Component.DAMAGE) instanceof NumberValue damage)||
                damage.value()<0||damage.value()>=max.value())return -1;
        // Native playerHasBlockingItemUseIntent: a blocking offhand stops
        // main-hand transformers unless sneaking. The inverse hand is not checked.
        if(hand==Hand.MAIN&&!shift&&offhand!=null&&ITEMS.effective(offhand,Component.BLOCKS_ATTACKS)!=null)return -1;
        // The existing ordinary wear owner deliberately excludes a terminal
        // break (its distinct equipment event and deferred break continuation).
        if(mode==Mode.SURVIVAL&&damage.value()>=max.value()-1)return -1;
        return after;
    }
    private StockAxeStrip(){}
}
