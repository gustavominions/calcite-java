package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.wire.NbtCodec.*;
import calcite.world.VanillaWorldRegistries;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Arrays;
import java.util.Map;
import java.util.function.IntSupplier;
import java.util.function.IntUnaryOperator;
import java.util.function.ToIntFunction;

/** The dry supported part of ScaffoldingBlock.onPlace/updateShape/tick.
 * The native falling and support-loss destruction owners are not admitted. */
final class LiveScaffoldingSupport {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int TYPE=R.blockTypeId("minecraft:scaffolding");
    private static final int[][] DRY=new int[2][8];
    private static final byte[] DISTANCE=new byte[R.blockStates().size()];
    private static final Direction[] HORIZONTAL={Direction.NORTH,Direction.EAST,Direction.SOUTH,Direction.WEST};
    static {
        Arrays.fill(DISTANCE,(byte)-1);
        for(int b=0;b<2;b++)for(int d=0;d<8;d++){
            int s=R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:scaffolding"),
                    "properties",new CompoundTag(Map.of("bottom",new StringTag(Boolean.toString(b!=0)),
                            "distance",new StringTag(Integer.toString(d)),"waterlogged",new StringTag("false"))))));
            DRY[b][d]=s;DISTANCE[s]=(byte)d;
        }
    }
    private final LivePlayWorld world;
    private final LiveFluidWorld fluids;
    private final IntUnaryOperator kind;
    LiveScaffoldingSupport(LivePlayWorld world,LiveFluidWorld fluids,IntUnaryOperator kind){
        this.world=world;this.fluids=fluids;this.kind=kind;
    }
    static boolean handles(int state){return state>=0&&state<DISTANCE.length&&R.blockType(state)==TYPE;}
    static boolean dry(int state){return distance(state)>=0;}
    private static int distance(int state){return state<0||state>=DISTANCE.length?-1:DISTANCE[state];}
    /** Native sturdy FULL on top, the distance directly below, then N/E/S/W
     * plus one. Distance 1 is the native early termination, and distance 0
     * on a sturdy floor skips the lateral reads altogether. */
    static int supported(int state,int below,IntSupplier sturdy,ToIntFunction<Direction> beside){
        if(distance(state)<0||below<0)return -1;
        boolean stacked=handles(below);
        int d=7;
        if(stacked){
            d=distance(below);
            if(d<0)return -1;
        }else{
            int support=sturdy.getAsInt();
            if(support<0)return -1;
            if(support==1)return DRY[0][0];
        }
        for(var dir:HORIZONTAL){
            int s=beside.applyAsInt(dir);
            if(s<0)return -1;
            if(handles(s)){
                int through=distance(s);
                if(through<0)return -1; // wet support belongs to its own owner
                d=Math.min(d,through+1);
                if(d==1)break;
            }
        }
        // Never create a falling body or remove/destroy a scaffold here.
        return d==7?-1:DRY[d>0&&!stacked?1:0][d];
    }
    private int projection(BlockPos p,int state){
        if(world.state(p).orElse(-1)!=state||world.blockEntity(p).isPresent())return -1;
        var lower=p.offset(0,-1,0);
        int below=world.state(lower).orElse(-1);
        if(below<0||world.blockEntity(lower).isPresent())return -1;
        return supported(state,below,()->{
            if(fluids.liquid(below).id()!=0)return -1;
            String name=R.blockName(R.blockType(below));
            // Native sturdy_face has separate live shulker, moving-piston
            // and offset-shape implementations. Do not infer any of them.
            if(name.endsWith("shulker_box")||name.equals("minecraft:moving_piston")
                    ||name.equals("minecraft:bamboo")||name.equals("minecraft:pointed_dripstone")
                    ||name.equals("minecraft:sulfur_spike"))return -1;
            return fluids.growingPlantSupport(lower,below,Direction.UP);
        },dir->{
            var at=dir.move(p);int s=world.state(at).orElse(-1);
            return handles(s)&&world.blockEntity(at).isPresent()?-1:s;
        });
    }
    void schedule(BlockPos p,int state){
        if(projection(p,state)>=0)world.scheduleBlock(kind.applyAsInt(state),p,1,0);
    }
    void tick(BlockPos p,int state){
        int next=projection(p,state);
        if(next<0||next==state)return;
        try{world.replace(p,next,3);}
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }
}
