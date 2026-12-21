package calcite.world;
import calcite.world.SavedChunkFeed.LoadedChunk;
import java.security.MessageDigest;
import java.util.*;

public final class ChunkNbtProjectBench {
    static volatile byte[][] sink;
    public static void main(String[] args) throws Exception {
        var p = new ChunkPos(-4, 6);
        var props = ChunkProperties.vanilla26_4_1();
        var world = new WorldChunk(-64, 24, props);
        var original = ChunkNbtDocument.createFull(p, -4);
        var dirty = new HashSet<Integer>();
        for (int s=-4;s<20;s++) {
            original = original.withSection(ChunkSectionNbt.create(s));
            dirty.add(s);
        }
        for (int s=-4;s<20;s+=4)
            for(int i=0;i<90;i++) world.setBlock(i&15,s*16+(i>>6),i>>4&15,1+(i&3));
        var chunk=new LoadedChunk(p,world,List.of(),List.of(),List.of(),Set.of(),original,"fixture");
        var digest=MessageDigest.getInstance("SHA-256");
        var bean = java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
        boolean allocation = args.length > 0 && args[0].equals("allocation");
        for(int round=0;round<14;round++){
            var result=new byte[256][];
            long start = allocation ? bean.getCurrentThreadAllocatedBytes() : System.nanoTime();
            for(int i=0;i<result.length;i++) result[i]=SavedWorldWritePlan.prepare(chunk,Set.of(),dirty,null,false).binary();
            long elapsed = (allocation ? bean.getCurrentThreadAllocatedBytes() : System.nanoTime()) - start;
            sink=result;
            digest.update(result[round]);
            if(round>=6) System.out.println(elapsed/(result.length*(allocation ? 1d : 1000d)));
        }
        System.out.println(HexFormat.of().formatHex(digest.digest()));
    }
}
