package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.VanillaWorldRegistries;
import java.io.IOException;
import java.util.*;
import java.util.function.DoubleSupplier;
import java.util.random.RandomGenerator;

/** Native bounded stock turtle egg pre-hatch cracking, not baby turtle births. */
final class LiveTurtleEggs {
    private record Stage(int hatch,int next){}
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final Set<Integer> SAND=Set.of(state("sand"),state("red_sand"),state("suspicious_sand"));
    private static int state(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static int egg(int eggs,int hatch){var properties=new CompoundTag(Map.of("eggs",new StringTag(Integer.toString(eggs)),"hatch",new StringTag(Integer.toString(hatch))));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:turtle_egg"),"properties",properties)));}
    private static Map<Integer,Stage> stages(){var states=new HashMap<Integer,Stage>();for(int eggs=1;eggs<=4;eggs++)for(int hatch=0;hatch<3;hatch++)states.put(egg(eggs,hatch),new Stage(hatch,egg(eggs,Math.min(2,hatch+1))));
        if(states.size()!=12)throw new IllegalStateException("stock turtle egg states");return Map.copyOf(states);}
    private static final Map<Integer,Stage> STAGES=stages();
    @FunctionalInterface interface Changed{void changed(BlockPos at,int before,int after);}
    private final LivePlayWorld world;
    private final LiveFluidWorld fluids;
    private DoubleSupplier chance=()->0;
    private Changed vibrations=(p,b,n)->{};
    LiveTurtleEggs(LivePlayWorld world,LiveFluidWorld fluids){this.world=Objects.requireNonNull(world);this.fluids=Objects.requireNonNull(fluids);}
    void clock(DoubleSupplier chance){this.chance=Objects.requireNonNull(chance);}
    void vibrations(Changed output){vibrations=Objects.requireNonNull(output);}
    static boolean valid(int before,int after){var stage=STAGES.get(before);return stage!=null&&before!=after&&stage.next==after;}
    boolean tick(int state,BlockPos at,RandomGenerator random)throws IOException{
        var stage=STAGES.get(state);if(stage==null)return false;
        // The hatch-2 birth branch is deliberately not admitted.
        if(stage.hatch==2)return true;
        float value=(float)chance.getAsDouble();
        if(!(value>0&&value<=1&&random.nextFloat()<value))return true;
        var below=world.state(at.offset(0,-1,0));if(below.isEmpty()||!SAND.contains(below.getAsInt()))return true;
        float pitch=.9f+random.nextFloat()*.2f;
        world.replaceTurtleEggCrack(at,state,stage.next,()->{
            fluids.stockSound(at,"minecraft:entity.turtle.egg_crack",.7f,pitch);
            // Same-block onPlace runs for TurtleEggBlock on sand inside the setter.
            fluids.event(at,2012,15);
        },()->vibrations.changed(at,state,stage.next));
        return true;
    }
}
