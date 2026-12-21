import calcite.game.BlockPos;
import calcite.game.BlockPos.ChunkPos;
import calcite.game.ScheduledBlockTicks;
import calcite.game.ScheduledBlockTicks.Tick;
import java.util.HashSet;
import java.util.Random;

/** Schedule and drain active, staggered and stalled ticks in loaded chunks. */
public final class ScheduledBusyTickBench {
    private static volatile long sink;

    public static void main(String[] args) {
        boolean mixed = args.length > 0 && args[0].equals("mixed");
        int chunks = 384, perChunk = 48, repeat = 4;
        var ticking = new HashSet<ChunkPos>();
        var all = new HashSet<ChunkPos>();
        var source = new ChunkPos[chunks];
        var random = new Random(42);
        int active = 0;
        for (int i = 0; i < chunks; i++) {
            source[i] = new ChunkPos(i % 32 - 16, i / 32 - 6);
            all.add(source[i]);
            if (!mixed || i % 4 != 0) { ticking.add(source[i]); active++; }
        }
        long signature = 0;
        int count = chunks * perChunk;
        Tick[] fixture = new Tick[count];
        for (int i = 0; i < chunks; i++) for (int j = 0; j < perChunk; j++) {
            var c = source[i];
            var p = new BlockPos(c.x() * 16 + (j & 15), 65 + (j >> 4), c.z() * 16 + (j & 7));
            long trigger = mixed && j % 3 == 0 ? 100 : 1;
            fixture[i * perChunk + j] = new Tick(j % 5, p, trigger, random.nextInt(7) - 3, (i * 3 + j) % 31);
        }

        for (int round = 0; round < 16; round++) {
            long enqueued = 0, drained = 0;
            for (int r = 0; r < repeat; r++) {
                var queue = new ScheduledBlockTicks();
                for (var c : source) queue.register(c);
                long start = System.nanoTime();
                for (var t : fixture) queue.schedule(t);
                enqueued += System.nanoTime() - start;
                start = System.nanoTime();
                var scheduled = queue.collect(1, 65536, ticking, false);
                drained += System.nanoTime() - start;
                int expected = mixed ? active * (perChunk - perChunk / 3) : count;
                if (scheduled.size() != expected) throw new AssertionError(scheduled.size() + " != " + expected);
                for (var t : scheduled) signature = 31 * signature + t.tick().position().pack();
                var later = queue.collect(100, 65536, all, true);
                if (later.size() + scheduled.size() != count || queue.count() != 0)
                    throw new AssertionError("lost ticks");
                for (var t : later) signature = 31 * signature + t.tick().position().pack();
            }
            sink = signature;
            if (round >= 6)
                System.out.printf(java.util.Locale.ROOT, "%.3f %.3f%n", enqueued/(double)repeat, drained/(double)repeat);
        }
        System.out.println("digest " + signature);
    }
}
