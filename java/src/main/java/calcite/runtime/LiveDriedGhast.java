package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.VanillaWorldRegistries;
import java.io.IOException;
import java.util.*;
import java.util.function.IntUnaryOperator;

/** Ordinary stock pre-hatch wet/dry dried ghast transitions, not ghastling spawning. */
final class LiveDriedGhast {
    @FunctionalInterface interface Changed{void changed(BlockPos at,int before,int after);}
    private record Stage(boolean wet,int hydration,int next){}
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final Map<Integer,Stage> STAGES=states();
    private final LivePlayWorld world;
    private final LiveFluidWorld fluids;
    private final IntUnaryOperator kind;
    private Changed vibrations=(p,b,n)->{};
    LiveDriedGhast(LivePlayWorld world,LiveFluidWorld fluids,IntUnaryOperator kind){
        this.world=Objects.requireNonNull(world);this.fluids=Objects.requireNonNull(fluids);this.kind=Objects.requireNonNull(kind);
    }
    void vibrations(Changed output){vibrations=Objects.requireNonNull(output);}
    private static int state(String facing,boolean wet,int hydration){
        var properties=new CompoundTag(Map.of("facing",new StringTag(facing),"waterlogged",new StringTag(Boolean.toString(wet)),"hydration",new StringTag(Integer.toString(hydration))));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:dried_ghast"),"properties",properties)));
    }
    private static Map<Integer,Stage> states(){
        var out=new HashMap<Integer,Stage>();
        for(String facing:List.of("north","east","south","west"))for(boolean wet:new boolean[]{false,true})for(int age=0;age<4;age++){
            int id=state(facing,wet,age),next=wet&&age<3?state(facing,true,age+1):!wet&&age>0?state(facing,false,age-1):id;
            out.put(id,new Stage(wet,age,next));
        }
        if(out.size()!=32)throw new IllegalStateException("stock dried ghast states");return Map.copyOf(out);
    }
    static boolean valid(int before,int after){var stage=STAGES.get(before);return stage!=null&&before!=after&&stage.next==after;}
    static boolean wet(int state){var stage=STAGES.get(state);return stage!=null&&stage.wet;}
    boolean randomTick(int state,BlockPos at){
        var stage=STAGES.get(state);if(stage==null)return false;
        // Stage 3 in water is the unsupported ghastling birth branch; do not
        // originate a timer for a hatch that has no resident owner yet.
        if((stage.wet&&stage.hydration<3||!stage.wet&&stage.hydration>0)&&!world.hasBlockTick(kind.applyAsInt(state),at))
            world.scheduleBlock(kind.applyAsInt(state),at,5000,0);
        return true;
    }
    boolean scheduled(int state,BlockPos at)throws IOException{
        var stage=STAGES.get(state);if(stage==null)return false;
        if(state==stage.next)return true;
        world.replaceDriedGhastStage(at,state,stage.next,
                stage.wet?()->fluids.stockSound(at,"minecraft:block.dried_ghast.transition",1f,1f):null,
                ()->vibrations.changed(at,state,stage.next));
        return true;
    }
}
