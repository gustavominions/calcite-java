package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;

/** Actual stock fossil/template placement and authored capped rule owners.
 * Compiled with NativeStockTypedProcessorsTest's complete region helper. */
public final class BenchmarkStockTypedProcessors {
    static final com.sun.management.ThreadMXBean CPU=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
    record Result(long wall,long cpu,long bytes,String sha){}
    static Result run(StockStructureTemplates templates,FeatureFacts facts)throws Exception{
        long wall=0,cpu=0,bytes=0,tid=Thread.currentThread().threadId();
        var sha=MessageDigest.getInstance("SHA-256");byte[] word=new byte[4];
        for(int kind=0;kind<3;kind++)for(long seed:new long[]{3,19}){
            var region=NativeStockTypedProcessorsTest.blank(facts);var random=WorldgenRandom.xoroshiro(seed);
            long allocated=CPU.getThreadAllocatedBytes(tid),startCpu=CPU.getCurrentThreadCpuTime(),start=System.nanoTime();
            boolean placed=NativeStockTypedProcessorsTest.place(templates,facts,region,random,kind);
            wall+=System.nanoTime()-start;cpu+=CPU.getCurrentThreadCpuTime()-startCpu;bytes+=CPU.getThreadAllocatedBytes(tid)-allocated;
            if(!placed)throw new AssertionError("stock placement refused");
            int next=random.nextInt();word[0]=(byte)next;word[1]=(byte)(next>>>8);word[2]=(byte)(next>>>16);word[3]=(byte)(next>>>24);sha.update(word);
            for(int y=0;y<64;y++)for(int z=-16;z<32;z++)for(int x=-16;x<32;x++){
                int state=region.state(new FeatureRegion.Pos(x,y,z));word[0]=(byte)state;word[1]=(byte)(state>>>8);word[2]=(byte)(state>>>16);word[3]=(byte)(state>>>24);sha.update(word);
            }
            sha.update(NbtCodec.writeNetwork(new ListTag(10,new ArrayList<Tag>(FeatureRegion.blockEntityTags(region.chunk(0,0))))));
        }
        return new Result(wall,cpu,bytes,HexFormat.of().formatHex(sha.digest()));
    }
    public static void main(String[] args)throws Exception{
        var dir=Path.of(args[0]);var facts=FeatureFacts.open(dir.resolve("features.gz"));
        var defaults=StockStructureTemplates.open(VerifiedVanillaBundle.open(dir.resolve("server-26.4.1.jar")));var raw=defaults.withoutNativeProcessorPrograms();var typed=defaults.withNativeProcessorPrograms();
        String expected=null;
        for(int i=0;i<6;i++){
            var r=run((i&1)==0?raw:typed,facts);if(expected==null)expected=r.sha();if(!expected.equals(r.sha()))throw new AssertionError("warm native processor receipt");
        }
        System.out.println("index\tlane\twall_ns\tcpu_ns\tallocated_bytes\tsha256");String order="ABBAABBA";
        for(int i=0;i<order.length();i++){
            var r=run(order.charAt(i)=='A'?raw:typed,facts);if(!expected.equals(r.sha()))throw new AssertionError("measured processor receipt");
            System.out.printf("%d\t%c\t%d\t%d\t%d\t%s%n",i,order.charAt(i),r.wall(),r.cpu(),r.bytes(),r.sha());
        }
    }
}
