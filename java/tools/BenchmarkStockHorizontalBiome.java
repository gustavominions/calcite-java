package calcite.world;

import java.lang.management.ManagementFactory;
import java.util.*;

/** Narrow production stronghold horizontal-source A/B on the same actual
 * eligible stock climate graphs, radii, allowed biome IDs and RNG stream. */
public final class BenchmarkStockHorizontalBiome {
    private static final int[][] CENTERS={{1536,256},{-1664,1248},{-800,-2048},{2704,-5520},
            {-9104,4832},{6128,9536},{18224,-2480},{-12128,-13056},{-15776,19056},{20304,2832},{23840,-16816},{-26224,4504}};
    private static final long SEED=42L;
    private static volatile long sink;
    private record Run(double wall,double cpu,long allocations,long receipt){}
    private static Run run(ClimateBiomeSource source,ClimateRouter router,boolean batch,Set<String> allowed){
        var resolver=source.resolver(router);var plane=new StockHorizontalBiome(router);
        var bean=ManagementFactory.getThreadMXBean();long tid=Thread.currentThread().threadId();
        var alloc=bean instanceof com.sun.management.ThreadMXBean t?t:null;
        long pre=alloc==null?0:alloc.getThreadAllocatedBytes(tid);
        long c0=bean.getCurrentThreadCpuTime(),w0=System.nanoTime(),sig=0;
        for(int i=0;i<CENTERS.length;i++){
            var row=CENTERS[i];var random=new WorldgenRandom.Legacy(SEED+i*103L);
            StockHorizontalBiome.Point p;
            if(batch){var got=plane.pick(resolver,row[0],0,row[1],112,allowed,random);if(!got.handled())throw new AssertionError("stock plane declined");p=got.point();}
            else p=StockHorizontalBiome.scalar(resolver,row[0],0,row[1],112,allowed,random);
            sig=sig*0x9e3779b97f4a7c15L+(p==null?0:(((long)p.x())<<32)|(p.z()&0xffffffffL));
            sig^=random.nextLong();
        }
        long c1=bean.getCurrentThreadCpuTime(),w1=System.nanoTime(),post=alloc==null?0:alloc.getThreadAllocatedBytes(tid);
        sink=sig;return new Run((w1-w0)/1e6,(c1-c0)/1e6,post-pre,sig);
    }
    public static void main(String[] args){
        String preset=args.length>0?args[0]:"overworld";
        var source=ClimateBiomeSource.read(Map.of("type","multi_noise","preset","overworld"));
        var router=new ClimateRouter(preset,SEED);var allowed=Set.copyOf(ClimateRouter.biomeTag("minecraft:stronghold_biased_to"));
        long receipt=run(source,router,false,allowed).receipt;
        for(int i=0;i<6;i++)if(run(source,router,(i&1)==0,allowed).receipt!=receipt)throw new AssertionError("warm output");
        for(int i=0;i<8;i++){
            boolean batch=(i%4==1||i%4==2);var r=run(source,router,batch,allowed);
            if(r.receipt!=receipt)throw new AssertionError("bench receipt");
            System.out.printf(Locale.ROOT,"%s\t%s\t%.6f\t%.6f\t%d\t%s%n",preset,batch?"B":"A",r.wall,r.cpu,r.allocations,Long.toUnsignedString(r.receipt));
        }
    }
}
