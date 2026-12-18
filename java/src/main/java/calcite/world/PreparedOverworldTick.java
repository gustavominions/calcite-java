package calcite.world;

// Saved-world tick ordering from pinned Calcite server/network.calx and server/level.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.game.BlockPos.ChunkPos;
import calcite.game.ScheduledBlockTicks;
import calcite.game.ScheduledBlockTicks.Owned;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.LongTag;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.IntUnaryOperator;
import java.util.function.LongConsumer;
import java.util.function.Supplier;

/** The owner-only time and scheduled-work slice of a single, already prepared Overworld. */
public final class PreparedOverworldTick {
    public record Snapshot(CompoundTag levelTime, CompoundTag clockData, Map<ChunkPos, CompoundTag> chunkFields) {
        public Snapshot { chunkFields = Map.copyOf(chunkFields); }
    }

    public record Readiness(List<ChunkPos> sendable, Set<ChunkPos> ticking) {
        public Readiness {
            sendable = List.copyOf(sendable);
            ticking = Set.copyOf(ticking);
            if (!sendable.containsAll(ticking)) throw new IllegalArgumentException("ticking chunks must be sendable");
        }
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

    /** Load the prepared fields without making any chunk tick or rebasing its saved delays. */
    public static PreparedOverworldTick restore(Snapshot saved, SavedChunkTicks codec) {
        var metadata = LevelData.parse(saved.levelTime());
        var clocks = SavedWorldClocks.load(Optional.of(saved.clockData()));
        var blocks = new ScheduledBlockTicks();
        var fluids = new ScheduledBlockTicks();
        for (var entry : saved.chunkFields().entrySet()) {
            var queues = codec.read(entry.getKey(), entry.getValue());
            blocks.register(entry.getKey(), queues.blocks());
            fluids.register(entry.getKey(), queues.fluids());
        }
        return new PreparedOverworldTick(metadata, clocks, blocks, fluids);
    }

    /** A settled pass may make already prepared chunks sendable before the next world tick. */
    public void makeSendable(List<ChunkPos> chunksInOwnerOrder) {
        for (var chunk : chunksInOwnerOrder) {
            blocks.unpack(chunk, gameTime);
            fluids.unpack(chunk, gameTime);
        }
    }

    /** Stage the position-bound proto ticks from a completed mark pass, without making it tick. */
    boolean registerGeneratedPending(GeneratedPostMarks.Pending pending) {
        var position = pending.position();
        var owner = new ChunkPos(position.x(), position.z());
        if (blocks == fluids || blocks.loaded(owner) || fluids.loaded(owner)) return false;
        var ticks = pending.ticks();
        if (!ownedProtoTicks(owner, ticks.blocks()) || !ownedProtoTicks(owner, ticks.fluids())) return false;
        if (!pending.claim()) return false;
        blocks.register(owner, ticks.blocks());
        fluids.register(owner, ticks.fluids());
        return true;
    }

    private static boolean ownedProtoTicks(ChunkPos owner, List<Saved> ticks) {
        return ticks.stream().allMatch(tick -> tick.delay() == 0 && tick.position().chunk().equals(owner));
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

    /** The saved timer queue drains at the new game time, before block and fluid work. */
    public void tickTime(boolean runsNormally, SavedScheduledFunctions scheduled,
                         BiConsumer<Long, SavedScheduledFunctions.Callback> dueFunction) {
        tickTime(runsNormally, now -> scheduled.runDue(now, callback -> dueFunction.accept(now, callback)));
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

    /** Recheck prepared ticks before each collection; sendable does not imply entities are ready. */
    public void runReadyScheduled(boolean runsNormally, Supplier<Readiness> readiness,
                                  Consumer<Owned> blockWork, Consumer<Owned> fluidWork) {
        runScheduled(runsNormally, () -> {
            var state = readiness.get();
            makeSendable(state.sendable());
            return state.ticking();
        }, blockWork, fluidWork);
    }

    /** Drain blocks before selecting fluids, which can be changed by the block callbacks. */
    public void runScheduled(boolean runsNormally, Supplier<Set<ChunkPos>> tickingChunks,
                             Consumer<Owned> blockWork, Consumer<Owned> fluidWork) {
        if (!runsNormally) return;
        blocks.collect(gameTime, MAX_TICKS, tickingChunks.get()).forEach(blockWork);
        fluids.collect(gameTime, MAX_TICKS, tickingChunks.get()).forEach(fluidWork);
    }
}
