package calcite.game;

import calcite.game.BlockPos.ChunkPos;
import calcite.game.ScheduledBlockTicks.Tick;
import java.util.List;
import java.util.Set;

public final class ScheduledStalledWakeTest {
    public static void main(String[] args) {
        var a = new ChunkPos(0, 0); var b = new ChunkPos(1, 0);
        var ready = Set.of(a,b);
        var q = new ScheduledBlockTicks(); q.register(a); q.register(b);
        var overdue = new Tick(0,new BlockPos(0,1,0),-10,0,0);
        var future = new Tick(0,new BlockPos(16,1,0),10,0,1);
        q.schedule(overdue); q.schedule(future);
        expect(q.collect(0, 4, Set.of(), false).isEmpty());
        expect(q.collect(5, 4, ready, false).isEmpty());
        expect(q.collect(10, 4, ready, false).equals(List.of(new ScheduledBlockTicks.Owned(b, future))));
        expect(q.collect(-11, 4, ready, true).isEmpty()); // rewind and clear stall
        expect(q.collect(-10, 4, ready, false).equals(List.of(new ScheduledBlockTicks.Owned(a, overdue))));
        q.schedule(overdue);
        expect(q.collect(0, 4, Set.of(), false).isEmpty());
        var immediate = new Tick(1,new BlockPos(1,1,0),Long.MIN_VALUE,0,4);
        q.schedule(immediate); // new head wakes owner
        expect(q.collect(Long.MIN_VALUE, 4, Set.of(a), false).equals(List.of(new ScheduledBlockTicks.Owned(a, immediate))));
        expect(q.collect(0, 4, Set.of(), false).isEmpty());
        q.unload(a, 0); q.register(a); q.wakeStalled(a);
        expect(q.collect(Long.MAX_VALUE, 4, ready, false).isEmpty());
        System.out.println("stalled scheduler: wake, replacement, mixed future, time rewind and unload");
    }
    private static void expect(boolean v) { if (!v) throw new AssertionError(); }
}
