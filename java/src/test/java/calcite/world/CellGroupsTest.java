package calcite.world;

import calcite.wire.NbtCodec.StringTag;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import java.util.zip.GZIPInputStream;

public final class CellGroupsTest {
    private static final ChunkProperties P=ChunkProperties.vanilla26_4_1();

    public static void main(String[] args)throws Exception{
        byte[] conductor;
        try(var in=new GZIPInputStream(Objects.requireNonNull(CellGroupsTest.class.getResourceAsStream("resident-conductors-26.4.1.bin.gz")))){
            conductor=in.readAllBytes();
        }
        var chunk=new WorldChunk(-64,2,P);
        int checks=0;
        for(int state=0;state<P.stateCount();state++){
            chunk.restoreSection(-64,new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,P.stateCount(),state),null);
            int expected=P.air(state)?0:BlockEntityStates.hasBlockEntity(state)?-1:conducts(conductor,state)?1:0;
            boolean ticks=!P.air(state)&&(P.ticking(state)||P.fluid(state)&&P.tickingFluid(state));
            if(chunk.knownConductor(15,-49,15)!=expected||chunk.mayRandomTick(15,-49,15)!=ticks)
                throw new AssertionError("uniform state "+state);
            checks++;
        }
        int stone=state("stone"),wheat=state("wheat"),chest=state("chest"),air=0;
        if(!P.ticking(wheat)||!BlockEntityStates.hasBlockEntity(chest))throw new AssertionError("wrong stock fixture");
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,P.stateCount(),stone);
        for(int x=0;x<16;x++)for(int z=0;z<4;z++)palette.set(x,0,z,air);
        palette.set(1,2,4,wheat);
        palette.set(1,3,8,chest);
        chunk.restoreSection(-64,palette,null);
        if(chunk.knownConductor(15,-64,3)!=0||chunk.knownConductor(0,-64,4)!=1
                ||chunk.knownConductor(15,-61,9)!=-1||chunk.mayRandomTick(0,-62,3)||!chunk.mayRandomTick(15,-62,4))
            throw new AssertionError("exact initial groups");
        chunk.setBlock(1,-64,0,stone);
        chunk.setBlock(1,-64,4,air);
        if(chunk.knownConductor(15,-64,3)!=-1||chunk.knownConductor(0,-64,4)!=-1)
            throw new AssertionError("edit left certainty");
        chunk.setBlock(1,-63,2,wheat);
        if(!chunk.mayRandomTick(15,-63,0))throw new AssertionError("edit failed to add tick bit");
        chunk.setBlock(1,-63,2,stone);
        if(!chunk.mayRandomTick(15,-63,0))throw new AssertionError("conservative stale bit unexpectedly cleared");
        chunk.recount();
        if(chunk.mayRandomTick(15,-63,0))throw new AssertionError("recount retained stale bit");

        var rng=new Random(1590);
        var custom=P.withAppendedStates(List.of(new ChunkProperties.CustomState(false,true,false,false,true)));
        var mixed=new WorldChunk(-64,2,custom);
        for(int i=0;i<10000;i++){
            int x=rng.nextInt(16),y=-64+rng.nextInt(32),z=rng.nextInt(16);
            int value=switch(rng.nextInt(6)){case 0->air;case 1->stone;case 2->wheat;case 3->chest;case 4->P.stateCount();default->rng.nextInt(P.stateCount());};
            mixed.setBlock(x,y,z,value);
            if(i%257==0)mixed.recount();
            int actual=mixed.block(x,y,z),hint=mixed.knownConductor(x,y,z);
            if(actual>=P.stateCount()&&hint!=-1||actual<P.stateCount()&&BlockEntityStates.hasBlockEntity(actual)&&hint!=-1
                    ||hint>=0&&hint!=(conducts(conductor,actual)?1:0)
                    ||(custom.ticking(actual)||custom.tickingFluid(actual))&&!mixed.mayRandomTick(x,y,z))
                throw new AssertionError("unsafe hint after write "+i+" state "+actual+" hint "+hint);
            checks++;
        }
        // Reading or recounting hints has no effect on encoded sections or any height words.
        byte[] bytes=mixed.writeSections();
        var heights=Arrays.stream(WorldChunk.Heightmap.values()).map(mixed::heightWords).toArray(long[][]::new);
        mixed.recount();
        for(int y=-64;y<-32;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
            mixed.knownConductor(x,y,z);mixed.mayRandomTick(x,y,z);
        }
        if(!Arrays.equals(bytes,mixed.writeSections())||
                !Arrays.deepEquals(heights,Arrays.stream(WorldChunk.Heightmap.values()).map(mixed::heightWords).toArray(long[][]::new)))
            throw new AssertionError("hints changed save data");
        System.out.println("cell groups: "+checks+" stock/custom checks, mixed/water/dynamic, edits/recount/section bytes exact");
    }
    private static boolean conducts(byte[] values,int state){return state>=0&&state<P.stateCount()&&(values[state>>>3]&(1<<(state&7)))!=0;}
    static int state(String name){return VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:"+name));}
}
