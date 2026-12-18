package calcite.world;

// Saved-world tick ordering from pinned Calcite server/network.calx and server/level.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.game.BlockPos.ChunkPos;
import calcite.game.ScheduledBlockTicks;
import calcite.game.ScheduledBlockTicks.Owned;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import java.util.function.Supplier;

/** The owner-only time and scheduled-work slice of a single, already prepared Overworld. */
public final class PreparedOverworldTick {
    private static final int MAX_TICKS = 65_536;
    private final ScheduledBlockTicks blocks;
    private final ScheduledBlockTicks fluids;
    private long gameTime;
    private SavedWorldClocks clocks;

    public PreparedOverworldTick(LevelData metadata, SavedWorldClocks clocks,
                                 ScheduledBlockTicks blocks, ScheduledBlockTicks fluids) {
        this.gameTime = metadata.time();
        this.clocks = Objects.requireNonNull(clocks);
        this.blocks = Objects.requireNonNull(blocks);
        this.fluids = Objects.requireNonNull(fluids);
    }

    public long gameTime() { return gameTime; }
    public SavedWorldClocks clocks() { return clocks; }

    /** Global phase after the ready/pause gate and tick-rate update, before level work. */
    public void advanceClocks(boolean runsNormally, boolean advanceTime) {
        clocks = clocks.tick(runsNormally, advanceTime);
    }

    /** The Overworld's level bumps shared game time even when the clock game rule is off. */
    public void tickTime(boolean runsNormally, LongConsumer dueFunctions) {
        if (runsNormally) dueFunctions.accept(++gameTime);
    }

    /** Drain blocks before selecting fluids, which can be changed by the block callbacks. */
    public void runScheduled(boolean runsNormally, Supplier<Set<ChunkPos>> tickingChunks,
                             Consumer<Owned> blockWork, Consumer<Owned> fluidWork) {
        if (!runsNormally) return;
        blocks.collect(gameTime, MAX_TICKS, tickingChunks.get()).forEach(blockWork);
        fluids.collect(gameTime, MAX_TICKS, tickingChunks.get()).forEach(fluidWork);
    }
}
