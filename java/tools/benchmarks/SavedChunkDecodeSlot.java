package calcite.world;

import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import java.security.MessageDigest;
import java.util.HexFormat;

/** Loads eight fixed FULL chunks using this class loader's production implementation. */
public final class SavedChunkDecodeSlot {
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final ThreadMXBean CPU=(ThreadMXBean)ManagementFactory.getThreadMXBean();
    private final ChunkNbtDocument[] docs=new ChunkNbtDocument[8];
    private volatile SavedChunkFeed.LoadedChunk sink;

    public SavedChunkDecodeSlot(boolean global)throws Exception {
        var names=VanillaWorldRegistries.v26_4_1();
        for(int i=0;i<docs.length;i++) {
            var doc=SavedChunkDecodeBench.fixture(i,names,global);
            docs[i]=ChunkNbtDocument.read(doc.bytes());
        }
    }
    public String digest()throws Exception {
        var sha=MessageDigest.getInstance("SHA-256");
        for(var doc:docs) sha.update(SavedChunkFeed.decodeStock(doc,BOUNDS).packet().encode());
        return HexFormat.of().formatHex(sha.digest());
    }
    public long[][] batch(int from,int count)throws Exception {
        long[] cpu=new long[count], wall=new long[count], bytes=new long[count];
        for(int i=0;i<count;i++){
            long b0=CPU.getCurrentThreadAllocatedBytes(), c0=CPU.getCurrentThreadCpuTime(), w0=System.nanoTime();
            sink=SavedChunkFeed.decodeStock(docs[(from+i)&7],BOUNDS);
            wall[i]=System.nanoTime()-w0;
            cpu[i]=CPU.getCurrentThreadCpuTime()-c0;
            bytes[i]=CPU.getCurrentThreadAllocatedBytes()-b0;
        }
        return new long[][]{cpu,wall,bytes};
    }
}
