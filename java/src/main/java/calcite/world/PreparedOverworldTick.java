package calcite.world;

// Saved-world tick ordering from pinned Calcite server/network.calx and server/level.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.game.BlockPos.ChunkPos;
import calcite.game.ScheduledBlockTicks;
import calcite.game.ScheduledBlockTicks.Owned;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.LongTag;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.IntUnaryOperator;
import java.util.function.LongConsumer;
import java.util.function.Supplier;

/** The owner-only time and scheduled-work slice of a single, already prepared Overworld. */
public final class PreparedOverworldTick {
    public record Snapshot(CompoundTag levelTime, CompoundTag clockData, Map<ChunkPos, CompoundTag> chunkFields) {
        public Snapshot { chunkFields = Map.copyOf(chunkFields); }
    }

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

    public record EnvironmentTick(PreparedOverworldEnvironment.Sky sky, List<PreparedOverworldEnvironment.Event> changes) {
        public EnvironmentTick { changes = List.copyOf(changes); }
    }

    /** After the global clocks and before tickTime in a level with no sleepers. */
    public EnvironmentTick updateEnvironment(PreparedOverworldEnvironment environment, boolean runsNormally,
                                             boolean advanceWeather, IntUnaryOperator nextInt) {
        var changes = environment.advanceWeather(runsNormally, advanceWeather, nextInt);
        return new EnvironmentTick(environment.sky(clocks), changes);
    }

    /** The Overworld's level bumps shared game time even when the clock game rule is off. */
    public void tickTime(boolean runsNormally, LongConsumer dueFunctions) {
        if (runsNormally) dueFunctions.accept(++gameTime);
    }

    /** The prepared save fields at this owner boundary, without unloading queues or marking clocks clean. */
    public Snapshot snapshot(List<ChunkPos> chunks, SavedChunkTicks codec) {
        var fields = new HashMap<ChunkPos, CompoundTag>();
        for (var chunk : chunks) {
            var block = blocks.save(chunk, gameTime);
            if (block.isEmpty()) continue;
            var queues = new SavedChunkTicks.Queues(block.orElseThrow(), fluids.save(chunk, gameTime).orElse(List.of()));
            fields.put(chunk, codec.pack(gameTime, queues));
        }
        return new Snapshot(new CompoundTag(Map.of("Time", new LongTag(gameTime))), clocks.pack(), fields);
    }

    /** Drain blocks before selecting fluids, which can be changed by the block callbacks. */
    public void runScheduled(boolean runsNormally, Supplier<Set<ChunkPos>> tickingChunks,
                             Consumer<Owned> blockWork, Consumer<Owned> fluidWork) {
        if (!runsNormally) return;
        blocks.collect(gameTime, MAX_TICKS, tickingChunks.get()).forEach(blockWork);
        fluids.collect(gameTime, MAX_TICKS, tickingChunks.get()).forEach(fluidWork);
    }
}
