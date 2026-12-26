package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import calcite.world.VanillaWorldRegistries;
import java.util.*;

/** CAL-427/1441 native stock copper golem statue pose cycle. */
final class StockStatuePose {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    static final int FIRST=1230,LAST=1237;
    private static final String[] POSES={"standing","sitting","running","star"};
    private static final Set<Integer> AXES=Set.of("diamond_axe","stone_axe","golden_axe","netherite_axe","wooden_axe","iron_axe","copper_axe")
            .stream().map(n->StockItemData.id("minecraft:"+n)).collect(java.util.stream.Collectors.toUnmodifiableSet());
    private static final int HONEYCOMB=StockItemData.id("minecraft:honeycomb");
    static boolean handles(int s){int block=R.blockType(s);return block>=FIRST&&block<=LAST;}
    static boolean unwaxed(int s){return handles(s)&&R.blockType(s)<FIRST+4;}
    static boolean passes(int s,Stack held){return held!=null&&(AXES.contains(held.item())||unwaxed(s)&&held.item()==HONEYCOMB);}
    static String next(String pose){for(int i=0;i<POSES.length;i++)if(POSES[i].equals(pose))return POSES[(i+1)%POSES.length];return null;}
    static boolean valid(int before,int after){
        if(!handles(before)||R.blockType(before)!=R.blockType(after))return false;
        String text=R.commandText(before);
        for(String pose:POSES)if(text.contains("copper_golem_pose="+pose))
            return R.commandText(after).equals(text.replace("copper_golem_pose="+pose,"copper_golem_pose="+next(pose)));
        return false;
    }
    static boolean row(BlockPos p,CompoundTag row){
        var f=row.children();
        return new StringTag("minecraft:copper_golem_statue").equals(f.get("id"))&&new IntTag(p.x()).equals(f.get("x"))
                &&new IntTag(p.y()).equals(f.get("y"))&&new IntTag(p.z()).equals(f.get("z"));
    }
    private StockStatuePose(){}
}
