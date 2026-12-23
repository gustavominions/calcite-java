import calcite.game.BlockPos;
import calcite.game.BlockPos.ChunkPos;
import calcite.game.ScheduledBlockTicks;
import calcite.game.ScheduledBlockTicks.Saved;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;

/** Allocation and time for saved chunks which are loaded but never start ticking. */
public final class SavedTickMembershipBench {
    private static long exercise(List<List<Saved>> saved) {
        var ticks = new ScheduledBlockTicks();
        for (int i = 0; i < saved.size(); i++) ticks.register(new ChunkPos(i, 0), saved.get(i));
        long digest = ticks.count();
        for (int i = 0; i < saved.size(); i++) {
            var chunk = new ChunkPos(i, 0);
            var key = saved.get(i).getLast();
            if (!ticks.has(key.kind(), key.position())) throw new AssertionError("missing saved tick");
            var packed = ticks.unload(chunk, 1000).orElseThrow();
            if (!packed.equals(saved.get(i))) throw new AssertionError("changed saved ticks");
            digest = digest * 31 + packed.hashCode();
        }
        return digest;
    }

    public static void main(String[] args) {
        var saved = new ArrayList<List<Saved>>();
        for (int i = 0; i < 1000; i++) {
            var rows = new ArrayList<Saved>();
            for (int j = 0; j < 64; j++) rows.add(new Saved(j % 5,
                    new BlockPos(i * 16 + j % 16, -32 + j / 16, 0), j, j % 4));
            saved.add(List.copyOf(rows));
        }
        var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        if (!bean.isThreadAllocatedMemorySupported()) throw new UnsupportedOperationException();
        bean.setThreadAllocatedMemoryEnabled(true);
        for (int i = 0; i < 5; i++) exercise(saved);
        for (int i = 0; i < 8; i++) {
            long bytes = bean.getCurrentThreadAllocatedBytes();
            long start = System.nanoTime();
            long digest = exercise(saved);
            long nanos = System.nanoTime() - start;
            System.out.printf("%d %d %016x%n", nanos, bean.getCurrentThreadAllocatedBytes() - bytes, digest);
        }
    }
}
