package calcite.world;
import java.util.*;
import java.security.*;
import java.nio.ByteBuffer;
import java.lang.management.ManagementFactory;
public final class PalettePackLocalBench {
    static long digest(RuntimePalette.DiskData d,MessageDigest md){
        long h=1;
        for(int n:d.palette()){h=h*31+n;if(md!=null)md.update(ByteBuffer.allocate(4).putInt(n).array());}
        if(d.data()!=null)for(long w:d.data()){h=h*31+w;if(md!=null)md.update(ByteBuffer.allocate(8).putLong(w).array());}
        return h;
    }
    public static void main(String[] args)throws Exception{
        var md=MessageDigest.getInstance("SHA-256");var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        bean.setThreadAllocatedMemoryEnabled(true);long tid=Thread.currentThread().threadId();
        var palettes=new ArrayList<RuntimePalette>();
        for(int n:new int[]{4,17,128,256,257})palettes.add(PalettePackLocalTest.make(RuntimePalette.Kind.BLOCK_STATES,n,1));
        palettes.add(PalettePackLocalTest.make(RuntimePalette.Kind.NOISE_BIOMES,8,1));
        for(var p:palettes)digest(p.pack(),md);
        System.out.println("exact="+HexFormat.of().formatHex(md.digest()));
        int mode=0;
        for(var p:palettes){
            long h=1;
            for(int i=0;i<100;i++)h=(h^digest(p.pack(),null))*0x100000001b3L;
            long[] times=new long[7],alloc=new long[7];
            for(int i=0;i<7;i++){
                long t=System.nanoTime(),before=bean.getThreadAllocatedBytes(tid);
                for(int j=0;j<100;j++)h=(h^digest(p.pack(),null))*0x100000001b3L;
                times[i]=(System.nanoTime()-t)/100;alloc[i]=(bean.getThreadAllocatedBytes(tid)-before)/100;
            }
            Arrays.sort(times);Arrays.sort(alloc);
            System.out.println("mode="+mode+++" median_ns="+times[3]+" median_alloc="+alloc[3]+" digest="+Long.toUnsignedString(h));
        }
    }
}
