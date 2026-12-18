package calcite.runtime;

import java.util.*;
import java.lang.management.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.LongAdder;

/** Optional isolated runtime microbenchmark; its results do not measure full-server TPS or Calx parity. */
public final class RegionBenchmark {
    private RegionBenchmark(){}
    private static long gc(){return ManagementFactory.getGarbageCollectorMXBeans().stream().mapToLong(x->Math.max(0,x.getCollectionCount())).sum();}
    private static long cpu(){var os=ManagementFactory.getOperatingSystemMXBean();return os instanceof com.sun.management.OperatingSystemMXBean mx?mx.getProcessCpuTime():-1;}
    private static long calc(long v,int count){for(int j=0;j<count;j++){v^=v<<13;v^=v>>>7;v^=v<<17;}return v;}
    public static void main(String[] args){
        int threads=args.length>0?Integer.parseInt(args[0]):1;
        int regions=args.length>1?Integer.parseInt(args[1]):64;
        int rounds=args.length>2?Integer.parseInt(args[2]):100;
        int work=args.length>3?Integer.parseInt(args[3]):30000;
        if(threads<1||threads>256||regions<1||regions>2048||rounds<10||rounds>10000||work<1||work>1000000)throw new IllegalArgumentException("out-of-range benchmark arguments");
        var positions=new ArrayList<RegionLayout.Player>();
        for(int i=0;i<regions;i++)positions.add(new RegionLayout.Player(i+1,0,100*i,0,10,i));
        var placement=new RegionScheduler.Placement(positions,List.of());
        var scratch=new long[regions+1];var timed=new long[rounds];
        for(int i=0;i<scratch.length;i++)scratch[i]=i+1;
        var kernel=new RegionScheduler.Work<Void>(){
            public void packets(RegionScheduler.Turn<Void> turn){}
            public void global(List<RegionScheduler.Escalation<Void>> unsent,RegionLayout.Snapshot map){}
            public void world(RegionScheduler.Turn<Void> turn){
                int i=(int)turn.actor();scratch[i]=calc(scratch[i],work);
            }
            public RegionScheduler.Placement barrier(){return placement;}
        };
        try(var scheduler=new RegionScheduler<Void>(threads)){
            for(int i=0;i<25;i++)scheduler.tick(kernel);
            long g=gc(),cpu0=cpu(),start=System.nanoTime();
            for(int i=0;i<rounds;i++){long t=System.nanoTime();scheduler.tick(kernel);timed[i]=System.nanoTime()-t;}
            long elapsed=System.nanoTime()-start,cpu1=cpu();Arrays.sort(timed);
            long checksum=0;for(long v:scratch)checksum=Long.rotateLeft(checksum,1)^v;
            System.out.printf(Locale.ROOT,"workers=%d regions=%d rounds=%d arithmetic_iterations=%d cpus=%d p50_ms=%.3f p95_ms=%.3f p99_ms=%.3f avg_ms=%.3f cpu_ms=%.2f gc_collections=%d checksum=%016x%n",
                threads,regions,rounds,work,Runtime.getRuntime().availableProcessors(),timed[(rounds-1)/2]/1e6,timed[(int)Math.ceil(.95*rounds)-1]/1e6,
                timed[(int)Math.ceil(.99*rounds)-1]/1e6,elapsed/1e6/rounds,(cpu1-cpu0)/1e6,gc()-g,checksum);
        }
    }
}
