package calcite.world;
import java.util.*;
import java.security.*;
import java.nio.ByteBuffer;
import java.lang.management.ManagementFactory;
public final class HeightmapPrimeBench {
    static final Set<WorldChunk.Heightmap> ALL=EnumSet.allOf(WorldChunk.Heightmap.class);
    public static void main(String[] args)throws Exception{
        var md=MessageDigest.getInstance("SHA-256");var cases=new WorldChunk[4];
        for(int i=0;i<cases.length;i++){
            var c=HeightmapPrimeTest.make(24,i);cases[i]=c;
            c.primeHeightmaps(ALL);
            for(var kind:WorldChunk.Heightmap.values())for(long word:c.heightWords(kind))
                md.update(ByteBuffer.allocate(8).putLong(word).array());
            md.update(c.writeSections());
        }
        System.out.println("exact="+HexFormat.of().formatHex(md.digest()));
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();bean.setThreadAllocatedMemoryEnabled(true);
        long tid=Thread.currentThread().threadId();
        for(int mode=0;mode<cases.length;mode++){
            var c=cases[mode];
            for(int i=0;i<50;i++)c.primeHeightmaps(ALL);
            long[] times=new long[9],alloc=new long[9];
            int count=128;
            for(int i=0;i<9;i++){
                long t=System.nanoTime(), before=bean.getThreadAllocatedBytes(tid);
                for(int j=0;j<count;j++)c.primeHeightmaps(ALL);
                times[i]=(System.nanoTime()-t)/count;alloc[i]=(bean.getThreadAllocatedBytes(tid)-before)/count;
            }
            Arrays.sort(times);Arrays.sort(alloc);
            System.out.println("mode="+mode+" median_ns="+times[4]+" median_alloc="+alloc[4]);
        }
    }
}
