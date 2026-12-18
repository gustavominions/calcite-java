package calcite.world;

// The advance_time BOOL rule from pinned Calcite calcite.calx and world/game_rule_map.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.Tag;
import java.util.Optional;

public record AdvanceTimeRule(boolean advanceTime) {
    /** Read only the known canonical value; empty means the caller confirmed the rule is absent. */
    public static AdvanceTimeRule readCanonical(Optional<Tag> value) {
        Number number = ChunkSidecarNbt.number(value.orElse(null));
        return new AdvanceTimeRule(number == null || number.doubleValue() != 0.0);
    }
}
