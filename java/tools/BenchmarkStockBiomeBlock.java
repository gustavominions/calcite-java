package calcite.world;

import java.lang.management.ManagementFactory;
import java.util.*;

/** Compare the actual packed ordinary biome job with the same 16 single chunk owners. */
public final class BenchmarkStockBiomeBlock {
    public static void main(String[] args){
        if(args.length!=3||!Set.of("A","B").contains(args[0]))throw new IllegalArgumentException("A|B warm measured");
        boolean batch=args[0].equals("B");int warm=Integer.parseInt(args[1]),measured=Integer.parseInt(args[2]);
        var source=ClimateBiomeSource.read(Map.of("type","multi_noise","preset","overworld"));
        var graph=new ClimateRouter("overworld",42);
        var bean=ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
        long tid=Thread.currentThread().threadId();
        var times=new long[measured];var cpus=new long[measured];var bytes=new long[measured];
        long aggregate=0;
        for(int i=-warm;i<measured;i++){
            int n=Math.floorMod(i,7);var block=new ChunkPos(n*9-32,17-n*6);var resolver=source.resolver(graph);
            long wall=System.nanoTime(),cpu=bean.getCurrentThreadCpuTime(),alloc=bean.getThreadAllocatedBytes(tid);
            List<List<RuntimePalette>> out;
            if(batch)out=resolver.quartBlock4x4(block,-64,384).orElseThrow();
            else{
                var chunks=new ArrayList<List<RuntimePalette>>(16);
                for(int dz=0;dz<4;dz++)for(int dx=0;dx<4;dx++)
                    chunks.add(resolver.quartPalettes(new ChunkPos(block.x()*4+dx,block.z()*4+dz),-64,384));
                out=List.copyOf(chunks);
            }
            wall=System.nanoTime()-wall;cpu=bean.getCurrentThreadCpuTime()-cpu;alloc=bean.getThreadAllocatedBytes(tid)-alloc;
            long h=0xcbf29ce484222325L;
            for(var chunk:out)for(var palette:chunk)for(int x=0;x<4;x++)for(int y=0;y<4;y++)for(int z=0;z<4;z++)h=(h^palette.get(x,y,z))*0x100000001b3L;
            if(i>=0){times[i]=wall;cpus[i]=cpu;bytes[i]=alloc;aggregate=Long.rotateLeft(aggregate,3)^h;}
        }
        Arrays.sort(times);Arrays.sort(cpus);Arrays.sort(bytes);
        System.out.printf(Locale.ROOT,"%s warm %d measured %d digest %016x p50_wall_ms %.3f p50_cpu_ms %.3f allocated %d%n",
                args[0],warm,measured,aggregate,times[measured/2]/1e6,cpus[measured/2]/1e6,bytes[measured/2]);
    }
}
