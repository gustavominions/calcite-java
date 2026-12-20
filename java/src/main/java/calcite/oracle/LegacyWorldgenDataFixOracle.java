package calcite.oracle;

import calcite.world.CommandSnbtPrefix;
import calcite.world.LegacyWorldgenSettings;

import java.util.Map;

final class LegacyWorldgenDataFixOracle {
    private LegacyWorldgenDataFixOracle() {}

    static Map<String, Object> run(SavedDataFixOracle.Input decoded) {
        var settings = LegacyWorldgenSettings.upgrade(decoded.root(), decoded.version());
        return Map.of("snbt", CommandSnbtPrefix.print(settings));
    }
}
