package calcite.oracle;

import calcite.world.HistoricalProgressTables;
import java.util.List;
import java.util.Map;

final class LegacyProgressTables {
    static final int GROUPED_COUNTERS = HistoricalProgressTables.GROUPED_COUNTERS;
    record Criterion(String group, String name) {}
    private LegacyProgressTables() {}
    static String rename(String kind, String name, int after) { return HistoricalProgressTables.rename(kind, name, after); }
    static List<Integer> advancementKeys() { return HistoricalProgressTables.advancementKeys(); }
    static String advancementAt(String name, int key) { return HistoricalProgressTables.advancementAt(name, key); }
    static Map<String, Object> groupCounters(Map<String, Object> root) { return HistoricalProgressTables.groupCounters(root); }
    static String flatten(String group, String name) { return HistoricalProgressTables.flatten(group, name); }
    static Criterion unpack(String name) {
        var result = HistoricalProgressTables.unpack(name);
        return result == null ? null : new Criterion(result.group(), result.name());
    }
}
