package calcite.game;

import calcite.game.BlockPos.ChunkPos;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.game.ScheduledBlockTicks.Tick;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Relocated container cases from Calx #1320, src/test/region_ticks.calx. */
public final class RelocatedScheduledTicksTest {
    private static final ChunkPos P = new ChunkPos(1, 0), K = new ChunkPos(10, 0);
    private static final Set<ChunkPos> BOTH = Set.of(P, K);

    private static Saved saved(int x, int delay) {
        return new Saved(1, new BlockPos(x, 64, 3), delay, 0);
    }

    private static void eq(Object got, Object expected) {
        if (!Objects.equals(expected, got)) throw new AssertionError(got + " != " + expected);
    }

    private static List<Integer> take(ScheduledBlockTicks q, int time, Set<ChunkPos> ticking) {
        return q.collect(time, 10, ticking, false).stream().map(row -> row.tick().position().x()).toList();
    }

    private static void waitsForOwner() {
        var q = new ScheduledBlockTicks();
        q.register(P, List.of(saved(165, 5), saved(20, 10)));
        q.register(K);
        q.unpack(P, 0);
        eq(q.nextTicks(), List.of(Map.entry(K.pack(), 5L)));
        eq(take(q, 5, BOTH), List.of());
        eq(q.nextTicks(), List.of());
        q.schedule(new Tick(2, new BlockPos(19, 64, 4), 15, 0, 1));
        eq(take(q, 15, BOTH), List.of());
        eq(q.count(P), 3);

        q.schedule(new Tick(2, new BlockPos(21, 64, 3), 4, 0, 2));
        eq(take(q, 15, BOTH), List.of(21, 165, 20, 19));
        eq(q.count(), 0L);
    }

    private static void heldChunkIsRetimed() {
        var q = new ScheduledBlockTicks();
        q.register(K, List.of(saved(166, 20)));
        q.unpack(K, 0);
        q.register(P, List.of(saved(165, 5)));
        q.unpack(P, 0);
        eq(q.nextTicks(), List.of(Map.entry(K.pack(), 5L)));
        eq(take(q, 5, Set.of(P)), List.of());
        eq(q.nextTicks(), List.of(Map.entry(K.pack(), 20L)));
        eq(take(q, 19, BOTH), List.of());
        eq(take(q, 20, BOTH), List.of(166));
        eq(q.count(P), 1);
    }

    private static void clearingFirstNotifiesPosition() {
        var q = new ScheduledBlockTicks();
        q.register(P, List.of(saved(20, 5), saved(165, 7)));
        q.unpack(P, 0);
        var first = new BlockPos(20, 64, 3);
        q.clearArea(first, first);
        eq(Set.copyOf(q.nextTicks()), Set.of(Map.entry(P.pack(), 5L), Map.entry(K.pack(), 7L)));
        eq(take(q, 5, Set.of()), List.of());
        eq(Set.copyOf(q.nextTicks()), Set.of(Map.entry(P.pack(), 7L), Map.entry(K.pack(), 7L)));
        eq(take(q, 7, BOTH), List.of(165));
        eq(q.nextTicks(), List.of());
    }

    private static void stalledReplaced() {
        var q = new ScheduledBlockTicks();
        q.register(K, List.of(saved(166, 5)));
        q.unpack(K, 0);
        eq(take(q, 5, Set.of()), List.of());
        q.register(K, List.of(saved(166, 20))); // saved delays are not queue entries until unpack.
        eq(take(q, 6, Set.of()), List.of());
        eq(q.nextTicks(), List.of());
        q.unpack(K, 6);
        eq(take(q, 26, BOTH), List.of(166));
    }

    public static void main(String[] args) {
        waitsForOwner();
        heldChunkIsRetimed();
        clearingFirstNotifiesPosition();
        stalledReplaced();
    }
}
