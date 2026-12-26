package calcite.runtime;

import calcite.game.FlowingFluid.Direction;
import calcite.world.VanillaWorldRegistries;
import calcite.wire.NbtCodec.*;
import java.util.*;
import java.util.function.*;

/** Stock FireBlock and SoulFireBlock neighbor shape/survival (not spread ticks). */
final class LiveFireShapes {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int FIRE=R.blockTypeId("minecraft:fire"),SOUL=R.blockStates().decode(new StringTag("minecraft:soul_fire"));
    private static final Set<Integer> SOUL_BASE=Set.of(R.blockTypeId("minecraft:soul_sand"),R.blockTypeId("minecraft:soul_soil"));
    private static final int[][] BY_AGE_MASK=new int[16][32];
    private static final Map<Integer,Integer> AGE=new HashMap<>();
    static{
        for(int age=0;age<16;age++)for(int mask=0;mask<32;mask++){
            var props=new HashMap<String,Tag>();props.put("age",new StringTag(""+age));
            for(int d=1;d<6;d++)props.put(Direction.values()[d].name().toLowerCase(Locale.ROOT),new StringTag(Boolean.toString((mask&(1<<(d-1)))!=0)));
            int state=R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:fire"),"properties",new CompoundTag(props))));
            BY_AGE_MASK[age][mask]=state;AGE.put(state,age);
        }
        if(AGE.size()!=512)throw new IllegalStateException("stock fire states");
    }
    private LiveFireShapes(){}
    static boolean handles(int state){return state==SOUL||R.blockType(state)==FIRE;}
    static boolean soulBase(int state){return state>=0&&SOUL_BASE.contains(R.blockType(state));}
    static int state(int age,int mask){return BY_AGE_MASK[age][mask];}
    static int soul(){return SOUL;}
    static int updated(int state,ToIntFunction<Direction> neighbor,IntSupplier sturdy,IntUnaryOperator fuel){
        int below=neighbor.applyAsInt(Direction.DOWN);
        if(below<0)return -1;
        if(state==SOUL)return soulBase(below)?state:0;
        int full=sturdy.getAsInt(),bottomFuel=fuel.applyAsInt(below);
        if(full<0)return -1;
        int mask=0;
        if(full==0&&bottomFuel==0){
            boolean unknown=false;
            for(int d=1;d<6;d++){
                int s=neighbor.applyAsInt(Direction.values()[d]);int result=s<0?-1:fuel.applyAsInt(s);
                if(result<0)unknown=true;else if(result>0)mask|=1<<(d-1);
            }
            if(unknown)return -1;
            if(mask==0)return 0;
        }else if(full==0&&bottomFuel<0)return -1;
        // Native survival precedes soul-fire selection even on soul sand.
        if(soulBase(below))return SOUL;
        return BY_AGE_MASK[AGE.get(state)][mask];
    }
}
