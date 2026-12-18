package calcite.world;

// The entity-ticking gate comes from pinned Calcite server/level.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.game.ChunkDistanceManager;
import calcite.game.ExperienceOrb;
import calcite.wire.NbtCodec.CompoundTag;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;

/** One owner-phase tick and save cut for an already prepared experience orb. */
public final class PreparedOrbRecord {
    private PreparedOrbRecord() {}

    public record Step(Optional<CompoundTag> entity, boolean changed) {}

    /**
     * The caller supplies the owner's current listed/simulation state, not terrain sendability.
     * Pending arrivals only become eligible next pass. After expiry the caller discards this
     * resident instead of submitting it again with the old source record.
     */
    public static Step tick(ExperienceOrb orb, CompoundTag original, boolean runsNormally, boolean listed,
                            int simulationLevel, long gameTime, ExperienceOrb.World world,
                            List<ExperienceOrb.Player> players, List<ExperienceOrb.Player> away) {
        if (!runsNormally || !listed || simulationLevel > ChunkDistanceManager.ENTITY_LEVEL)
            return new Step(Optional.of(original), false);
        orb.tick(world, gameTime, players, away);
        if (orb.removed()) return new Step(Optional.empty(), true);
        var fields = new LinkedHashMap<>(original.children());
        orb.saveMotionFields(fields);
        orb.saveTickFields(fields);
        return new Step(Optional.of(new CompoundTag(fields)), true);
    }
}
