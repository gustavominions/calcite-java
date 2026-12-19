package calcite.oracle;

import calcite.world.CommandSnbtPrefix;
import calcite.world.HistoricalScoreboard;
import calcite.wire.MinecraftProtocol;
import java.util.List;
import java.util.Map;

final class ScoreboardDataFixOracle {
    private ScoreboardDataFixOracle() {}

    static Map<String, Object> run(Map<String, Object> input, List<byte[]> blobs) {
        if (!"saved_data_scoreboard".equals(input.get("type")))
            throw new UnsupportedOperationException("outside scoreboard migration");
        var decoded = SavedDataFixOracle.decode(input, blobs);
        var fixed = HistoricalScoreboard.upgrade(decoded.root(), decoded.version(), MinecraftProtocol.DATA_VERSION);
        if (fixed.equals(decoded.root())) throw new UnsupportedOperationException("no scoreboard migration");
        return Map.of("snbt", CommandSnbtPrefix.print(fixed));
    }
}
