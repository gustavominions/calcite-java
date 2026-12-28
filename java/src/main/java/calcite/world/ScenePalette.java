package calcite.world;

// Port of Calcite render/world.calx and render/colors.calx, unfiltered 3D palette (MIT).
import calcite.wire.NbtCodec.*;
import calcite.world.SavedMapRenderer.Look;
import static calcite.world.SavedMapRenderer.*;

final class ScenePalette {
    private static final String[] LEFT={"glass","glass_pane","nether_portal","redstone_torch","redstone_wall_torch","soul_torch",
            "soul_wall_torch","copper_torch","copper_wall_torch","torch","wall_torch","end_rod","redstone_wire","repeater",
            "comparator","rail","ladder","lever","tripwire_hook","stone_button","polished_blackstone_button","button",
            "oxidized_copper_bars","weathered_copper_bars","exposed_copper_bars","copper_bars","oxidized_copper_chain",
            "weathered_copper_chain","exposed_copper_chain","copper_chain","bars","chain","cake","flower_pot","test_instance_block",
            "wither_skeleton_skull","wither_skeleton_wall_skull","skull"};
    private static final int[] COLORS={0xD9EEF2,0xD9EEF2,0x8E3AD0,0xD8392B,0xD8392B,0x62D3DB,0x62D3DB,0x6BD98B,0x6BD98B,
            0xF4BE4F,0xF4BE4F,0xF1E9DD,0xB01E14,0xB6B1AD,0xB6B1AD,0x8D8478,0x9A7B4B,0x7C7E80,0x9A7B4B,
            0x7C7E80,0x3A373F,0x9A7B4B,0x1B7F87,0x3C908E,0x886B62,0xD67A2C,0x1B7F87,0x3C908E,0x886B62,
            0xD67A2C,0x9DA1A5,0x5A6070,0xF3E9DE,0x8C4B37,0x9B9C97,0x2B2B2B,0x2B2B2B,0xC6C4BC};
    private static final String[] DYES={"white","orange","magenta","light_blue","yellow","lime","pink","gray","light_gray","cyan","purple","blue","brown","green","red","black"};
    private static final int[] DYE_NUM={8,15,16,17,18,19,20,21,22,23,24,25,26,27,28,29};
    private static final String[] HEADS={"zombie","player","creeper","dragon","piglin"};
    private static final int[] HEAD_COLORS={0x4F7A3E,0x9A6B4F,0x5FB04F,0x1C1A20,0xE39A8B};
    private static final String[] THROUGH={"glass","glass_pane","ice","frosted_ice","slime_block","honey_block","nether_portal"};
    private ScenePalette(){}
    static Integer leftOut(String name){
        if(name.startsWith("potted_"))return leftOut("flower_pot");
        if(name.endsWith("_stained_glass_pane"))for(int i=0;i<DYES.length;i++)if(name.equals(DYES[i]+"_stained_glass_pane"))return SavedMapColors.BLOCKS[DYE_NUM[i]];
        if(name.endsWith("head"))for(int i=0;i<HEADS.length;i++)if(name.equals(HEADS[i]+"_head")||name.equals(HEADS[i]+"_wall_head"))return HEAD_COLORS[i];
        for(int i=0;i<LEFT.length;i++)if(name.equals(LEFT[i])||name.endsWith("_"+LEFT[i]))return COLORS[i];
        return null;
    }
    static boolean through(String name){
        for(String last:THROUGH)if(name.equals(last)||(last.startsWith("glass")&&name.endsWith("_"+last)))return true;
        return false;
    }
    /** Native StateCodec resolves :name as minecraft:name. Preserve the
     * original literal for an unknown block's color, and normalize only the
     * detached stock lookup, not saved or live NBT. */
    static Tag stockLookup(Tag tag){
        if(tag instanceof StringTag id&&id.value().startsWith(":"))return new StringTag("minecraft"+id.value());
        if(tag instanceof CompoundTag fields&&fields.children().get("id") instanceof StringTag id&&id.value().startsWith(":")){
            var copy=new java.util.LinkedHashMap<>(fields.children());
            copy.put("id",new StringTag("minecraft"+id.value()));return new CompoundTag(copy);
        }
        return tag;
    }
    static Look block(Tag tag){return block(tag,null);}
    static Look block(Tag tag,RenderBlockFilter filter){
        Tag id=tag instanceof CompoundTag c?c.children().get("id"):tag;
        if(!(id instanceof StringTag given))return Look.CLEAR;
        String raw=given.value();
        String qualified=SavedMapColors.namespaced(raw);
        boolean shown=filter==null||filter.shows(qualified);
        int state;
        var registry=VanillaWorldRegistries.v26_4_1();
        try{state=registry.blockStates().decode(stockLookup(tag));}
        catch(IllegalArgumentException invalid){return shown?new Look(SavedMapColors.named(given.value()),SOLID,SceneOutline.WHOLE,false,false):Look.CLEAR;}
        String name=registry.blockAt(state).name().substring(10);
        int number=SavedMapColors.stateNumber(state);
        var shapes=SceneOutline.stock();
        int shape=shapes.ofState(state),fluid=shapes.fluid(state);
        boolean wet=((fluid>>4)&7)==1&&(filter==null||filter.shows("minecraft:water"));
        if(number==12){
            boolean dry=filter!=null&&filter.leavesOut("minecraft:water");
            return !dry&&(shown||wet)?water():Look.CLEAR;
        }
        if(!shown)return wet?water():Look.CLEAR;
        if(shape==SceneOutline.NONE&&fluid!=0)shape=SceneOutline.WHOLE;
        else if(SceneOutline.thin(name))shape+=SceneOutline.THIN;
        int kind=name.equals("bedrock")?ROOF:SOLID,color=SavedMapColors.BLOCKS[number];
        if(number==0){
            var left=leftOut(name);if(left==null)return Look.CLEAR;
            kind=filter!=null&&filter.picks(qualified)?SOLID:0;color=left;
        }
        return new Look(color,kind,shape,through(name),wet);
    }
    private static Look water(){return new Look(SavedMapColors.BLOCKS[12],WATER,SceneOutline.WHOLE,true,false);}

}
