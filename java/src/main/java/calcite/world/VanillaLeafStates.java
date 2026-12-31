package calcite.world;

import java.util.Arrays;
import java.util.Set;
import java.util.function.IntUnaryOperator;

/** Native stock LeavesBlock local state projection. The type/flags and
 * mixed-radix distance stride are compiled once from the pinned block
 * registry. No block name, state property text or NBT is decoded while
 * observing a shape edge, running a distance tick or checking decay. */
public final class VanillaLeafStates {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int LEAF=1,DECAY=2,WET=4,N=R.blockStates().size();
    private static final byte[] DISTANCE=new byte[N],FLAGS=new byte[N];
    private static final short[] STRIDE=new short[N];
    // Existing native prevents_nearby_leaf_decay = logs. Keep the exact
    // ordinary stock projection; the native fixture checks every state.
    private static final Set<String> LOG_FAMILIES=Set.of("oak","spruce","birch","jungle","acacia",
            "cherry","dark_oak","pale_oak","mangrove","poplar");

    static {
        Arrays.fill(DISTANCE,(byte)7);
        int leafTypes=0,logTypes=0;
        for(int type=0;type<R.blockTypeCount();type++){
            var block=R.definitionAt(type);int first=block.first();
            int end=type+1==R.blockTypeCount()?N:R.definitionAt(type+1).first();
            if(keeps(block.name())){Arrays.fill(DISTANCE,first,end,(byte)0);logTypes++;}
            if(!block.name().endsWith("_leaves"))continue;
            leafTypes++;
            int distStride=0,wetStride=0,persistentStride=0,wetTrue=-1,persistentTrue=-1,stride=1;
            var props=block.props();
            for(int i=props.length-1;i>=0;i--){
                var prop=props[i];
                if(prop.name().equals("distance")){
                    if(!Integer.valueOf(1).equals(prop.firstInteger())||prop.options().length!=7)
                        throw new IllegalStateException("unexpected stock leaf distance");
                    distStride=stride;
                }else if(prop.name().equals("waterlogged")){
                    if(prop.options().length!=2)throw new IllegalStateException("unexpected stock leaf water flag");
                    wetStride=stride;wetTrue=prop.index("true");
                }else if(prop.name().equals("persistent")){
                    if(prop.options().length!=2)throw new IllegalStateException("unexpected stock leaf persistence");
                    persistentStride=stride;persistentTrue=prop.index("true");
                }
                stride*=prop.options().length;
            }
            if(distStride<=0||wetStride<=0||persistentStride<=0||wetTrue<0||persistentTrue<0||
                    stride!=end-first||distStride>Short.MAX_VALUE)throw new IllegalStateException("unexpected stock leaf layout");
            for(int s=first;s<end;s++){
                int offset=s-first,distance=offset/distStride%7+1;
                boolean wet=offset/wetStride%2==wetTrue,persistent=offset/persistentStride%2==persistentTrue;
                DISTANCE[s]=(byte)distance;STRIDE[s]=(short)distStride;
                FLAGS[s]=(byte)(LEAF|(wet?WET:0)|(!persistent&&distance==7?DECAY:0));
            }
        }
        if(leafTypes!=14||logTypes!=48)throw new IllegalStateException("unexpected pinned stock leaf/support family count");
    }

    private VanillaLeafStates(){}
    private static boolean valid(int state){return state>=0&&state<N;}
    public static boolean leaf(int state){return valid(state)&&(FLAGS[state]&LEAF)!=0;}
    public static boolean wet(int state){return valid(state)&&(FLAGS[state]&WET)!=0;}
    public static boolean decaying(int state){return valid(state)&&(FLAGS[state]&DECAY)!=0;}
    public static int distance(int state){return valid(state)?DISTANCE[state]:7;}
    public static int withDistance(int state,int distance){
        return leaf(state)&&distance>=1&&distance<=7?state+(distance-DISTANCE[state])*STRIDE[state]:state;
    }

    /** Native LeavesBlock.updateShape's ordinary block tick decision. */
    public static boolean schedulesDistance(int state,int neighbor){
        return leaf(state)&&distance(state)!=distance(neighbor)+1;
    }

    /** Native updateDistance: direction order down/up/north/south/west/east,
     * no later neighbor is read once a distance-one support has been found. */
    public static int scheduledDistance(IntUnaryOperator neighbor){
        int distance=7;
        for(int direction=0;direction<6&&distance>1;direction++)
            distance=Math.min(distance,distance(neighbor.applyAsInt(direction))+1);
        return distance;
    }

    private static boolean keeps(String name){
        if(!name.startsWith("minecraft:"))return false;
        String path=name.substring(10);
        if(path.startsWith("stripped_"))path=path.substring(9);
        int split=path.lastIndexOf('_');if(split<0)return false;
        String family=path.substring(0,split);
        return switch(path.substring(split+1)){
            case "log","wood"->LOG_FAMILIES.contains(family);
            case "stem","hyphae"->family.equals("crimson")||family.equals("warped");
            default->false;
        };
    }
}
