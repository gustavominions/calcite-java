package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.VanillaWorldRegistries;

/** One canonical held empty dispenser/dropper, no unresolved loot or inventory. */
final class StockEmptyDispenser {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    static boolean kind(int kind){return kind==114||kind==540;}
    private StockEmptyDispenser(){}
    private static CompoundTag row(LivePlayWorld world,BlockPos pos,int state){
        if(!kind(R.blockType(state)))return null;
        var row=world.blockEntity(pos).orElse(null);
        if(row==null||!new StringTag(R.blockName(R.blockType(state))).equals(row.children().get("id"))
                ||!world.uniqueBlockEntity(pos,row))return null;
        return row;
    }
    static boolean matches(LivePlayWorld world,BlockPos pos,int state){return row(world,pos,state)!=null;}
    static boolean empty(LivePlayWorld world,BlockPos pos,int state){
        var row=row(world,pos,state);if(row==null||row.children().containsKey("LootTable"))return false;
        var items=row.children().get("Items");
        return items==null||items instanceof ListTag list&&list.elements().isEmpty()&&(list.elementType()==0||list.elementType()==10);
    }
}
