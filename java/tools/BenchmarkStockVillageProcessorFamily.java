package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;

/** Same accepted ordinary stock village pool-element ensemble as the
 * native physical test, separated per authored list and grouped by family. */
public final class BenchmarkStockVillageProcessorFamily {
    static final com.sun.management.ThreadMXBean CPU=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
    record Result(String name,long wall,long cpu,long allocated,String sha){}
    static void word(MessageDigest sha,byte[] b,int v){b[0]=(byte)v;b[1]=(byte)(v>>>8);b[2]=(byte)(v>>>16);b[3]=(byte)(v>>>24);sha.update(b);}
    static List<Result> run(StockStructureTemplates templates,FeatureFacts facts)throws Exception{
        long tid=Thread.currentThread().threadId();var result=new ArrayList<Result>();byte[] word=new byte[4];
        for(var spec:NativeStockVillageProcessorFamilyTest.SPECS){
            long wall=0,cpu=0,alloc=0;var sha=MessageDigest.getInstance("SHA-256");
            for(int turn=0;turn<2;turn++){
                var region=NativeStockVillageProcessorFamilyTest.blank(facts,spec.biome());var random=WorldgenRandom.xoroshiro(turn==0?3:19);
                long bytes=CPU.getThreadAllocatedBytes(tid),beginCpu=CPU.getCurrentThreadCpuTime(),start=System.nanoTime();
                NativeStockVillageProcessorFamilyTest.place(templates,facts,region,random,spec,turn);
                wall+=System.nanoTime()-start;cpu+=CPU.getCurrentThreadCpuTime()-beginCpu;alloc+=CPU.getThreadAllocatedBytes(tid)-bytes;
                word(sha,word,random.nextInt());
                for(int y=0;y<64;y++)for(int z=-16;z<32;z++)for(int x=-16;x<32;x++)word(sha,word,region.state(new FeatureRegion.Pos(x,y,z)));
                sha.update(NbtCodec.writeNetwork(new ListTag(10,new ArrayList<Tag>(FeatureRegion.blockEntityTags(region.chunk(0,0))))));
            }
            result.add(new Result(spec.processor(),wall,cpu,alloc,HexFormat.of().formatHex(sha.digest())));
        }
        return result;
    }
    public static void main(String[] args)throws Exception{
        var dir=Path.of(args[0]);var facts=FeatureFacts.open(dir.resolve("features.gz"));
        var defaults=StockStructureTemplates.open(VerifiedVanillaBundle.open(dir.resolve("server-26.4.1.jar")));
        var raw=defaults.withoutNativeProcessorPrograms();var typed=defaults.withNativeProcessorPrograms();
        List<String> expected=null;
        for(int i=0;i<4;i++){
            var v=run((i&1)==0?raw:typed,facts).stream().map(Result::sha).toList();if(expected==null)expected=v;if(!expected.equals(v))throw new AssertionError("warm source differs");
        }
        System.out.println("round\tlane\tprocessor\twall_ns\tcpu_ns\tallocated_bytes\tsha256");String order="ABBAABBA";
        for(int i=0;i<order.length();i++){
            var results=run(order.charAt(i)=='A'?raw:typed,facts);
            if(!expected.equals(results.stream().map(Result::sha).toList()))throw new AssertionError("measured source differs");
            for(var v:results)System.out.printf("%d\t%c\t%s\t%d\t%d\t%d\t%s%n",i,order.charAt(i),v.name(),v.wall(),v.cpu(),v.allocated(),v.sha());
        }
    }
}
