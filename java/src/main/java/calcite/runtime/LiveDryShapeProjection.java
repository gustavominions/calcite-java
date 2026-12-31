package calcite.runtime;

import calcite.game.FlowingFluid.Direction;
import calcite.world.GeneratedStateCodec;

/** Native Prop.set on the existing local dry shape result. The shape/read
 * owner is unchanged; this avoids materializing NBT and a property map. */
final class LiveDryShapeProjection {
    private static final GeneratedStateCodec STOCK=GeneratedStateCodec.stock();
    private LiveDryShapeProjection(){}
    static String face(Direction d){
        return switch(d){
            case DOWN -> "down"; case UP -> "up";
            case NORTH -> "north"; case SOUTH -> "south";
            case WEST -> "west"; case EAST -> "east";
        };
    }
    static int face(int state,Direction direction,boolean value){
        return STOCK.withProperty(state,face(direction),value?"true":"false");
    }
    static int snowy(int state,boolean value){
        return STOCK.withProperty(state,"snowy",value?"true":"false");
    }
    static int stairs(int state,String shape){
        return STOCK.withProperty(state,"shape",shape);
    }
}
