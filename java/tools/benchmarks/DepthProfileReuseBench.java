package calcite.world;

import java.lang.management.ManagementFactory;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.Locale;
import com.sun.management.ThreadMXBean;

/** Resolves the same ordered adjacent terrain plans used by the 25-center benchmark.
 * Palette digest cost is included equally in both variants. No terrain or lighting timing. */
public final class DepthProfileReuseBench {
    private static final Map<String,String> PRESET=Map.of("type","minecraft:multi_noise","preset","minecraft:overworld");
    private static final ThreadMXBean TIMER=(ThreadMXBean)ManagementFactory.getThreadMXBean();
    private static volatile long held;

    static long adjacent(int span,int dx,int dz) {
        var source=ClimateBiomeSource.read(PRESET);
        var router=new ClimateRouter("minecraft:overworld",42L);
        long h=0;
        for(int x=0;x<span;x++)for(int z=0;z<span;z++){
            var resolver=source.resolver(router);
            var center=new ChunkPos(x-3+dx,z-1+dz);
            var plan=FeatureDependencyPlan.cohort(center);
            for(var pos:plan.terrain()){
                var sections=resolver.quartPalettes(pos,-64,384);
                for(var section:sections)for(int i=0;i<64;i++)h=h*0x9e3779b97f4a7c15L+section.get(i);
            }
        }
        held=h;
        return h;
    }

    static long sparse(int count,long token) {
        var source=ClimateBiomeSource.read(PRESET);
        var router=new ClimateRouter("minecraft:overworld",42L);
        var resolver=source.resolver(router);
        var rng=new SplittableRandom(token);
        long h=0;
        for(int i=0;i<count;i++){
            int qx=rng.nextInt(-7_500_000,7_500_000),qz=rng.nextInt(-7_500_000,7_500_000),qy=rng.nextInt(-16,80);
            h=h*0x9e3779b97f4a7c15L+resolver.biomeAtQuart(qx,qy,qz).hashCode();
        }
        held=h;
        return h;
    }
    public static void main(String[] args){
        boolean cold=args.length>0&&args[0].equals("sparse");
        TIMER.setThreadAllocatedMemoryEnabled(true);TIMER.setThreadCpuTimeEnabled(true);
        for(int i=-2;i<3;i++){
            long c=TIMER.getCurrentThreadCpuTime(),a=TIMER.getCurrentThreadAllocatedBytes(),w=System.nanoTime();
            long h=cold?sparse(100_000,42L):adjacent(i<0?2:5,i<0?100:0,i<0?100:0);
            if(i>=0)System.out.printf(Locale.ROOT,"%.5f,%.5f,%d,%016x%n",
                (TIMER.getCurrentThreadCpuTime()-c)/1e6,(System.nanoTime()-w)/1e6,TIMER.getCurrentThreadAllocatedBytes()-a,h);
        }
    }
}
