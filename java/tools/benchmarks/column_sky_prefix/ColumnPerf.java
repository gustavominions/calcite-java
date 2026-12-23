package calcite.world;
import java.lang.management.ManagementFactory;
import com.sun.management.ThreadMXBean;
public final class ColumnPerf {
    static final ThreadMXBean bean=(ThreadMXBean)ManagementFactory.getThreadMXBean();
    static final NoiseTerrain[] series={new NoiseTerrain("overworld",0),new NoiseTerrain("overworld",-7365753926806909212L),new NoiseTerrain("overworld",41)};
    static final NoiseTerrain.Level level=new NoiseTerrain.Level(-64,384);
    static volatile long sink;
    static long sweep(int n) {
        long rnd=123918432,h=3;
        for(int i=0;i<n;i++){
            rnd=rnd*6364136223846793005L+1;int x=(int)(rnd>>32)%300000;
            rnd=rnd*6364136223846793005L+1;int z=(int)(rnd>>32)%300000;
            var c=series[i%3].column(x,z,level);
            h=h*31+c.oceanFloor();h=h*31+c.worldSurface();
            for(int y=-64;y<320;y++)h=h*31+c.state(y);
        }
        return h;
    }
    public static void main(String[] args){
        int warm=2048,n=4096;
        sink=sweep(warm);
        long t=bean.getCurrentThreadCpuTime(),a=bean.getCurrentThreadAllocatedBytes();
        long result=sweep(n);long cpu=bean.getCurrentThreadCpuTime()-t;
        System.out.printf("columns=%d hash=%016x cpu_ms=%.3f bytes/column=%d%n",n,result,cpu/1e6,(bean.getCurrentThreadAllocatedBytes()-a)/n);
    }
}
