package calcite.runtime;

import calcite.game.FlowingFluid.Direction;
import calcite.world.VanillaWorldRegistries;

/** Stock WallBlock side-height and post geometry for ordinary held static cells. */
public final class LiveWallShape {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final String[] NAMES={"north","east","south","west"};
    private static final Direction[] SIDES={Direction.NORTH,Direction.EAST,Direction.SOUTH,Direction.WEST};
    private static final int[] POW={1,3,9,27};
    private static final short[] SHAPES=new short[R.blockStates().size()];
    private static final int[][] STATES=new int[R.blockTypeCount()][];
    static{
        java.util.Arrays.fill(SHAPES,(short)-1);
        for(int state=0;state<SHAPES.length;state++){
            int type=R.blockType(state);if(!R.blockName(type).endsWith("_wall"))continue;
            String text=R.commandText(state);int code=0;
            for(int i=0;i<4;i++)code+=POW[i]*(text.contains(NAMES[i]+"=tall")?2:text.contains(NAMES[i]+"=low")?1:0);
            if(text.contains("up=true"))code+=81;if(text.contains("waterlogged=true"))code+=162;
            if(STATES[type]==null){STATES[type]=new int[324];java.util.Arrays.fill(STATES[type],-1);}
            if(STATES[type][code]!=-1)throw new IllegalStateException("duplicate wall shape");
            STATES[type][code]=state;SHAPES[state]=(short)code;
        }
        for(var shapes:STATES)if(shapes!=null)for(int state:shapes)if(state<0)throw new IllegalStateException("incomplete native wall shape states");
    }
    private LiveWallShape(){}
    public static boolean handles(int state){return state>=0&&state<SHAPES.length&&SHAPES[state]>=0;}
    public static boolean post(int state){return SHAPES[state]%162>=81;}
    static int code(int state){return SHAPES[state];}
    static int state(int reference,int code){return STATES[R.blockType(reference)][code];}
    public static int updated(int state,Direction direction,int cover,boolean joins,boolean abovePost,boolean postOverride){
        if(direction==Direction.DOWN)return state;
        int old=SHAPES[state],s=0;
        for(int i=0;i<4;i++){
            boolean joined=SIDES[i]==direction?joins:(old/POW[i])%3!=0;
            int value=joined?((cover&(2<<i))!=0?2:1):0;s+=POW[i]*value;
        }
        boolean north=s%3==0,east=s/3%3==0,south=s/9%3==0,west=s/27%3==0;
        boolean post=abovePost||north&&east&&south&&west||north!=south||east!=west;
        if(!post){boolean high=s%3==2&&s/9%3==2||s/3%3==2&&s/27%3==2;post=!high&&(postOverride||(cover&1)!=0);}
        if(post)s+=81;if(old>=162)s+=162;
        return state(state,s);
    }
}
