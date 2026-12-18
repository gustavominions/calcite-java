package calcite.oracle;

import calcite.world.CommandSnbtPrefix;
import calcite.world.SavedMapMigration;

import java.util.List;
import java.util.Map;

final class MapDataFixOracle {
    private MapDataFixOracle() {}

    static Map<String, Object> run(Map<String, Object> input, List<byte[]> blobs) {
        if (!"saved_data_map_data".equals(input.get("type"))) throw outside();
        var decoded = SavedDataFixOracle.decode(input, blobs);
        var fixed = SavedMapMigration.upgrade(decoded.root(), decoded.version(),
                label -> ScoreboardLabelFix.upgrade(label, decoded.version(), false));
        if (fixed.equals(decoded.root())) throw outside();
        return Map.of("snbt", CommandSnbtPrefix.print(fixed));
    }

    private static UnsupportedOperationException outside() {
        return new UnsupportedOperationException("outside the historical map marker slice");
    }
}
