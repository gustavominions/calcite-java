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
    private static boolean survives(int from,int above,Plot plot){
        return above==0||above==SNOW_ONE||plot.fluidAmount(above)!=8&&dampening(from,above)<15;
    }
    interface Plot{
        int state(BlockPos p);
        boolean inHeight(int y);
        boolean bright(BlockPos p);
        boolean flatAround();
        int flatRow(int y);
        int fluidAmount(int state);
        boolean water(int state);
        void write(BlockPos p,int state)throws IOException;
    }
    /** Native flat no-target cut; an unproved/mixed row falls through. */
    private static boolean flatNoTarget(int spreading,int y,Plot plot){
        for(int ty=y-3;ty<=y+1;ty++){
            int target=plot.flatRow(ty);
            if(target<0)return false;
            if(target==DIRT){
                int above=plot.flatRow(ty+1);
                if(above<0||survives(spreading,above,plot)&&!plot.water(above))return false;
            }
        }
        return true;
    }
    static boolean tickSource(int state,BlockPos at,Plot plot,RandomGenerator random)throws IOException{
        boolean grass=state==GRASS||state==GRASS_SNOW,mycelium=state==MYCELIUM||state==MYCELIUM_SNOW;
        boolean nylium=state==CRIMSON||state==WARPED;
        if(!grass&&!mycelium&&!nylium)return false;
        var skyAt=at.offset(0,1,0);
        int above=plot.state(skyAt);
        if(above<0)return true;
        if(nylium){
            if(dampening(state,above)>=15)plot.write(at,NETHERRACK);
            return true;
        }
        if(!survives(state,above,plot)){
            plot.write(at,DIRT);
            return true;
        }
        if(!plot.bright(skyAt))return true;
        int plain=grass?GRASS:MYCELIUM,covered=grass?GRASS_SNOW:MYCELIUM_SNOW;
        int lx=at.x()&15,lz=at.z()&15;
        if(lx>=1&&lx<=14&&lz>=1&&lz<=14&&plot.flatAround()&&flatNoTarget(plain,at.y(),plot)){
            // Native consumes precisely the same four x/y/z attempts while
            // avoiding coordinate/state reads when no row can propagate.
            for(int i=0;i<4;i++){random.nextInt(3);random.nextInt(5);random.nextInt(3);}
            return true;
        }
        for(int i=0;i<4;i++){
            var target=at.offset(random.nextInt(3)-1,random.nextInt(5)-3,random.nextInt(3)-1);
            if(!plot.inHeight(target.y())||plot.state(target)!=DIRT)continue;
            int top=plot.state(target.offset(0,1,0));
            if(top<0||!survives(plain,top,plot)||plot.water(top))continue;
            plot.write(target,snowCover(top)?covered:plain);
        }
        return true;
    }
    static boolean tick(int state,BlockPos at,TicketedStockLevel level,LivePlayWorld world,
                        LiveFluidWorld fluids,boolean sky,IntSupplier skyDarken,RandomGenerator random)throws IOException{
        if(state!=GRASS&&state!=GRASS_SNOW&&state!=MYCELIUM&&state!=MYCELIUM_SNOW&&state!=CRIMSON&&state!=WARPED)return false;
        var pos=new ChunkPos(at.x()>>4,at.z()>>4);
        var chunk=level.editable(pos);
        if(chunk.isEmpty())return true;
        var column=chunk.get().world();
        int min=column.minY(),max=column.maxYExclusive();
        return tickSource(state,at,new Plot(){
            public int state(BlockPos p){return read(world,p,min,max);}
            public boolean inHeight(int y){return y>=min&&y<max;}
            public boolean bright(BlockPos p){return Math.max(level.light(p,false),sky?level.light(p,true)-skyDarken.getAsInt():0)>=9;}
            public boolean flatAround(){return level.dryFlatAround(pos);}
            public int flatRow(int y){return inHeight(y)?column.stockUniformRow(y):0;}
            public int fluidAmount(int s){return fluids.liquid(s).amount();}
            public boolean water(int s){return fluids.liquid(s).id()==fluids.waterFluid();}
            public void write(BlockPos p,int s)throws IOException{world.replace(p,s,3);}
        },random);
    }
    private static int read(LivePlayWorld world,BlockPos p,int min,int max){
        return p.y()<min||p.y()>=max?0:world.state(p).orElse(-1);
    }
}
