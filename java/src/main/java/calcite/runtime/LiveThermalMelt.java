package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.StringTag;
import calcite.world.LightStates;
import calcite.world.VanillaWorldRegistries;
import java.io.IOException;
import java.util.Objects;
import java.util.function.ObjIntConsumer;
import java.util.random.RandomGenerator;

/** Stock ice and snow layer random melt, not scheduled frosted/brittle ice. */
final class LiveThermalMelt {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int ICE=R.blockStates().decode(new StringTag("minecraft:ice")),
            WATER=R.blockStates().decode(new StringTag("minecraft:water")),
            SNOW=R.blockTypeId("minecraft:snow");
    @FunctionalInterface interface SnowRemoval { boolean remove(BlockPos pos,int state,RandomGenerator random); }
    private final TicketedStockLevel level;
    private final LivePlayWorld world;
    private final boolean evaporates;
    private final SnowRemoval snow;
    private final ObjIntConsumer<BlockPos> waterChanged;
    @FunctionalInterface interface IceVibrations{
        LiveSavedVibrations.Candidate prepare(BlockPos pos,int before,int after);
    }
    private IceVibrations iceVibrations;
    @FunctionalInterface interface SnowReceipt {boolean remove(BlockPos pos,int state,RandomGenerator random,Runnable after);}
    @FunctionalInterface interface SnowVibrations {void melted(BlockPos pos,int before);}
    private SnowReceipt snowReceipt;
    private SnowVibrations snowVibrations;
    void snowReceipt(SnowReceipt removal,SnowVibrations output){snowReceipt=Objects.requireNonNull(removal);snowVibrations=Objects.requireNonNull(output);}
    static boolean validSnowMelt(int before,int after){return before>=0&&before<R.blockStates().size()&&R.blockType(before)==SNOW&&after==0;}
    static boolean snowMeltReady(int light){return light>11;}
    void iceVibrations(IceVibrations output){iceVibrations=Objects.requireNonNull(output);}
    static boolean iceMeltReady(int blockLight,int dampening){return blockLight>11-dampening;}
    static boolean validIceMelt(int before,int after){return before==ICE&&(after==0||after==WATER);}

    LiveThermalMelt(TicketedStockLevel level,LivePlayWorld world,boolean evaporates,SnowRemoval snow,
                    ObjIntConsumer<BlockPos> waterChanged){
        this.level=Objects.requireNonNull(level);this.world=Objects.requireNonNull(world);
        this.evaporates=evaporates;this.snow=Objects.requireNonNull(snow);
        this.waterChanged=Objects.requireNonNull(waterChanged);
    }
    boolean tick(int state,BlockPos pos,RandomGenerator random)throws IOException{
        if(state==ICE){
            if(!iceMeltReady(level.light(pos,false),LightStates.vanilla26_4_1().dampening(state)))return true;
            int next=evaporates?0:WATER;
            if(iceVibrations==null){
                if(world.replace(pos,next,3).isPresent()&&!evaporates)waterChanged.accept(pos,WATER);
            }else world.replaceThermalIce(pos,state,next,()->iceVibrations.prepare(pos,state,next),
                    evaporates?null:()->waterChanged.accept(pos,WATER));
            return true;
        }
        if(R.blockType(state)!=SNOW)return false;
        if(snowMeltReady(level.light(pos,false))){
            if(snowReceipt!=null)snowReceipt.remove(pos,state,random,()->snowVibrations.melted(pos,state));
            else snow.remove(pos,state,random);
        }
        return true;
    }
}
