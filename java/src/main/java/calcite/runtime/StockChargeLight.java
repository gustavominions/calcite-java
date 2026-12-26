package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.VanillaWorldRegistries;

/** Pinned ordinary in-place virtual candle/candle cake/campfire lighting. */
final class StockChargeLight {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private StockChargeLight(){}
    private static boolean campfire(int kind){return kind==959||kind==960;}
    static boolean lightable(LivePlayWorld world,BlockPos pos,int state){
        int kind=R.blockType(state);
        if(!campfire(kind)&&!LiveBlockUpdates.stockCandleKind(kind))return false;
        String text=R.commandText(state);
        if(!text.contains("lit=false"))return false;
        if((campfire(kind)||kind<=1060)&&!text.contains("waterlogged=false"))return false;
        if(campfire(kind)){
            // Limit the newly supported lighting owner to plain empty campfires.
            // Active cooking and a malformed/unowned entity do not get admitted.
            var row=world.blockEntity(pos).orElse(null);
            if(row==null||!new StringTag("minecraft:campfire").equals(row.children().get("id"))
                    ||!world.uniqueBlockEntity(pos,row))return false;
            var contents=row.children().get("Items");
            return contents==null||contents instanceof ListTag list&&list.elements().isEmpty()&&(list.elementType()==0||list.elementType()==10);
        }
        return true;
    }
    static boolean valid(LivePlayWorld world,BlockPos pos,int expected,int state){
        return lightable(world,pos,expected)&&R.blockType(expected)==R.blockType(state)
                &&R.commandText(state).equals(R.commandText(expected).replace("lit=false","lit=true"));
    }
}
