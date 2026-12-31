package calcite.world;

import java.util.function.ToIntFunction;

/** The pinned stock CropBlock.getGrowthSpeed, shared by ordinary crops,
 * stems and pitcher crops. Order is the native neighborhood read order,
 * including the axis/corner short circuits. No state decoding or boxed
 * moisture lookup occurs during a tick. */
final class VanillaCropGrowth {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    // The authenticated stock minecraft:grows_crops tag is exactly farmland.
    private static final byte[] FERTILITY=fertility();
    private VanillaCropGrowth(){}

    private static byte[] fertility(){
        var result=new byte[R.blockStates().size()];
        for(int moisture=0;moisture<=7;moisture++){
            int state=BlockStateSyntax.parse(R,"farmland[moisture="+moisture+"]",false).state();
            result[state]=(byte)(moisture==0?1:3);
        }
        return result;
    }

    static float speed(int type,BlockPos at,ToIntFunction<BlockPos> blocks){
        float speed=1f;
        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
            int soil=blocks.applyAsInt(new BlockPos(at.x()+x,at.y()-1,at.z()+z));
            float add=soil>=0&&soil<FERTILITY.length?FERTILITY[soil]:0f;
            if(x!=0||z!=0)add/=4f;
            speed+=add;
        }
        boolean alongX=same(type,blocks,at,-1,0)||same(type,blocks,at,1,0);
        boolean alongZ=same(type,blocks,at,0,-1)||same(type,blocks,at,0,1);
        if(alongX&&alongZ)return speed/2f;
        boolean corner=same(type,blocks,at,-1,-1)||same(type,blocks,at,1,-1)||
                same(type,blocks,at,1,1)||same(type,blocks,at,-1,1);
        return corner?speed/2f:speed;
    }

    static int bound(float speed){return (int)(25.0f/speed)+1;}

    private static boolean same(int type,ToIntFunction<BlockPos> blocks,BlockPos at,int x,int z){
        int state=blocks.applyAsInt(new BlockPos(at.x()+x,at.y(),at.z()+z));
        return state>=0&&state<FERTILITY.length&&FeatureFacts.blockId(state)==type;
    }
}
