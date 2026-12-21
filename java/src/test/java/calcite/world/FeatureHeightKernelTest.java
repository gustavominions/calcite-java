package calcite.world;

import java.util.Arrays;
import java.util.List;
import java.util.Random;

import static calcite.world.WorldChunk.Heightmap.*;

public final class FeatureHeightKernelTest {
    private static final WorldChunk.Heightmap[] KINDS={WORLD_SURFACE,OCEAN_FLOOR,MOTION_BLOCKING,MOTION_BLOCKING_NO_LEAVES};
    private static final ChunkProperties PROP=ChunkProperties.vanilla26_4_1();

    public static void main(String[] args) {
        for(int id=0;id<PROP.stateCount();id++)
            if(PROP.air(id)&&PROP.heightMask(id)!=0) throw new AssertionError("air participates in stock heightmaps "+id);
        var level=new NoiseTerrain.Level(-64,384);
        int[] blocks=new int[level.height()*256], base=new int[256];
        int[] states={id("air"),id("cave_air"),id("void_air"),id("stone"),id("water"),id("oak_leaves")};
        var random=new Random(821);
        for(int scenario=0;scenario<12;scenario++) {
            Arrays.fill(blocks,states[scenario%3]);
            Arrays.fill(base,level.minY());
            for(int i=0;i<456;i++) blocks[random.nextInt(128*256)]=states[random.nextInt(states.length)];
            var proto=new NoiseTerrain.Chunk(level,blocks,base,base,
                    java.util.Collections.nCopies(level.height()>>4,List.of()));
            var copy=new FeatureRegion.Chunk(proto);
            // Prime only one heightmap in alternating trials; the next write
            // must handle both the already-cached and still-missing kinds.
            if((scenario&1)==0) check(copy,blocks,level,KINDS[scenario%4],0,0,false);
            for(int i=0;i<350;i++) {
                int x=random.nextInt(16), z=random.nextInt(16), y=random.nextInt(level.minY(),level.topExclusive());
                var at=new FeatureRegion.Pos(x,y,z);
                int v=states[random.nextInt(states.length)], index=((y-level.minY())<<8)|(z<<4)|x;
                int before=blocks[index];
                copy.store(at,v);
                if(proto.state(x,y,z)!=before) throw new AssertionError("feature work changed the source");
                blocks[index]=v;
                copy.update(at,v);
                for(var k:KINDS) {
                    check(copy,blocks,level,k,x,z,(i&1)==0);
                    check(copy,blocks,level,k,random.nextInt(16),random.nextInt(16),false);
                }
            }
        }
        System.out.println("height kernel: 33,600 exact height queries after 4,200 edits");
    }

    private static int id(String path) {
        return VanillaWorldRegistries.v26_4_1().blockStates().decode(new calcite.wire.NbtCodec.StringTag("minecraft:"+path));
    }
    private static void check(FeatureRegion.Chunk c,int[] b,NoiseTerrain.Level level,WorldChunk.Heightmap k,int x,int z,boolean peek) {
        int y=level.topExclusive()-1, at=(z<<4)|x;
        while(y>=level.minY()&&!PROP.height(b[((y-level.minY())<<8)|at],k.mask())) y--;
        int actual=peek?c.peek(k,x,z):c.height(k,x,z);
        if(actual!=y+1) throw new AssertionError(k+" at "+x+","+z+": "+actual+" != "+(y+1));
    }
}
