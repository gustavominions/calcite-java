package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.MovementShapeCatalog;
import calcite.game.Vec3;
import calcite.world.VanillaWorldRegistries;

/** Support-block selection and the stock fallOn multipliers. */
final class StockLanding {
    static boolean immuneResident(String type){return type.equals("minecraft:chicken")||type.equals("minecraft:blaze");}
    static BlockPos onBlock(TicketedStockLevel level,Vec3 feet,BlockPos support){
        int y=(int)Math.floor(feet.y()-(double).2F);
        if(support==null)return new BlockPos((int)Math.floor(feet.x()),y,(int)Math.floor(feet.z()));
        if(support.y()==y)return support;
        var state=level.block(support);
        if(state.isPresent()){
            String name=blockName(VanillaWorldRegistries.v26_4_1().commandText(state.getAsInt()));
            if(name.endsWith("_fence")||name.endsWith("_wall")||name.endsWith("_fence_gate"))return support;
        }
        return new BlockPos(support.x(),y,support.z());
    }
    private static String blockName(String text){
        int bracket=text.indexOf('[');
        return bracket<0?text:text.substring(0,bracket);
    }
    static int damage(int state,MovementShapeCatalog shapes,double fell,double safe,double multiplier){
        if(!(fell>0))return 0;
        var registry=VanillaWorldRegistries.v26_4_1();
        String text=registry.commandText(state),name=blockName(text);
        float modifier=1F;
        switch(name){
            case "minecraft:hay_block","minecraft:honey_block" -> modifier=.2F;
            case "minecraft:slime_block","minecraft:powder_snow" -> {return 0;}
            case "minecraft:pointed_dripstone","minecraft:icicle" -> {
                if(text.contains("vertical_direction=up")&&(text.contains("thickness=tip,")||text.endsWith("thickness=tip]"))){fell+=2.5;modifier=2F;}
            }
            default -> fell*=1F-shapes.factors(registry.blockType(state)).fallDistanceReduction();
        }
        return Math.max(0,(int)Math.floor((fell+1e-6-safe)*modifier*multiplier));
    }
    private StockLanding(){}
}
