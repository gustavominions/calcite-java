package calcite.oracle;

import calcite.runtime.PlayerStatistics;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Pinned original statistics codec/mutation probe; no actual user files are read or written. */
final class StatisticsOracle {
    private StatisticsOracle() {}

    static Map<String, Object> run(Map<String, Object> inputs) {
        String json = null;
        if (inputs.containsKey("json")) {
            if (!(inputs.get("json") instanceof String text)) throw new IllegalArgumentException("`json` must be a string");
            json = text;
        }
        PlayerStatistics.Loaded loaded;
        try {
            loaded = PlayerStatistics.decode(json, "players/stats/player.json", false);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("`json` isn't JSON", ex);
        }
        if (!(inputs.getOrDefault("ops", List.of()) instanceof List<?> ops))
            throw new IllegalArgumentException("`ops` must be a list");
        var results = new ArrayList<Map<String,Object>>();
        var stats = loaded.stats();
        for (int i = 0; i < ops.size(); i++) {
            if (!(ops.get(i) instanceof List<?> op) || op.isEmpty())
                throw new IllegalArgumentException("operation " + i + " isn't a list with its name first");
            String name = textOrEmpty(op.getFirst());
            switch (name) {
                case "award" -> {
                    if (op.size() != 4)
                        throw new IllegalArgumentException("operation " + i + ": `award` takes a type, a value and a count");
                    if (!(op.get(3) instanceof Long value) || value < Integer.MIN_VALUE || value > Integer.MAX_VALUE)
                        throw new IllegalArgumentException("operation " + i + ": the count isn't an int");
                    try {
                        stats.award(textOrEmpty(op.get(1)), textOrEmpty(op.get(2)), value.intValue());
                    } catch (IllegalArgumentException ex) {
                        throw new IllegalArgumentException("operation " + i + ": " + ex.getMessage(), ex);
                    }
                }
                case "mark_all_dirty" -> stats.markAllDirty();
                case "send" -> results.add(Map.of("sent", stats.takeDirty().stream()
                        .map(c -> List.of(c.type(), c.value(), c.count())).toList()));
                case "save" -> results.add(Map.of("saved", stats.saveJson(), "lines", List.of()));
                default -> throw new IllegalArgumentException("operation " + i + ": no operation `" + name + "`");
            }
        }
        return Map.of("lines", loaded.diagnostics(), "results", results);
    }

    private static String textOrEmpty(Object value) { return value instanceof String text ? text : ""; }
}
