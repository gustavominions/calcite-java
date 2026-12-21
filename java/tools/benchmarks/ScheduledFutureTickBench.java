import calcite.game.BlockPos;
import calcite.game.BlockPos.ChunkPos;
import calcite.game.ScheduledBlockTicks;
import calcite.game.ScheduledBlockTicks.Tick;
import java.util.HashSet;

/** Times normal owner drains with 1,024 loaded chunks whose scheduled ticks are in the future. */
public final class ScheduledFutureTickBench {
    private static volatile long sink;

    public static void main(String[] args) {
        final int chunks = 1024, drains = 2048;
        var ticking = new HashSet<ChunkPos>();
        var queue = new ScheduledBlockTicks();
        for (int i = 0; i < chunks; i++) {
            var chunk = new ChunkPos(i % 32 - 16, i / 32 - 16);
            ticking.add(chunk);
            queue.register(chunk);
            queue.schedule(new Tick(1, new BlockPos(chunk.x() * 16, 64, chunk.z() * 16), 50_000L + i, 0, i));
        }
        long observed = 0;
        for (int round = 0; round < 16; round++) {
            long start = System.nanoTime();
            for (int time = 0; time < drains; time++)
                observed += queue.collect(time, 65536, ticking, true).size();
            long elapsed = System.nanoTime() - start;
            sink = observed;
            if (round >= 6) System.out.println(elapsed / (double) drains);
        }
        var all = queue.collect(100_000, 65536, ticking, true);
        if (observed != 0 || all.size() != chunks || queue.count() != 0)
            throw new AssertionError("early or missing scheduled ticks");
        long signature = 0;
        for (var tick : all) signature = 31 * signature + tick.tick().order();
        System.out.println("digest " + signature);
    }
}
