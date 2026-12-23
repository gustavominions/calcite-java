package calcite.world;
import java.util.*;
import java.security.*;
import java.nio.ByteBuffer;
import java.lang.management.ManagementFactory;
public final class LightReadCacheBench {
    static final ChunkPos CENTER=new ChunkPos(0,0);
    static Map<ChunkPos,WorldChunk> make(){
        var result=new LinkedHashMap<ChunkPos,WorldChunk>();
        for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++)result.put(new ChunkPos(x,z),new WorldChunk(-16,3,ChunkProperties.vanilla26_4_1()));
        var random=new Random(21);
        for(int i=0;i<180;i++){
            int x=random.nextInt(48)-16,y=random.nextInt(48)-16,z=random.nextInt(48)-16;
            result.get(new ChunkPos(x>>4,z>>4)).setBlock(x&15,y,z&15,i%3==0?9099:i%3==1?4926:1);
        }
        return result;
    }
    static long run(Map<ChunkPos,WorldChunk> columns,MessageDigest digest){
        var light=WorldLighting.initializeFreshNeighborhood(CENTER,columns,false);
        light.propagateChunk(CENTER);
        var result=light.runLightUpdates();
        long count=result.drainedEntries();
        if(digest!=null){
            digest.update(ByteBuffer.allocate(8).putLong(count).array());
            for(int y=-2;y<=2;y++)for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++){
                var layer=light.dataForPacket(false,new LightSectionTopology.Section(x,y,z));
                digest.update((byte)(layer.isPresent()?1:0));
                layer.ifPresent(l->digest.update(l.toBytes()));
            }
        }
        return count;
    }
    public static void main(String[] args)throws Exception{
        var columns=make();
        var digest=MessageDigest.getInstance("SHA-256");long work=run(columns,digest);
        System.out.println("exact="+HexFormat.of().formatHex(digest.digest())+" dequeued="+work);
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();bean.setThreadAllocatedMemoryEnabled(true);
        long tid=Thread.currentThread().threadId(), h=1;
        for(int i=0;i<4;i++)h=(h^run(columns,null))*0x100000001b3L;
        long[] times=new long[7],alloc=new long[7];
        for(int i=0;i<7;i++){
            long t=System.nanoTime(),before=bean.getThreadAllocatedBytes(tid);
            h=(h^run(columns,null))*0x100000001b3L;
            times[i]=System.nanoTime()-t;alloc[i]=bean.getThreadAllocatedBytes(tid)-before;
        }
        Arrays.sort(times);Arrays.sort(alloc);System.out.println("median_ns="+times[3]+" median_alloc="+alloc[3]+" checksum="+Long.toUnsignedString(h));
    }
}
