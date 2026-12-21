package calcite.game;

import calcite.game.BlockPos.ChunkPos;
import calcite.game.ScheduledBlockTicks.Tick;
import java.util.List;
import java.util.Set;

public final class ScheduledTickFutureTest {
    public static void main(String[] args) {
        var queue = new ScheduledBlockTicks();
        var zero = new ChunkPos(0, 0);
        var edge = new ChunkPos(-1, -1);
        var ticking = Set.of(zero, edge);
        queue.register(zero);
        queue.register(edge);
        var future = new Tick(1, new BlockPos(0, 2, 0), Long.MAX_VALUE, 0, 0);
        var soon = new Tick(1, new BlockPos(-1, 2, -1), -4, 0, 0);
        queue.schedule(future);
        expect(queue.collect(0, 5, ticking).isEmpty());
        queue.schedule(soon);
        expect(queue.collect(-4, 0, ticking).isEmpty());
        expect(queue.collect(-4, 1, Set.of(zero), false).isEmpty());
        expect(queue.collect(-4, 1, ticking, false).isEmpty());
        queue.wakeStalled(edge);
        expect(queue.collect(-4, 1, ticking, false).equals(List.of(new ScheduledBlockTicks.Owned(edge, soon))));
        expect(queue.collect(Long.MAX_VALUE - 1, 5, ticking).isEmpty());
        expect(queue.collect(Long.MAX_VALUE, 5, ticking).equals(List.of(new ScheduledBlockTicks.Owned(zero, future))));
        expect(queue.count() == 0);
        System.out.println("Scheduled tick future bound: exact early, stalled, zero-key and max-time behavior");
    }

    private static void expect(boolean condition) {
        if (!condition) throw new AssertionError();
    }
}
