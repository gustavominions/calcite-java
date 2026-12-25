package calcite.world;

import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import java.util.Locale;
import java.util.List;

/** Exact 25-center Overworld benchmark coordinate sequence; planning only. */
public final class FeatureDependencyStencilBench {
    private static volatile Object held;
    private static final ThreadMXBean TIMER=(ThreadMXBean)ManagementFactory.getThreadMXBean();
    @FunctionalInterface interface Plan { FeatureDependencyPlan.Cohort make(ChunkPos center); }
    static FeatureDependencyPlan.Cohort old(ChunkPos center) {
        var passes=FeatureDependencyStencilTest.referencePasses(center,1);
        return new FeatureDependencyPlan.Cohort(passes,FeatureDependencyStencilTest.referenceTerrain(passes));
    }
    static long round(Plan p,int repetitions) {
        var results=new FeatureDependencyPlan.Cohort[25];long fingerprint=0;
        for(int k=0;k<repetitions;k++){
            int i=0;
            for(int x=-3;x<2;x++)for(int z=-1;z<4;z++){
                var row=p.make(new ChunkPos(x,z));results[i++]=row;
                fingerprint+=row.passes().size();fingerprint+=row.terrain().size();
            }
        }
        held=results;
        return fingerprint;
    }
    record Result(long answer,double cpu,double elapsed,double bytes) {}
    private static Result time(Plan p,int n) {
        long alloc=TIMER.getCurrentThreadAllocatedBytes(), cpu=TIMER.getCurrentThreadCpuTime(),start=System.nanoTime();
        long digest=round(p,n);
        return new Result(digest,(TIMER.getCurrentThreadCpuTime()-cpu)/1e6/n,(System.nanoTime()-start)/1e6/n,(double)(TIMER.getCurrentThreadAllocatedBytes()-alloc)/n);
    }
    public static void main(String[] args) {
        int warm=Integer.parseInt(args[0]),rows=Integer.parseInt(args[1]),repetitions=Integer.parseInt(args[2]);
        Plan a=FeatureDependencyStencilBench::old,b=args.length>3&&args[3].equals("aa")?a:FeatureDependencyPlan::cohort;
        for(int x=-3;x<2;x++)for(int z=-1;z<4;z++){
            var c=new ChunkPos(x,z);if(!a.make(c).equals(b.make(c)))throw new AssertionError("different plan "+c);
        }
        TIMER.setThreadAllocatedMemoryEnabled(true);TIMER.setThreadCpuTimeEnabled(true);
        for(int i=-warm;i<rows;i++) {
            boolean reversed=(i&3)==1||(i&3)==2;
            Result first=time(reversed?b:a,repetitions),second=time(reversed?a:b,repetitions);
            Result ref=reversed?second:first,candidate=reversed?first:second;
            if(ref.answer!=candidate.answer)throw new AssertionError("different visit counts");
            if(i>=0)System.out.printf(Locale.ROOT,"%d,%.6f,%.6f,%.6f,%.6f,%.1f,%.1f,%d%n",i,ref.cpu,candidate.cpu,ref.elapsed,candidate.elapsed,ref.bytes,candidate.bytes,ref.answer/repetitions);
        }
    }
}
