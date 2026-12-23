package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.wire.NbtCodec.*;
import calcite.world.VanillaWorldRegistries;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Stock pitcher halves and cocoa's directional attachment. */
final class LivePairedPlants {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int PITCHER=R.blockTypeId("minecraft:pitcher_crop"),COCOA=R.blockTypeId("minecraft:cocoa"),
            FARMLAND=R.blockTypeId("minecraft:farmland");
    private static final Set<Integer> JUNGLE=Set.of(R.blockTypeId("minecraft:jungle_log"),R.blockTypeId("minecraft:jungle_wood"),
            R.blockTypeId("minecraft:stripped_jungle_log"),R.blockTypeId("minecraft:stripped_jungle_wood"));
    private record Half(int age,boolean upper){}
    private static final Map<Integer,Half> HALVES;
    private static final Map<Integer,Direction> FACING;
    static{
        var halves=new HashMap<Integer,Half>();
        for(int age=0;age<=4;age++)for(boolean upper:new boolean[]{false,true})
            halves.put(state("pitcher_crop",Map.of("age",new StringTag(""+age),"half",new StringTag(upper?"upper":"lower"))),
                    new Half(age,upper));
        HALVES=Map.copyOf(halves);
        var facings=new HashMap<Integer,Direction>();
        for(int age=0;age<=2;age++)for(var d:new Direction[]{Direction.NORTH,Direction.EAST,Direction.SOUTH,Direction.WEST})
            facings.put(state("cocoa",Map.of("age",new StringTag(""+age),"facing",new StringTag(d.name().toLowerCase(java.util.Locale.ROOT)))),d);
        FACING=Map.copyOf(facings);
    }
    private LivePairedPlants(){}
    private static int state(String name,Map<String,Tag> properties){
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),
                "properties",new CompoundTag(properties))));
    }
    static boolean handles(int state){
        int t=R.blockType(state);
        return t==PITCHER||t==COCOA;
    }
    static int updated(int state,BlockPos pos,Direction direction,int neighbor,LivePlayWorld world){
        var facing=FACING.get(state);
        if(facing!=null){
            if(direction!=facing)return state;
            var support=world.state(facing.move(pos));
            return support.isEmpty()||JUNGLE.contains(R.blockType(support.getAsInt()))?state:0;
        }
        var half=HALVES.get(state);
        if(half==null)return state;
        // From age three the two vertical neighbors must be opposite halves.
        // The native counterpart check is on block and half, not equal age.
        if(half.age>=3&&direction==(half.upper?Direction.DOWN:Direction.UP)){
            var other=HALVES.get(neighbor);
            if(other==null||other.upper==half.upper)return 0;
        }
        if(!half.upper&&Math.max(world.light(pos,false),world.hasSky()?world.light(pos,true):0)<8)return 0;
        var below=world.state(pos.offset(0,-1,0));
        if(below.isEmpty())return state;
        int support=below.getAsInt();
        if(!half.upper)return R.blockType(support)==FARMLAND?state:0;
        var lower=HALVES.get(support);
        return lower!=null&&!lower.upper?state:0;
    }
}
