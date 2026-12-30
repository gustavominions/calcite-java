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

/** Pinned CAL-434 native stock honeycomb_on and authored axe scrape/dewax
 * for the ordinary dry single-block and intact door families. */
final class StockCopperTools {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final String[] FAMILY={"copper_block","cut_copper","chiseled_copper","cut_copper_slab","cut_copper_stairs",
            "copper_trapdoor","copper_bars","copper_grate","copper_bulb","copper_lantern","lightning_rod","copper_chain","copper_door"};
    private static final String[] STAGE={"","exposed_","weathered_","oxidized_"};
    private static final Set<Integer> AXES=java.util.stream.Stream.of("wooden","stone","copper","iron","golden","diamond","netherite")
            .map(n->StockItemData.id("minecraft:"+n+"_axe")).collect(java.util.stream.Collectors.toUnmodifiableSet());
    private static final int HONEY=StockItemData.id("minecraft:honeycomb");
    private static final int[] AXE=new int[R.blockStates().size()],WAX=new int[AXE.length];
    private static final byte[] FAMILIES=new byte[AXE.length];
    private static final boolean[] WAXED=new boolean[AXE.length];
    record Plan(int state,boolean wax,int event,String sound,boolean shape){}
    static {
        Arrays.fill(AXE,-1);Arrays.fill(WAX,-1);Arrays.fill(FAMILIES,(byte)-1);
        var family=new int[R.blockTypeCount()];Arrays.fill(family,-1);var age=new int[family.length];var waxed=new boolean[family.length];
        for(int f=0;f<FAMILY.length;f++)for(int a=0;a<4;a++)for(boolean w:new boolean[]{false,true}){
            int block=R.blockTypeId(name(f,a,w));if(block<0||family[block]>=0)throw new IllegalStateException("missing stock copper family "+name(f,a,w));
            family[block]=f;age[block]=a;waxed[block]=w;
        }
        for(int s=0;s<AXE.length;s++){
            int block=R.blockType(s),f=family[block];if(f<0)continue;
            int a=age[block];boolean w=waxed[block];FAMILIES[s]=(byte)f;WAXED[s]=w;
            if(!w)WAX[s]=copy(s,name(f,a,true));
            if(w||a>0)AXE[s]=copy(s,name(f,w?a:a-1,false));
        }
    }
    private static String name(int f,int a,boolean wax){return "minecraft:"+(wax?"waxed_":"")+STAGE[a]+(a>0&&f==0?"copper":FAMILY[f]);}
    private static int copy(int s,String to){
        var from=R.blockStates().encode(s);var id=new StringTag(to);
        int next=R.blockStates().decode(from instanceof CompoundTag c?new CompoundTag(Map.of("id",id,"properties",c.children().get("properties"))):id);
        String before=R.commandText(s),oldName=R.blockName(R.blockType(s));
        if(!R.commandText(next).equals(to+before.substring(oldName.length())))throw new IllegalStateException("changed copper properties: "+before);
        return next;
    }
    static boolean handles(int s){return s>=0&&s<FAMILIES.length&&FAMILIES[s]>=0;}
    static boolean door(int s){return handles(s)&&FAMILIES[s]==12;}
    static boolean bar(int s){return handles(s)&&FAMILIES[s]==6;}
    static boolean bulb(int s){return handles(s)&&FAMILIES[s]==8;}
    static boolean lantern(int s){return handles(s)&&FAMILIES[s]==9;}
    static boolean candidate(Stack stack){return stack!=null&&(stack.item()==HONEY||AXES.contains(stack.item()));}
    static Plan projection(int before,boolean honey){
        if(!handles(before))return null;
        int next=honey?WAX[before]:AXE[before];if(next<0)return null;
        return honey?new Plan(next,true,3003,"minecraft:item.honeycomb.wax_on",false):
                new Plan(next,false,WAXED[before]?3004:3005,WAXED[before]?"minecraft:item.axe.wax_off":"minecraft:item.axe.scrape",!door(before));
    }
    static Plan plan(int before,Stack tool,Hand hand,Stack offhand,boolean shift,Mode mode){
        if(!candidate(tool)||(mode!=Mode.SURVIVAL&&mode!=Mode.CREATIVE)||!handles(before)||R.commandText(before).contains("waterlogged=true"))return null;
        boolean honey=tool.item()==HONEY;
        if(honey){
            // Native dedicated HoneycombItem.useOn does not test the main
            // hand blocking intent, unlike generic axe transform_on.
            if(tool.count()<1||tool.count()>64||!tool.patch().isEmpty())return null;
        }else{
            if(tool.count()!=1||tool.patch().stream().anyMatch(c->c.component()!=Component.DAMAGE||c.value()==null)||
                    !(ITEMS.effective(tool,Component.BLOCK_TRANSFORMER) instanceof StockItemTuning.Transformer t)||!t.name().equals("minecraft:axe")||
                    !(ITEMS.effective(tool,Component.MAX_DAMAGE) instanceof NumberValue max)||
                    !(ITEMS.effective(tool,Component.DAMAGE) instanceof NumberValue dmg)||dmg.value()<0||dmg.value()>=max.value()||
                    mode==Mode.SURVIVAL&&dmg.value()>=max.value()-1)return null;
            if(hand==Hand.MAIN&&!shift&&offhand!=null&&ITEMS.effective(offhand,Component.BLOCKS_ATTACKS)!=null)return null;
        }
        return projection(before,honey);
    }
    /** Shape recomputation can only alter shape/pane connectivity, never
     * other type or properties. Same family and exact stage/wax transition. */
    static boolean valid(int before,int after){
        if(!handles(before)||!handles(after))return false;
        for(boolean honey:new boolean[]{false,true}){
            var p=projection(before,honey);if(p==null)continue;
            if(p.state==after)return true;
            if(!p.shape||R.blockType(p.state)!=R.blockType(after))continue;
            if(LiveStairShape.handles(p.state)&&without(p.state,"shape").equals(without(after,"shape")))return true;
            if(bar(p.state)&&without(p.state,"north","south","east","west").equals(without(after,"north","south","east","west")))return true;
        }
        return false;
    }
    private static Map<String,Tag> without(int state,String... ignored){
        var props=new HashMap<String,Tag>();
        // Default states may encode as a name; use the complete command text
        // to distinguish untouched properties even at that default.
        String text=R.commandText(state);int start=text.indexOf('[');
        if(start>=0)for(String row:text.substring(start+1,text.length()-1).split(",")){
            int at=row.indexOf('=');props.put(row.substring(0,at),new StringTag(row.substring(at+1)));
        }
        for(String key:ignored)props.remove(key);return props;
    }
    private StockCopperTools(){}
}
