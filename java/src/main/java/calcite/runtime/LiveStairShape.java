package calcite.runtime;

import calcite.game.FlowingFluid.Direction;
import calcite.world.VanillaWorldRegistries;
import java.util.function.ToIntFunction;

/** Native StairBlock.getStairsShape over ordinary held stock neighbor states. */
final class LiveStairShape {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final byte[] TRAITS=traits();
    private LiveStairShape(){}
    private static byte[] traits(){
        var result=new byte[R.blockStates().size()];
        for(int s=0;s<result.length;s++)if(R.blockName(R.blockType(s)).endsWith("_stairs")){
            String text=R.commandText(s);int face=0;
            for(int d=2;d<6;d++)if(text.contains("facing="+Direction.values()[d].name().toLowerCase(java.util.Locale.ROOT)))face=d;
            if(face==0)throw new IllegalStateException("stock stair facing");
            result[s]=(byte)(face+(text.contains("half=top")?8:0));
        }
        return result;
    }
    static boolean handles(int s){return s>=0&&s<TRAITS.length&&TRAITS[s]!=0;}
    private static Direction facing(int s){return Direction.values()[TRAITS[s]&7];}
    private static boolean sameHalf(int a,int b){return (TRAITS[a]&8)==(TRAITS[b]&8);}
    private static Direction clockwise(Direction d){return switch(d){case NORTH->Direction.EAST;case EAST->Direction.SOUTH;case SOUTH->Direction.WEST;case WEST->Direction.NORTH;default->throw new IllegalArgumentException("horizontal stair facing");};}
    private static boolean across(Direction a,Direction b){return a.ordinal()/2!=b.ordinal()/2;}
    private static int takesShape(int state,int other){return other<0?-1:!handles(other)||TRAITS[state]!=TRAITS[other]?1:0;}
    /** Null means a needed neighbor is unavailable, not a proven straight shape. */
    static String updated(int state,ToIntFunction<Direction> neighbor){
        var facing=facing(state);var left=clockwise(facing).opposite();
        int behind=neighbor.applyAsInt(facing);
        if(behind<0)return null;
        if(handles(behind)&&sameHalf(state,behind)&&across(facing,facing(behind))){
            var other=facing(behind);int takes=takesShape(state,neighbor.applyAsInt(other.opposite()));
            if(takes<0)return null;if(takes>0)return other==left?"outer_left":"outer_right";
        }
        int front=neighbor.applyAsInt(facing.opposite());
        if(front<0)return null;
        if(handles(front)&&sameHalf(state,front)&&across(facing,facing(front))){
            var other=facing(front);int takes=takesShape(state,neighbor.applyAsInt(other));
            if(takes<0)return null;if(takes>0)return other==left?"inner_left":"inner_right";
        }
        return "straight";
    }
}
