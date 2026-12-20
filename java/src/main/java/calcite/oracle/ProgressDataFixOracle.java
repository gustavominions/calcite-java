package calcite.oracle;

import calcite.world.HistoricalLenientText;
import calcite.world.HistoricalPlayerProgress;
import calcite.wire.MinecraftProtocol;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Detached migrations of typed statistics and advancement criteria from modern JSON saves. */
final class ProgressDataFixOracle {
    private static final Set<String> INPUT = Set.of("type", "json", "version");

    private ProgressDataFixOracle() {}

    static Map<String, Object> run(Map<String, Object> input, List<byte[]> blobs) {
        return run(input, blobs, true, false);
    }

    static Map<String, Object> run(Map<String, Object> input, List<byte[]> blobs, boolean modern, boolean legacy) {
        boolean statistics = "stats".equals(input.get("type"));
        if (!(statistics || "advancements".equals(input.get("type"))) || !INPUT.containsAll(input.keySet())
                || !input.containsKey("json")) throw outside();
        if (!blobs.isEmpty()) throw new IllegalArgumentException("progress JSON takes no blobs");
        if (!(input.get("json") instanceof String text)) throw new IllegalArgumentException("`json` must be a string");
        if (text.length() > 65_536) throw outside();
        Object document;
        try { document = HistoricalLenientText.parseProgress(text); }
        catch (IllegalArgumentException unsupported) { throw outside(); }
        if (!(document instanceof Map<?, ?> root)) throw outside();
        int from = version(input, root);
        if (from < 1343 || from < 2700 && !legacy || from >= 2700 && !modern
                || from > MinecraftProtocol.DATA_VERSION) throw outside();

        var source = copy(root);
        if (!statistics) source.remove("DataVersion");
        // Beyond the last fix the wrapper still strips the advancement version and sorts the document.
        if (from >= (statistics ? 5012 : 4769)) return encoded(source);
        Map<String, Object> changed;
        try { changed = HistoricalPlayerProgress.fix(statistics, source, from); }
        catch (HistoricalPlayerProgress.InvalidProgress rejected) { return Map.of("loads", false); }
        if (changed.equals(source)) throw outside();
        return encoded(changed);
    }

    private static Map<String, Object> encoded(Object document) {
        return Map.of("json", WorldFolderProgress.encode(sorted(document), false));
    }

    private static int version(Map<String, Object> input, Map<?, ?> root) {
        if (!input.containsKey("version")) {
            Integer from = WorldFolderProgress.version(root);
            return from == null ? 1343 : from;
        }
        if (!(input.get("version") instanceof String text)) throw new IllegalArgumentException("`version` must be a string");
        try {
            if (!text.matches("[+-]?[0-9]+")) throw new NumberFormatException();
            return (int)Long.parseLong(text);
        } catch (NumberFormatException invalid) {
            throw new IllegalArgumentException("`version` must be a decimal 64-bit integer");
        }
    }

    private static LinkedHashMap<String, Object> copy(Map<?, ?> entries) {
        var map = new LinkedHashMap<String, Object>();
        entries.forEach((k, v) -> map.put((String)k, v));
        return map;
    }

    private static Object sorted(Object value) {
        if (value instanceof Map<?, ?> fields) {
            var ordered = new TreeMap<String, Object>((a, b) -> Arrays.compareUnsigned(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8)));
            fields.forEach((k, v) -> ordered.put((String)k, sorted(v)));
            return ordered;
        }
        if (value instanceof List<?> rows) return rows.stream().map(ProgressDataFixOracle::sorted).toList();
        return value;
    }

    private static UnsupportedOperationException outside() {
        return new UnsupportedOperationException("outside the modern progress migration slice");
    }
}
