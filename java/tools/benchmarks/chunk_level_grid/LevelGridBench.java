package calcite.world;

import java.lang.management.ManagementFactory;
import java.util.*;
import java.util.function.LongToIntFunction;

/** Deterministic level promotion/removal/reposition trace; all observer order in digest. */
public final class LevelGridBench {
    public static void main(String[] args){
        var mode=args[0];
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();bean.setThreadAllocatedMemoryEnabled(true);
        long expected=ChunkLevelGridTraceTest.run(mode);
        for(int i=0;i<40;i++)if(ChunkLevelGridTraceTest.run(mode)!=expected)throw new AssertionError();
        for(int i=0;i<12;i++){
            long b=bean.getCurrentThreadAllocatedBytes(),cpu=bean.getCurrentThreadCpuTime();
            long result=ChunkLevelGridTraceTest.run(mode);
            if(result!=expected)throw new AssertionError();
            System.out.printf("%d %d %016x%n",bean.getCurrentThreadCpuTime()-cpu,bean.getCurrentThreadAllocatedBytes()-b,result);
        }
    }
}
