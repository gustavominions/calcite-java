package calcite.oracle;

// Detached world generation settings migration from pinned Calcite datafix/world_gen.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.world.CommandSnbtPrefix;
import calcite.world.HistoricalWorldgenSettings;

import java.util.Map;

/** All historical world generation settings, including unread dimensions and mixed generators. */
final class GeneralWorldgenDataFixOracle {
    private GeneralWorldgenDataFixOracle() {}

    static Map<String, Object> run(SavedDataFixOracle.Input decoded) {
        int from = Math.max(1343, decoded.version());
        if (from >= 4541) return Map.of("snbt", CommandSnbtPrefix.print(decoded.root()));
        try {
            var fixed = HistoricalWorldgenSettings.upgrade(decoded.root(), from, 4541);
            return Map.of("snbt", CommandSnbtPrefix.print(fixed));
        } catch (HistoricalWorldgenSettings.OldCustomWorld | HistoricalWorldgenSettings.UnreadableSettings rejected) {
            return Map.of("loads", false);
        }
    }
}
