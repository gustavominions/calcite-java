package calcite.world;

// The noted-chunk pass from pinned Calcite server/level.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.game.BlockPos.ChunkPos;
import calcite.game.ScheduledBlockTicks;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Owner-only preparation for noted chunks; registration and becoming sendable are separate. */
public final class PreparedTickChecks {
    public interface Work {
        /** Empty means not FULL, not a FULL chunk with an empty pair of queues. */
        Optional<SavedChunkTicks.Queues> fullTicks(ChunkPos chunk);
        boolean sendable(ChunkPos chunk);
        default void registered(ChunkPos chunk) {}
        default void beforeUnpack(ChunkPos chunk) {}
    }

    private final ScheduledBlockTicks blocks;
    private final ScheduledBlockTicks fluids;
    private final LinkedHashSet<ChunkPos> noted = new LinkedHashSet<>();

    public PreparedTickChecks(ScheduledBlockTicks blocks, ScheduledBlockTicks fluids) {
        this.blocks = Objects.requireNonNull(blocks);
        this.fluids = Objects.requireNonNull(fluids);
        if (blocks == fluids) throw new IllegalArgumentException("blocks and fluids need separate queues");
    }

    public void note(ChunkPos chunk) { noted.add(Objects.requireNonNull(chunk)); }

    /** Check a batch before a drain; notes made during a hook wait for the next check. */
    public void check(long gameTime, Work work) {
        Objects.requireNonNull(work);
        var keys = List.copyOf(noted);
        noted.clear();
        for (var chunk : keys) {
            boolean already = blocks.loaded(chunk);
            if (already != fluids.loaded(chunk)) throw new IllegalStateException("chunk tick queues are not paired");
            if (already) continue;
            var saved = work.fullTicks(chunk);
            if (saved.isEmpty()) continue;
            var queues = saved.orElseThrow();
            blocks.register(chunk, queues.blocks());
            fluids.register(chunk, queues.fluids());
            work.registered(chunk);
        }
        for (var chunk : keys) {
            if (!work.sendable(chunk)) continue;
            work.beforeUnpack(chunk);
            blocks.unpack(chunk, gameTime);
            fluids.unpack(chunk, gameTime);
        }
    }
}
