package calcite.world;

import java.util.function.IntUnaryOperator;
import java.util.function.IntSupplier;

/** Native BellBlock.updateShape shared by structure and the actual stock held shape owner. */
public final class StockBellShape {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int BELL=R.blockTypeId("minecraft:bell"),FIRST=R.definitionAt(BELL).first(),
            END=R.definitionAt(BELL+1).first();
    private StockBellShape(){}
    public static boolean handles(int state){return state>=FIRST&&state<END;}
    private static boolean is(int s,String k,String value){return FeatureFacts.property(s,k,value)==s;}
    private static int facing(int s){
        for(int d=2;d<6;d++)if(is(s,"facing",FeaturePredicates.direction(d)))return d;
        return -1;
    }
    /** Native BellBlock.isProperHit: no vertical face, at or below the
     * widened f32 height, floor along / walls across / ceiling any axis. */
    public static boolean properHit(int state,int face,double relativeY){
        if(!handles(state)||face<2||face>5||!Double.isFinite(relativeY)||relativeY>(double).8124F)return false;
        boolean sameAxis=facing(state)/2==face/2;
        if(is(state,"attachment","floor"))return sameAxis;
        if(is(state,"attachment","single_wall")||is(state,"attachment","double_wall"))return !sameAxis;
        return is(state,"attachment","ceiling");
    }
    /** Direction of the support as native bell_toward's opposite. */
    public static int support(int state){
        if(!handles(state))return -1;
        return is(state,"attachment","floor")?0:is(state,"attachment","ceiling")?1:facing(state);
    }
    /** Full (1), absent (0), or unproved (-1) support queries.
     * Native double-wall checks the *notified* direction as its neighbor face,
     * whereas adding the second wall checks the saved facing direction. */
    public static int updated(int state,int direction,IntSupplier survives,IntUnaryOperator sturdy){
        if(!handles(state)||direction<0||direction>5)return state;
        int face=facing(state),connected=support(state);
        boolean both=is(state,"attachment","double_wall");
        if(connected==direction&&!both){
            int survival=survives.getAsInt();
            if(survival==0)return 0;
            if(survival<0)return state;
        }
        if(direction/2!=face/2)return state;
        if(both&&sturdy.applyAsInt(direction)==0){
            int single=FeatureFacts.property(state,"attachment","single_wall");
            return FeatureFacts.property(single,"facing",FeaturePredicates.direction(direction^1));
        }
        if(is(state,"attachment","single_wall")&&direction==(connected^1)&&sturdy.applyAsInt(face)==1)
            return FeatureFacts.property(state,"attachment","double_wall");
        return state;
    }
}
