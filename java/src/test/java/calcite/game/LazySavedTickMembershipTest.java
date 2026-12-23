package calcite.game;

import calcite.game.BlockPos.ChunkPos;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.game.ScheduledBlockTicks.Tick;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Parked saved membership is observed without changing saved order or delay. */
public final class LazySavedTickMembershipTest {
    private static void equal(Object actual, Object expected) {
        if (!Objects.equals(actual, expected)) throw new AssertionError(actual + " != " + expected);
    }

    public static void main(String[] args) {
        var chunk = new ChunkPos(-2, 3);
        var pos = new BlockPos(-31, -16, 48);
        var other = pos.offset(1, 0, 0);
        var saved = List.of(new Saved(1, pos, 3, -1), new Saved(2, pos, 2, 0));
        var ticks = new ScheduledBlockTicks();

        ticks.register(chunk, saved);
        equal(ticks.has(1, pos), true);
        equal(ticks.has(2, pos), true);
        equal(ticks.has(3, pos), false);
        equal(ticks.has(1, other), false);
        equal(ticks.save(chunk, 900).orElseThrow(), saved);
        equal(ticks.collect(900, 10, Set.of(chunk)), List.of());
        equal(ticks.unload(chunk, 1000).orElseThrow(), saved);

        ticks.register(chunk, saved);
        equal(ticks.schedule(new Tick(1, pos, 1, 0, 5)), true);
        equal(ticks.count(chunk), 2);
        equal(ticks.schedule(new Tick(1, other, 105, 0, 9)), true);
        equal(ticks.count(chunk), 3);
        ticks.clearArea(other, other);
        equal(ticks.has(1, other), false);
        equal(ticks.save(chunk, 100).orElseThrow(), saved);
        ticks.unpack(chunk, 100);
        equal(ticks.collect(101, 10, Set.of(chunk)), List.of());
        equal(ticks.collect(102, 10, Set.of(chunk)),
                List.of(new ScheduledBlockTicks.Owned(chunk, new Tick(2, pos, 102, 0, -1))));
        equal(ticks.has(2, pos), false);
        equal(ticks.has(1, pos), true);
        equal(ticks.collect(103, 10, Set.of(chunk)),
                List.of(new ScheduledBlockTicks.Owned(chunk, new Tick(1, pos, 103, -1, -2))));
        equal(ticks.has(1, pos), false);

        // First unpack without any mutation must build exactly the same membership.
        ticks.register(chunk, saved);
        ticks.unpack(chunk, 200);
        equal(ticks.has(1, pos), true);
        equal(ticks.has(2, pos), true);
        equal(ticks.save(chunk, 200).orElseThrow(), saved);
        ticks.clearArea(pos, pos);
        equal(ticks.count(chunk), 0);
        equal(ticks.has(1, pos), false);
    }
}
