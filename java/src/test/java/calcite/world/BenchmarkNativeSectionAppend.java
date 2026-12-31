package calcite.world;

import java.lang.management.ManagementFactory;
import java.security.MessageDigest;
import java.util.*;

/** Local complete-section image A/B; the same production public
 * snapshot paths and stock widths in each fresh process. */
public final class BenchmarkNativeSectionAppend {
    static volatile byte[] receipt;
    static void phase(int kind,List<WorldChunk> bodies,int passes){
        for(int n=0;n<passes;n++)for(var body:bodies)
            receipt=switch(kind){case 0->body.writeSections();case 1->body.writePacketSections();default->body.writeBiomeSections();};
    }
    public static void main(String[] args)throws Exception{
        var bodies=NativeSectionAppendTest.scenes().subList(0,5).stream()
                .map(s->NativeSectionAppendTest.body(s,false)).toList();
        var cpu=ManagementFactory.getThreadMXBean();var alloc=(com.sun.management.ThreadMXBean)cpu;long tid=Thread.currentThread().threadId();
        for(int phase=0;phase<3;phase++)phase(phase,bodies,70);
        for(int phase=0;phase<3;phase++){
            var walls=new ArrayList<Long>();var cpus=new ArrayList<Long>();var allocations=new ArrayList<Long>();
            for(int batch=0;batch<8;batch++){
                long c=cpu.getCurrentThreadCpuTime(),a=alloc.getThreadAllocatedBytes(tid),t=System.nanoTime();
                phase(phase,bodies,24);
                walls.add(System.nanoTime()-t);cpus.add(cpu.getCurrentThreadCpuTime()-c);allocations.add(alloc.getThreadAllocatedBytes(tid)-a);
            }
            System.out.println("phase="+phase+" wall="+walls+" cpu="+cpus+" alloc="+allocations);
        }
        var digest=MessageDigest.getInstance("SHA-256");
        for(var body:bodies){digest.update(body.writeSections());digest.update(body.writePacketSections());digest.update(body.writeBiomeSections());}
        String sha=HexFormat.of().formatHex(digest.digest());
        NativeSectionAppendTest.eq(sha,"976b4413030f4e25469ed1878e141050cedb74d0fed3737cd5cb59349e344462");
        System.out.println("state="+sha);
    }
}
