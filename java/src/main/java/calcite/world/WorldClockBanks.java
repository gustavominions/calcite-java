package calcite.world;

// Effective clocks from pinned Calcite server/play.calx, server/network.calx and world/clocks.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Immutable state of already prepared raw clock banks. */
public record WorldClockBanks(SavedWorldClocks global, Map<String, SavedWorldClocks> overrides) {
    public record Reading(String name, long totalTicks, float partialTick, float effectiveRate) {}

    public WorldClockBanks {
        Objects.requireNonNull(global);
        overrides = Map.copyOf(overrides);
    }

    /** An explicit local bank replaces the entire global bank, even if loaded from an empty payload. */
    public SavedWorldClocks effective(String dimension) {
        return overrides.getOrDefault(Objects.requireNonNull(dimension), global);
    }

    /** At the accepted global phase, step the shared bank once and every override, even inactive ones. */
    public WorldClockBanks tick(boolean runsNormally, boolean advanceTime) {
        if (!runsNormally || !advanceTime) return this;
        var shared = global.tick(true, true);
        var locals = new HashMap<String, SavedWorldClocks>();
        overrides.forEach((dimension, bank) -> locals.put(dimension, bank.tick(true, true)));
        return new WorldClockBanks(shared, locals);
    }

    public List<Reading> readings(String dimension, boolean advanceTime) {
        return effective(dimension).clocks().stream().map(clock -> new Reading(clock.name(), clock.totalTicks(),
                clock.partialTick(), advanceTime && !clock.paused() ? clock.rate() : 0.0f)).toList();
    }
}
