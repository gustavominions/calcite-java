package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.util.Map;
import java.util.function.IntSupplier;
import java.util.random.RandomGenerator;

/** Stock SpreadingSnowyBlock and NyliumBlock random ticks. */
final class LiveTerrainSpread {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final LightStates LIGHT=LightStates.vanilla26_4_1();
    private static final int GRASS=state("grass_block"),GRASS_SNOW=snowy("grass_block"),
            MYCELIUM=state("mycelium"),MYCELIUM_SNOW=snowy("mycelium"),
            CRIMSON=state("crimson_nylium"),WARPED=state("warped_nylium"),
            DIRT=state("dirt"),NETHERRACK=state("netherrack"),
            SNOW_ONE=state("snow"),SNOW=R.blockTypeId("minecraft:snow"),
            SNOW_BLOCK=state("snow_block"),POWDER_SNOW=state("powder_snow");
    private LiveTerrainSpread(){}
    private static int state(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static int snowy(String name){
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),
                "properties",new CompoundTag(Map.of("snowy",new StringTag("true"))))));
    }
    private static boolean snowCover(int state){
        return state==SNOW_BLOCK||state==POWDER_SNOW||R.blockType(state)==SNOW;
    }
    private static int dampening(int from,int to){
        return LIGHT.occluded(from,to,Direction.UP.ordinal())?16:LIGHT.dampening(to);
    }
    private static boolean survives(int from,int above,LiveFluidWorld fluids){
        return above==0||above==SNOW_ONE||fluids.liquid(above).amount()!=8&&dampening(from,above)<15;
    }
    static boolean tick(int state,BlockPos at,TicketedStockLevel level,LivePlayWorld world,
                        LiveFluidWorld fluids,boolean sky,IntSupplier skyDarken,RandomGenerator random)throws IOException{
        boolean grass=state==GRASS||state==GRASS_SNOW,mycelium=state==MYCELIUM||state==MYCELIUM_SNOW;
        boolean nylium=state==CRIMSON||state==WARPED;
        if(!grass&&!mycelium&&!nylium)return false;
        var chunk=level.editable(new ChunkPos(at.x()>>4,at.z()>>4));
        if(chunk.isEmpty())return true;
        int min=chunk.get().world().minY(),max=chunk.get().world().maxYExclusive();
        var skyAt=at.offset(0,1,0);
        int above=read(world,skyAt,min,max);
        if(above<0)return true;
        if(nylium){
            if(dampening(state,above)>=15)world.replace(at,NETHERRACK,3);
            return true;
        }
        if(!survives(state,above,fluids)){
            world.replace(at,DIRT,3);
            return true;
        }
        if(Math.max(level.light(skyAt,false),sky?level.light(skyAt,true)-skyDarken.getAsInt():0)<9)return true;
        int plain=grass?GRASS:MYCELIUM,covered=grass?GRASS_SNOW:MYCELIUM_SNOW;
        for(int i=0;i<4;i++){
            // Native draws x, y then z, even if the previous try spread or this target is dirt-free.
            var target=at.offset(random.nextInt(3)-1,random.nextInt(5)-3,random.nextInt(3)-1);
            if(target.y()<min||target.y()>=max||read(world,target,min,max)!=DIRT)continue;
            int top=read(world,target.offset(0,1,0),min,max);
            if(top<0||!survives(plain,top,fluids)||fluids.liquid(top).id()==fluids.waterFluid())continue;
            world.replace(target,snowCover(top)?covered:plain,3);
        }
        return true;
    }
    private static int read(LivePlayWorld world,BlockPos p,int min,int max){
        return p.y()<min||p.y()>=max?0:world.state(p).orElse(-1);
    }
}
