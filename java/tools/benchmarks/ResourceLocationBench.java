package calcite.world;

import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import java.util.Locale;

/** Measures valid resource-location normalization on the current thread. */
public final class ResourceLocationBench {
    private static volatile int sink;
    private static final String[] INPUT={
            "minecraft:stone","minecraft:worldgen/biome","minecraft:overworld",
            "stone","worldgen/placed_feature","minecraft:replaceable_by_trees"
    };

    private static void run(int count) {
        int hash=0;
        for(int i=0;i<count;i++) hash=31*hash+ClimateRouter.qualified(INPUT[i%INPUT.length]).hashCode();
        sink=hash;
    }

    public static void main(String[] args) {
        var bean=(ThreadMXBean)ManagementFactory.getThreadMXBean();
        bean.setThreadAllocatedMemoryEnabled(true);
        for(int i=0;i<5;i++) run(20000);
        for(int i=0;i<5;i++) {
            long bytes=bean.getCurrentThreadAllocatedBytes(), start=System.nanoTime();
            run(100000);
            long elapsed=System.nanoTime()-start;
            bytes=bean.getCurrentThreadAllocatedBytes()-bytes;
            System.out.printf(Locale.ROOT,"round=%d ns_per_op=%.2f bytes_per_op=%.2f hash=%d%n",
                    i,elapsed/100000.0,bytes/100000.0,sink);
        }
    }
}
