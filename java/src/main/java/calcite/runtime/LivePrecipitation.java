package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.world.VanillaWorldRegistries;
import calcite.world.WorldChunk;
import java.io.IOException;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;
import java.util.random.RandomGenerator;

/** Stock water freezing and cauldron precipitation in a currently held column. */
final class LivePrecipitation {
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final int WATER=state("water"),ICE=state("ice"),EMPTY=state("cauldron"),SNOW=state("snow");
    private static final int[][] LAYERS={layers("water_cauldron"),layers("powder_snow_cauldron")};
    private static final int[][] SIDES={{-1,0},{1,0},{0,-1},{0,1}};
    private final TicketedStockLevel level;
    private final LivePlayWorld world;
    private final LiveFluidWorld fluids;
    private final StockSpawnSettings climate;
    private final int sea;
    private final BooleanSupplier raining;
    private final IntSupplier maxSnow;
    private boolean stockReads;
    void stockReadReceipts(){stockReads=true;}
    /** Native Level.precipitate_resolved shares the four FULL/BIOMES slots.
     * Never convert a weather sample to an independent holder request. */
    private final class Reads {
        final NativeResidentChunkReads.Plan plan = new NativeResidentChunkReads.Plan(
                key -> level.fullResidencyOrder(calcite.world.ChunkPos.unpack(key)));
        boolean complete=true;
        boolean finish(){return complete&&level.acceptResidentReads(plan);}
    }
    @FunctionalInterface interface CauldronVibrations {void filled(BlockPos pos,int before,int after);}
    private CauldronVibrations cauldronVibrations=(p,b,a)->{};
    void cauldronVibrations(CauldronVibrations output){cauldronVibrations=java.util.Objects.requireNonNull(output);}

    LivePrecipitation(TicketedStockLevel level,LivePlayWorld world,LiveFluidWorld fluids,
                      StockSpawnSettings climate,int sea,BooleanSupplier raining,IntSupplier maxSnow){
        this.level=level;this.world=world;this.fluids=fluids;this.climate=climate;this.sea=sea;this.raining=raining;this.maxSnow=maxSnow;
    }

    private static int state(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static int[] layers(String name){
        var out=new int[3];
        for(int i=0;i<3;i++)out[i]=REG.blockStates().decode(new CompoundTag(Map.of(
                "id",new StringTag("minecraft:"+name),"properties",new CompoundTag(Map.of("level",new StringTag(Integer.toString(i+1)))))));
        return out;
    }

    static boolean handles(float draw,boolean snow){return draw<(snow?.1f:.05f);}
    static boolean validFill(int before,int after){
        for(var layers:LAYERS){
            if(before==EMPTY&&after==layers[0])return true;
            for(int i=0;i<2;i++)if(before==layers[i]&&after==layers[i+1])return true;
        }
        return false;
    }
    private void fill(BlockPos pos,int before,int after)throws IOException{
        world.replacePrecipitatedCauldron(pos,before,after,()->cauldronVibrations.filled(pos,before,after));
    }
    void tick(int x,int z,RandomGenerator random)throws IOException{
        if(stockReads&&world.stablePassiveSupport()){
            var cut=level.precipitationBody(x,z);
            if(cut.isPresent()&&tickResolved(x,z,cut.orElseThrow(),random))return;
        }
        tickScalar(x,z,random);
    }

    // Native Level.precipitate_resolved: the held surface and BIOMES are
    // resolved together, with the same four-slot FULL/BIOMES read sequence.
    // Only a confirmed warm source bypasses its redundant block read.
    // All cold state queries and any edits/callbacks stay on the original owner.
    private boolean tickResolved(int x,int z,TicketedStockChunks.PrecipitationBody body,RandomGenerator random)throws IOException{
        int top=body.top();
        var below=new BlockPos(x,top-1,z);
        if(below.y()<body.minY()||below.y()>=body.maxY()||!level.currentPrecipitationBody(body))return false;
        var sample=new BlockPos(x,Math.clamp(top,body.minY(),body.maxY()-1),z);
        var reads=new Reads();
        reads.plan.load(sample);
        reads.plan.biome(sample);
        String biome=((StringTag)REG.biomes().encode(body.biome())).value();
        var temp=climate.precipitationTemperature(biome,x,below.y(),z,sea);
        if(temp.isEmpty())return false;
        boolean cold=temp.orElseThrow()<.15f;
        if(!level.currentPrecipitationBody(body))return false;
        if(!cold){
            // No state read or mutation is necessary when should_freeze is
            // known false. Commit FULL/BIOMES before the unchanged rain callback.
            if(!reads.finish())return false;
            level.resolvedPrecipitation(body);
            if(!raining.getAsBoolean()){level.clearWarmPrecipitation();return true;}
            if(climate.hasPrecipitation(biome))tickWet(x,z,top,body.maxY(),biome,false,below,random);
            return true;
        }
        var before=world.state(below);
        if(before.isEmpty())return false;
        boolean freezes=before.getAsInt()==WATER&&level.light(below,false)<10&&exposedWater(below,reads);
        reads.finish();
        level.resolvedPrecipitation(body);
        if(freezes)world.replace(below,ICE,3);
        if(raining.getAsBoolean()&&climate.hasPrecipitation(biome))tickWet(x,z,top,body.maxY(),biome,true,below,random);
        return true;
    }

    private void tickScalar(int x,int z,RandomGenerator random)throws IOException{
        var held=level.editable(new calcite.world.ChunkPos(x>>4,z>>4));
        if(held.isEmpty())return;
        var column=held.orElseThrow().world();
        int top=column.height(WorldChunk.Heightmap.MOTION_BLOCKING,x&15,z&15);
        var below=new BlockPos(x,top-1,z);
        if(below.y()<column.minY()||below.y()>=column.maxYExclusive())return;
        var sample=new BlockPos(x,Math.clamp(top,column.minY(),column.maxYExclusive()-1),z);
        var reads=stockReads&&world.stablePassiveSupport()?new Reads():null;
        if(reads!=null){
            reads.plan.load(sample); // Level.ask_chunk before surface lookup
            reads.plan.biome(sample); // biome_at's block-local BIOMES, not the zoomed neighbour
        }
        var biome=level.biome(sample);
        if(biome.isEmpty())return;
        var temp=climate.precipitationTemperature(biome.orElseThrow(),x,below.y(),z,sea);
        if(temp.isEmpty())return;
        boolean cold=temp.orElseThrow()<.15f;
        var before=world.state(below);
        if(before.isEmpty())return;
        // The native cold source check asks FULL once (the first slot
        // remains held), then checks neighbours west/east/north/south
        // and short-circuits on nonwater. Qualify the existing physical
        // fallback too, without inventing a read for any missing column.
        boolean freezes=cold&&before.getAsInt()==WATER&&level.light(below,false)<10&&exposedWater(below,reads);
        if(reads!=null)reads.finish(); // before any physical save
        if(freezes)world.replace(below,ICE,3);
        if(!raining.getAsBoolean()||!climate.hasPrecipitation(biome.orElseThrow()))return;
        tickWet(x,z,top,column.maxYExclusive(),biome.orElseThrow(),cold,below,random);
    }

    private void tickWet(int x,int z,int top,int maxY,String biome,boolean cold,BlockPos below,RandomGenerator random)throws IOException{
        // First snow layer has no collision push. Higher layers need the native
        // slab-displacement owner and are deliberately not admitted here.
        if(maxSnow.getAsInt()>0&&top<maxY){
            var at=new BlockPos(x,top,z);
            var above=world.state(at);
            var support=world.state(below);
            var aboveTemp=climate.precipitationTemperature(biome,x,top,z,sea);
            if(above.isPresent()&&fluids.air(above.getAsInt())&&support.isPresent()
                    &&aboveTemp.isPresent()&&aboveTemp.orElseThrow()<.15f&&level.light(at,false)<10
                    &&fluids.snowSupport(below,support.getAsInt()))world.replace(at,SNOW,3);
        }
        int state=world.state(below).orElse(0),kind=cold?1:0;
        if(state==EMPTY){
            if(handles(random.nextFloat(),cold))fill(below,state,LAYERS[kind][0]);
            return;
        }
        for(int k=0;k<2;k++)for(int i=0;i<3;i++)if(state==LAYERS[k][i]){
            if(handles(random.nextFloat(),cold)&&kind==k&&i<2)
                fill(below,state,LAYERS[k][i+1]);
            return;
        }
    }

    private boolean exposedWater(BlockPos pos,Reads reads){
        boolean surrounded=true;
        for(var d:SIDES){
            var at=pos.offset(d[0],0,d[1]);
            var neighbor=world.state(at);
            // Native obtains a FULL neighbor. Do not invent air for an unheld column.
            // Java already validates all four physical neighbours; the trailing
            // validation after first air is not a native cache request.
            if(neighbor.isEmpty()){if(reads!=null)reads.complete=false;return false;}
            if(reads!=null&&surrounded)reads.plan.load(at);
            if(fluids.liquid(neighbor.getAsInt()).id()!=fluids.waterFluid())surrounded=false;
        }
        return !surrounded;
    }
}
