package calcite.world;

import java.lang.management.ManagementFactory;
import java.security.MessageDigest;
import java.util.*;

/** Fresh-JVM benchmark of raw section-NBT encoding only, excluding generation and compression.
 * Use the same test harness, JDK and affinity for both production classpaths. */
public final class CompactDiskBench {
    private static byte[][] encode(List<GeneratedCompactDiskTest.Column> columns)throws Exception {
        byte[][] bytes=new byte[columns.size()][];
        for(int i=0;i<bytes.length;i++) bytes[i]=columns.get(i).document().bytes();
        return bytes;
    }
    private static long median(long[] times){Arrays.sort(times);return times[times.length/2];}
    public static void main(String[] args)throws Exception {
        var columns=GeneratedCompactDiskTest.nativeColumns().subList(0,4);
        var oracle=encode(columns);
        var digest=MessageDigest.getInstance("SHA-256"); int bytes=0;
        for(var raw:oracle){digest.update(raw);bytes+=raw.length;}
        int warmups=Integer.parseInt(args[0]), n=Integer.parseInt(args[1]);
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        if(!bean.isThreadAllocatedMemoryEnabled())bean.setThreadAllocatedMemoryEnabled(true);
        long[] wall=new long[n],cpu=new long[n],alloc=new long[n];
        for(int i=-warmups;i<n;i++) {
            long a=bean.getCurrentThreadAllocatedBytes(), c=bean.getCurrentThreadCpuTime(), w=System.nanoTime();
            var result=encode(columns);
            long elapsed=System.nanoTime()-w, spent=bean.getCurrentThreadCpuTime()-c, used=bean.getCurrentThreadAllocatedBytes()-a;
            if(!Arrays.deepEquals(result,oracle))throw new AssertionError("raw NBT changed");
            if(i>=0){wall[i]=elapsed;cpu[i]=spent;alloc[i]=used;}
        }
        System.out.printf(Locale.ROOT,"4 columns, 80 sections, %d bytes, sha256 %s; wall %.6f ms, cpu %.6f ms, alloc %d bytes%n",
                bytes,HexFormat.of().formatHex(digest.digest()),median(wall)/1e6,median(cpu)/1e6,median(alloc));
    }
}
