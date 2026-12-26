package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.VanillaWorldRegistries;
import java.io.IOException;
import java.util.*;
import java.util.function.IntUnaryOperator;

/** Ordinary stock sniffer egg placement and first crack, without the unsupported birth path. */
final class LiveSnifferEggs {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int AIR=R.blockStates().decode(new StringTag("minecraft:air")),MOSS=R.blockStates().decode(new StringTag("minecraft:moss_block"));
    private static int state(int hatch){return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:sniffer_egg"),
            "properties",new CompoundTag(Map.of("hatch",new StringTag(Integer.toString(hatch)))))));}
    private static final int ZERO=state(0),ONE=state(1),TWO=state(2);
    private final LivePlayWorld world;
    private final LiveFluidWorld fluids;
    private final IntUnaryOperator kind;
    private java.util.function.ObjIntConsumer<BlockPos> vibrations=(p,s)->{};
    LiveSnifferEggs(LivePlayWorld world,LiveFluidWorld fluids,IntUnaryOperator kind){
        this.world=Objects.requireNonNull(world);this.fluids=Objects.requireNonNull(fluids);this.kind=Objects.requireNonNull(kind);
    }
    void vibrations(java.util.function.ObjIntConsumer<BlockPos> output){vibrations=Objects.requireNonNull(output);}
    static boolean firstCrack(int before,int after){return before==ZERO&&after==ONE;}
    static boolean supportedPlacement(int state){return state==ZERO||state==ONE;}
    boolean ordinaryPlacement(BlockPos at,int before,int after,int flags){return before==AIR&&supportedPlacement(after)&&(flags==2||flags==3)&&world.state(at.offset(0,-1,0)).isPresent();}
    private static int delay(boolean moss,int draw){return (moss?4000:8000)+draw;}
    private void onPlace(BlockPos at,int state){
        if(!supportedPlacement(state)||world.state(at).orElse(-1)!=state)return;
        var below=world.state(at.offset(0,-1,0));if(below.isEmpty())return;
        boolean moss=below.getAsInt()==MOSS;
        if(moss)fluids.event(at,3009,0);
        vibrations.accept(at,state);
        int ticks=delay(moss,fluids.random().nextInt(300));
        world.scheduleBlock(kind.applyAsInt(state),at,ticks,0);
    }
    void placed(BlockPos at,int state){onPlace(at,state);}
    boolean scheduled(int state,BlockPos at)throws IOException{
        if(state!=ZERO&&state!=ONE&&state!=TWO)return false;
        // No second crack or final birth until native baby sniffer owner exists.
        if(state!=ZERO||world.state(at.offset(0,-1,0)).isEmpty())return true;
        float pitch=.9f+fluids.random().nextFloat()*.2f;
        world.replaceSnifferEggCrack(at,state,ONE,()->{
            fluids.stockSound(at,"minecraft:block.sniffer_egg.crack",.7f,pitch);
            onPlace(at,ONE);
        });
        return true;
    }
}
