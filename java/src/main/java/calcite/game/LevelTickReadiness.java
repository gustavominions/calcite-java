package calcite.game;

// Readiness and wake ordering from pinned Calcite server/level.calx and world/distance.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.game.BlockPos.ChunkPos;
import calcite.game.ScheduledBlockTicks.Owned;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Owner-only readiness for already prepared block and fluid queues. */
public final class LevelTickReadiness {
    public record Epochs(long level, long blocks, long fluids) {}

    private final ScheduledBlockTicks blocks;
    private final ScheduledBlockTicks fluids;
    private final boolean loadsEntities;
    private final Set<ChunkPos> inBlockRange = new HashSet<>();
    private final Set<ChunkPos> tickingBodies = new HashSet<>();
    private final Set<ChunkPos> entityData = new HashSet<>();
    private final List<ChunkPos> enteredBlockRange = new ArrayList<>();
    private long epoch = 1, blockEpoch, fluidEpoch;

    public LevelTickReadiness(ScheduledBlockTicks blocks, ScheduledBlockTicks fluids, boolean loadsEntities) {
        if (blocks == fluids) throw new IllegalArgumentException("blocks and fluids need separate queues");
        this.blocks = Objects.requireNonNull(blocks);
        this.fluids = Objects.requireNonNull(fluids);
        this.loadsEntities = loadsEntities;
    }

    public Epochs epochs() { return new Epochs(epoch, blockEpoch, fluidEpoch); }

    /** Observe each applied simulation tracker change, not a later holder snapshot. */
    public void simulationLevel(ChunkPos chunk, int level) {
        Objects.requireNonNull(chunk);
        if (level > ChunkDistanceManager.BLOCK_LEVEL) inBlockRange.remove(chunk);
        else if (inBlockRange.add(chunk)) enteredBlockRange.add(chunk);
    }

    /** Apply these edges just after updating distances, including during frozen upkeep. */
    public void applyDistanceWakes() {
        for (var chunk : enteredBlockRange) wake(chunk);
        enteredBlockRange.clear();
    }

    /** A ticking body has actually been promoted; a ready holder alone does not count. */
    public void bodyPromoted(ChunkPos chunk) {
        if (tickingBodies.add(Objects.requireNonNull(chunk))) {
            wake(chunk);
            epoch++;
        }
    }

    public void bodyDemoted(ChunkPos chunk) { tickingBodies.remove(Objects.requireNonNull(chunk)); }

    /** The level has actually taken in, or removed, the chunk's entities. */
    public void entitiesLoaded(ChunkPos chunk, boolean loaded) {
        Objects.requireNonNull(chunk);
        if (loaded) {
            entityData.add(chunk);
            wake(chunk);
        } else entityData.remove(chunk);
    }

    public void simulationDistanceUpdated() { epoch++; }

    /** Finish checking and unpacking prepared containers before this pass. */
    public List<Owned> takeBlocks(long time, int limit, boolean runsNormally) {
        if (!runsNormally) return List.of();
        if (limit < 0) throw new IllegalArgumentException("negative tick limit");
        applyDistanceWakes();
        boolean recheck = blockEpoch != epoch;
        blockEpoch = epoch;
        return blocks.collect(time, limit, eligible(), recheck);
    }

    /** Check prepared containers again after executing the selected block callbacks. */
    public List<Owned> takeFluids(long time, int limit, boolean runsNormally) {
        if (!runsNormally) return List.of();
        if (limit < 0) throw new IllegalArgumentException("negative tick limit");
        applyDistanceWakes();
        boolean recheck = fluidEpoch != epoch;
        fluidEpoch = epoch;
        return fluids.collect(time, limit, eligible(), recheck);
    }

    private void wake(ChunkPos chunk) {
        blocks.wakeStalled(chunk);
        fluids.wakeStalled(chunk);
    }

    private Set<ChunkPos> eligible() {
        var eligible = new HashSet<>(inBlockRange);
        eligible.retainAll(tickingBodies);
        if (loadsEntities) eligible.retainAll(entityData);
        return eligible;
    }
}
