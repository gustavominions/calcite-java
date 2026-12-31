package calcite.world;

import java.lang.management.ManagementFactory;
import java.util.*;

/** Same-owner A/B; no native/global performance assertion. */
public final class BenchmarkStockGeneratedSub4 {
    private static final int REG=ChunkProperties.vanilla26_4_1().stateCount();
    private static volatile long sink;
    private record Raw(int[] keys,long[] words){
        RuntimePalette make(boolean sub4){return RuntimePalette.generatedBlocks(REG,keys,keys.length,4,words,sub4);}
    }
    private record Times(double wall,double cpu,long allocation,long check){}
    private static final com.sun.management.ThreadMXBean BEAN=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
    private static long cpu(){return BEAN.getCurrentThreadCpuTime();}
    private static long allocation(){return BEAN.getThreadAllocatedBytes(Thread.currentThread().threadId());}
    private static List<Raw> raw()throws Exception{
        var out=new ArrayList<Raw>();
        // The actual native generated terrain corpus, plus full cardinality/pattern cuts.
        for(var column:GeneratedCompactDiskTest.nativeColumns())for(var section:column.sections()){
            var d=section.pack();if(d.palette().length>=2&&d.palette().length<=8)out.add(new Raw(d.palette(),d.data()));
        }
        System.out.println("real low-entropy sections="+out.size());
        for(var sample:StockGeneratedSub4Test.inputs()){var d=sample.frame().disk();out.add(new Raw(d.palette(),d.data()));}
        return List.copyOf(out);
    }
    private static Times construction(List<Raw> inputs,boolean sub4,int reps){
        long sum=0,a=allocation(),cpu=cpu(),start=System.nanoTime();
        for(int rep=0;rep<reps;rep++)for(var raw:inputs){var p=raw.make(sub4);sum+=p.get(0)+p.get(4095);}
        return new Times((System.nanoTime()-start)*1e-6,(cpu()-cpu)*1e-6,allocation()-a,sum);
    }
    private static Times reads(List<RuntimePalette> pages,int reps){
        long sum=0,a=allocation(),cpu=cpu(),start=System.nanoTime();
        for(int rep=0;rep<reps;rep++)for(var p:pages){
            for(int i=0;i<4096;i++)sum+=p.get(i);
            for(int i=0;i<4096;i++)sum+=p.get((i*73+17)&4095);
        }
        return new Times((System.nanoTime()-start)*1e-6,(cpu()-cpu)*1e-6,allocation()-a,sum);
    }
    private static Times edits(List<Raw> inputs,boolean sub4,int reps){
        long sum=0,a=allocation(),cpu=cpu(),start=System.nanoTime();
        for(int rep=0;rep<reps;rep++)for(var raw:inputs){
            var p=raw.make(sub4);for(int i=0;i<16;i++)sum+=p.getAndSet((i*257+rep)&4095,raw.keys[(i+rep)%raw.keys.length]);
            int added=REG-1;for(int k:raw.keys)if(k==added)added--;
            sum+=p.getAndSet(4095,added)+p.get(4095);
        }
        return new Times((System.nanoTime()-start)*1e-6,(cpu()-cpu)*1e-6,allocation()-a,sum);
    }
    private static Times serializers(List<RuntimePalette> pages,int reps){
        long sum=0,a=allocation(),cpu=cpu(),start=System.nanoTime();
        for(int rep=0;rep<reps;rep++)for(var p:pages){
            byte[] wire=p.wire();var disk=p.pack();long[] words=disk.data();int[] keys=disk.palette();
            sum+=wire.length+wire[wire.length-1]+keys[0]+words[words.length-1];
        }
        return new Times((System.nanoTime()-start)*1e-6,(cpu()-cpu)*1e-6,allocation()-a,sum);
    }
    private static Times handoff(List<Raw> inputs,boolean sub4,int reps){
        long sum=0,a=allocation(),cpu=cpu(),start=System.nanoTime();
        for(int rep=0;rep<reps;rep++)for(var raw:inputs){
            var p=raw.make(sub4);for(int i=0;i<4096;i++)sum+=p.get(i);
            byte[] wire=p.wire();var disk=p.pack();long[] words=disk.data();
            sum+=wire.length+wire[wire.length-1]+disk.palette()[0]+words[words.length-1];
        }
        return new Times((System.nanoTime()-start)*1e-6,(cpu()-cpu)*1e-6,allocation()-a,sum);
    }
    private static void print(String kind,int round,Times t){sink=t.check();System.out.printf(Locale.ROOT,"%s %d %.4f %.4f %d %d%n",kind,round,t.wall(),t.cpu(),t.allocation(),t.check());}
    public static void main(String[] args)throws Exception{
        boolean compact=args[0].equals("sub4");var inputs=raw();var pages=inputs.stream().map(r->r.make(compact)).toList();
        long bytes=pages.stream().mapToLong(p->p.storageWords()*8L).sum();System.out.println("samples="+pages.size()+" storageBytes="+bytes);
        for(int i=0;i<4;i++){
            sink=construction(inputs,compact,256).check();sink=reads(pages,16).check();sink=edits(inputs,compact,128).check();sink=serializers(pages,64).check();sink=handoff(inputs,compact,64).check();
        }
        for(int i=0;i<7;i++){
            print("construct",i,construction(inputs,compact,256));print("read",i,reads(pages,16));
            print("edit",i,edits(inputs,compact,128));print("serialize",i,serializers(pages,64));print("handoff",i,handoff(inputs,compact,64));
        }
    }
}
