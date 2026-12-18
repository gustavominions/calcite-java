package calcite.oracle;

import calcite.wire.NbtCodec.StringTag;
import calcite.world.CommandSnbtPrefix;
import calcite.world.LegacyWorldgenSettings;

import java.util.Map;

final class LegacyWorldgenDataFixOracle {
    private LegacyWorldgenDataFixOracle() {}

    static Map<String, Object> run(SavedDataFixOracle.Input decoded) {
        var preset = decoded.root().children().get("generatorName");
        var settings = preset instanceof StringTag name && name.value().equalsIgnoreCase("buffet")
                ? LegacyBuffetWorldgen.upgrade(decoded.root(), decoded.version())
                : LegacyWorldgenSettings.upgrade(decoded.root(), decoded.version());
        return Map.of("snbt", CommandSnbtPrefix.print(settings));
    }
}
