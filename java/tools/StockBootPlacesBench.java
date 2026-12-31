package calcite.world;

import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.Arrays;

/** Same physical warm stock boot acquisition on both revisions.
 * Bootstrap each cache outside timing, then use one independent JVM per fork. */
public final class StockBootPlacesBench {
    public static void main(String[] args)throws Exception{
        if(args.length!=3)throw new IllegalArgumentException("seed|warm PINNED_JAR CACHE");
        Path jar=Path.of(args[1]),cache=Path.of(args[2]);
        if(args[0].equals("seed")){
            var captured=VerifiedVanillaBundle.openForBoot(jar,cache);
            System.out.println("seeded\t"+captured.bootLocations().length+"\t"+captured.worldFileNames().size());
            return;
        }
        var timing=ManagementFactory.getThreadMXBean();
        var allocations=(com.sun.management.ThreadMXBean)timing;
        if(!allocations.isThreadAllocatedMemoryEnabled())allocations.setThreadAllocatedMemoryEnabled(true);
        if(!timing.isThreadCpuTimeEnabled())timing.setThreadCpuTimeEnabled(true);
        long thread=Thread.currentThread().threadId();
        Path missing=cache.resolve("not-present.jar");
        long[] wall=new long[5],cpu=new long[5],allocated=new long[5];
        var sampleName="data/minecraft/worldgen/noise_settings/overworld.json";
        String checksum=null;
        int bytes=0,count=0;
        for(int i=-3;i<wall.length;i++){
            long beforeAllocated=allocations.getThreadAllocatedBytes(thread),beforeCpu=timing.getCurrentThreadCpuTime();
            long start=System.nanoTime();
            var captured=VerifiedVanillaBundle.openForBoot(missing,cache);
            long elapsed=System.nanoTime()-start,spent=timing.getCurrentThreadCpuTime()-beforeCpu,used=allocations.getThreadAllocatedBytes(thread)-beforeAllocated;
            // A real named world-file read is also checked on each actual
            // warm result; it is deliberately outside the acquisition timing.
            var witness=captured.readWorldFile(sampleName,16<<20);
            String digest=SavedWorldWritePlan.digest(witness);
            if(checksum!=null&&!digest.equals(checksum))throw new AssertionError("warm physical stock member changed");
            checksum=digest;
            bytes=captured.bootLocations().length;count=captured.worldFileNames().size();
            if(i>=0){wall[i]=elapsed;cpu[i]=spent;allocated[i]=used;}
        }
        Arrays.sort(wall);Arrays.sort(cpu);Arrays.sort(allocated);
        System.out.printf(java.util.Locale.ROOT,"median\t%.3f\t%.3f\t%d\t%d\t%d\t%s%n",
                wall[2]/1e6,cpu[2]/1e6,allocated[2],bytes,count,checksum);
    }
}
