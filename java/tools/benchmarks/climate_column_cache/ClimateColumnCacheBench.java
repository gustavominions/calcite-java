package calcite.world;
import java.util.*;
import java.security.*;
import java.nio.charset.StandardCharsets;
import java.lang.management.ManagementFactory;
public final class ClimateColumnCacheBench {
    static long scan(ClimateBiomeSource.Resolver r,int columns,MessageDigest digest){
        long acc=0xcbf29ce484222325L;
        for(int c=0;c<columns;c++){
            int baseX=(c%8-4)*4,baseZ=(c/8-4)*4;
            for(int x=0;x<4;x++)for(int y=-16;y<80;y++)for(int z=0;z<4;z++){
                String biome=r.biomeAtQuart(baseX+x,y,baseZ+z);
                acc=(acc^biome.hashCode())*0x100000001b3L;
                if(digest!=null){digest.update(biome.getBytes(StandardCharsets.UTF_8));digest.update((byte)0);}
            }
        }
        return acc;
    }
    public static void main(String[] args)throws Exception{
        var source=ClimateBiomeSource.read(Map.of("type","minecraft:multi_noise","preset","minecraft:overworld"));
        var router=new ClimateRouter("overworld",7691288805808601729L);
        var r=source.resolver(router);var md=MessageDigest.getInstance("SHA-256");
        scan(r,24,md);System.out.println("exact="+HexFormat.of().formatHex(md.digest()));
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        bean.setThreadAllocatedMemoryEnabled(true);
        long tid=Thread.currentThread().threadId(), acc=1;
        for(int i=0;i<4;i++)acc=(acc^scan(r,24,null))*0x100000001b3L;
        long[] times=new long[7],alloc=new long[7];
        for(int i=0;i<7;i++){
            long t=System.nanoTime(), before=bean.getThreadAllocatedBytes(tid);
            acc=(acc^scan(r,24,null))*0x100000001b3L;
            alloc[i]=bean.getThreadAllocatedBytes(tid)-before;times[i]=System.nanoTime()-t;
        }
        Arrays.sort(times);Arrays.sort(alloc);
        System.out.println("median_ns="+times[3]+" median_alloc="+alloc[3]+" checksum="+Long.toUnsignedString(acc));
    }
}
