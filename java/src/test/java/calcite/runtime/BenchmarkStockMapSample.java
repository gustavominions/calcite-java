package calcite.runtime;

import calcite.world.*;
import java.io.*;
import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;

/** Same aligned held pixel bodies and all five scales in each process.
 * Measure source enumeration only, not renderer writes/packet delivery. */
public final class BenchmarkStockMapSample {
    static volatile Optional<WorldChunk.DryMapPixel> receipt;
    static void scan(int scale,List<WorldChunk> bodies,StockFluidFacts facts,int passes){
        int size=1<<scale;
        for(int n=0;n<passes;n++)for(var body:bodies)
            for(int x=0;x<16;x+=size)for(int z=0;z<16;z+=size)receipt=body.stockMapPixel(x,z,scale,facts);
    }
    public static void main(String[] args)throws Exception{
        var facts=StockFluidFacts.open(Path.of(args[0]));var bodies=new ArrayList<WorldChunk>();
        for(int p=0;p<5;p++)bodies.add(StockNativeMapSampleTest.body(p,StockNativeMapSampleTest.PROPS));
        var cpu=ManagementFactory.getThreadMXBean();var alloc=(com.sun.management.ThreadMXBean)cpu;long tid=Thread.currentThread().threadId();
        for(int scale=0;scale<=4;scale++)scan(scale,bodies,facts,70);
        for(int scale=0;scale<=4;scale++){
            var walls=new ArrayList<Long>();var cpus=new ArrayList<Long>();var allocations=new ArrayList<Long>();
            for(int batch=0;batch<8;batch++){
                long c=cpu.getCurrentThreadCpuTime(),a=alloc.getThreadAllocatedBytes(tid),t=System.nanoTime();
                scan(scale,bodies,facts,20);
                walls.add(System.nanoTime()-t);cpus.add(cpu.getCurrentThreadCpuTime()-c);allocations.add(alloc.getThreadAllocatedBytes(tid)-a);
            }
            System.out.println("scale="+scale+" wall="+walls+" cpu="+cpus+" alloc="+allocations);
        }
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
        for(int scale=0;scale<=4;scale++){
            int size=1<<scale;
            for(var body:bodies)for(int x=0;x<16;x+=size)for(int z=0;z<16;z+=size){
                var s=body.stockMapPixel(x,z,scale,facts).orElseThrow();
                out.writeInt(s.color());out.writeLong(Double.doubleToRawLongBits(s.height()));out.writeInt(s.size());out.writeInt(s.waterDepth());
            }
        }
        String sha=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()));
        StockNativeMapSampleTest.eq(sha,"d81178f2e6c42b5a65ff9fa2d8144a6edf35d5554c6ca87845762dedb6d0a0d1");
        System.out.println("state="+sha);
    }
}
