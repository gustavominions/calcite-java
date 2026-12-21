package calcite.world;

import java.util.List;

import static calcite.world.WorldChunk.Heightmap.*;

public final class FeatureHeightKernelBench {
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(-64,384);
    private static final WorldChunk.Heightmap[] KINDS={WORLD_SURFACE,OCEAN_FLOOR,MOTION_BLOCKING,MOTION_BLOCKING_NO_LEAVES};
    private static volatile long witness;

    public static void main(String[] args) {
        var bean=(com.sun.management.ThreadMXBean)java.lang.management.ManagementFactory.getThreadMXBean();
        int stone=id("stone"), water=id("water"), leaves=id("oak_leaves"), caveAir=id("cave_air");
        var chunks=new NoiseTerrain.Chunk[16];
        for(int variant=0;variant<chunks.length;variant++) {
            var blocks=new int[LEVEL.height()*256];
            int[] heights=new int[256];
            for(int c=0;c<256;c++) {
                int y=60+((c*19+variant*31)&31)-9;
                for(int dy=0;dy<y-LEVEL.minY();dy++) blocks[(dy<<8)|c]=dy%19==0?caveAir:stone;
                blocks[((y-LEVEL.minY())<<8)|c]=c%3==0?water:leaves;
                heights[c]=y+1;
            }
            chunks[variant]=new NoiseTerrain.Chunk(LEVEL,blocks,heights,heights,
                    java.util.Collections.nCopies(LEVEL.height()>>4,List.of()));
        }
        for(int round=-8;round<12;round++) {
            long count=0,t0=bean.getCurrentThreadCpuTime(),wall0=System.nanoTime();
            for(int i=0;i<192;i++) {
                var chunk=new FeatureRegion.Chunk(chunks[i&15]);
                var p=new FeatureRegion.Pos(i&15,88,(i>>4)&15);
                chunk.store(p,stone);
                chunk.update(p,stone);
                for(int x=0;x<16;x++)for(int z=0;z<16;z++)for(var kind:KINDS)
                    count=count*31+chunk.height(kind,x,z);
            }
            long wall=System.nanoTime()-wall0,time=bean.getCurrentThreadCpuTime()-t0;
            witness=count;
            if(round>=0)System.out.println(round+","+time+","+wall+","+witness);
        }
    }

    private static int id(String path) {
        return VanillaWorldRegistries.v26_4_1().blockStates().decode(new calcite.wire.NbtCodec.StringTag("minecraft:"+path));
    }
}
