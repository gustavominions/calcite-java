package calcite.runtime;

import calcite.world.ChunkPos;
import java.util.*;
import java.lang.management.ManagementFactory;

public final class ChunkAdmissionBench {
    private static long checksum;
    private static boolean accept(PlayerChunkWorkQueue.Candidate c) {checksum=checksum*31+c.order();return (c.order()&3)!=0;}
    private static void original(ArrayList<PlayerChunkWorkQueue.Candidate> rows,int slots) {
        rows.sort(Comparator.comparingInt(PlayerChunkWorkQueue.Candidate::playerDistance).thenComparingInt(PlayerChunkWorkQueue.Candidate::loadingLevel).thenComparingInt(PlayerChunkWorkQueue.Candidate::order));
        for(var row:rows){if(slots==0)break;if(accept(row))slots--;}
    }
    public static void main(String[] args) {
        boolean candidate=Boolean.parseBoolean(args[0]);int n=Integer.parseInt(args[1]), loops=Integer.parseInt(args[2]),slots=Integer.parseInt(args[3]);boolean ordered=Boolean.parseBoolean(args[4]);
        var rng=new Random(927);var rows=new ArrayList<PlayerChunkWorkQueue.Candidate>();
        for(int i=0;i<n;i++)rows.add(new PlayerChunkWorkQueue.Candidate(new ChunkPos(i,-i),rng.nextInt(48),rng.nextInt(15),i));
        if(ordered)rows.sort(null);
        for(int i=0;i<200;i++)run(candidate,rows,slots);
        checksum=0;var bean=ManagementFactory.getThreadMXBean();long start=bean.getCurrentThreadCpuTime(),wall=System.nanoTime();
        for(int i=0;i<loops;i++)run(candidate,rows,slots);
        System.out.printf(Locale.ROOT,"candidate=%b n=%d ordered=%b slots=%d loops=%d CPU_ms=%.3f wall_ms=%.3f hash=%016x%n",candidate,n,ordered,slots,loops,(bean.getCurrentThreadCpuTime()-start)/1e6,(System.nanoTime()-wall)/1e6,checksum);
    }
    private static void run(boolean candidate,ArrayList<PlayerChunkWorkQueue.Candidate> rows,int slots){
        var copy=new ArrayList<>(rows);
        if(candidate)PlayerChunkWorkQueue.admit(copy,slots,ChunkAdmissionBench::accept);else original(copy,slots);
    }
}
