package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.wire.NbtCodec.*;
import calcite.world.VanillaWorldRegistries;
import java.util.HashMap;
import java.util.Map;

/** Stock ordinary crop survival and attached-stem shape reversion. */
final class LiveCropSupport {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int WHEAT=type("wheat"),CARROT=type("carrots"),POTATO=type("potatoes"),
            BEETROOT=type("beetroots"),TORCHFLOWER=type("torchflower_crop"),
            MELON=type("melon_stem"),PUMPKIN=type("pumpkin_stem"),
            MELON_ATTACHED=type("attached_melon_stem"),PUMPKIN_ATTACHED=type("attached_pumpkin_stem"),
            WART=type("nether_wart"),FARMLAND=type("farmland"),SOUL_SAND=type("soul_sand");
    private record Attached(Direction dir,int fruit,int ripe){}
    private static final Map<Integer,Attached> ATTACHED=attached();
    private LiveCropSupport(){}
    private static int type(String s){return R.blockTypeId("minecraft:"+s);}
    private static int property(String name,String key,String value){
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),
                "properties",new CompoundTag(Map.of(key,new StringTag(value))))));
    }
    private static Map<Integer,Attached> attached(){
        var rows=new HashMap<Integer,Attached>();
        for(String fruit:new String[]{"melon","pumpkin"}){
            int ripe=property(fruit+"_stem","age","7");
            for(var d:new Direction[]{Direction.NORTH,Direction.EAST,Direction.SOUTH,Direction.WEST}){
                int id=property("attached_"+fruit+"_stem","facing",d.name().toLowerCase(java.util.Locale.ROOT));
                rows.put(id,new Attached(d,type(fruit),ripe));
            }
        }
        return Map.copyOf(rows);
    }
    private static boolean crop(int t){
        return t==WHEAT||t==CARROT||t==POTATO||t==BEETROOT||t==TORCHFLOWER;
    }
    static boolean handles(int state){
        int t=R.blockType(state);
        return crop(t)||t==MELON||t==PUMPKIN||t==MELON_ATTACHED||t==PUMPKIN_ATTACHED||t==WART;
    }

    /** The attached stem's facing-loss branch precedes the usual survival check. */
    static int updated(int state,BlockPos pos,Direction direction,int neighbor,LivePlayWorld world){
        int t=R.blockType(state);
        var attached=ATTACHED.get(state);
        if(attached!=null&&direction==attached.dir&&R.blockType(neighbor)!=attached.fruit)return attached.ripe;
        var below=world.state(pos.offset(0,-1,0));
        if(below.isEmpty())return state;
        int support=R.blockType(below.getAsInt());
        if(t==WART)return support==SOUL_SAND?state:0;
        if(support!=FARMLAND)return 0;
        if(crop(t)&&Math.max(world.light(pos,false),world.hasSky()?world.light(pos,true):0)<8)return 0;
        return state;
    }
}
