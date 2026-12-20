package calcite.world;

// Port of pinned Calcite's datafix/legacy.calx progress tables (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.data.JsonReader.NumberToken;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class HistoricalProgressTables {
    public static final int GROUPED_COUNTERS = 14516;
    private static final String RESOURCE = "/calcite/oracle/progress-legacy-26.4.1.tsv";
    private record Fix(int key, Map<String, String> names) {}
    public record Criterion(String group, String name) {}
    private record Tables(Map<String, Map<String, String>> legacy, Map<String, List<Fix>> renames) {}
    private static final Tables TABLES = load();

    private HistoricalProgressTables() {}

    public static String rename(String kind, String name, int after) {
        return rename(kind, name, after, Integer.MAX_VALUE);
    }

    static String rename(String kind, String name, int after, int upto) {
        for (var fix : TABLES.renames.getOrDefault(kind, List.of()))
            if (fix.key > after && fix.key <= upto) name = fix.names.getOrDefault(name, name);
        return name;
    }

    public static List<Integer> advancementKeys() {
        return TABLES.renames.get("advancement").stream().map(Fix::key).toList();
    }

    public static String advancementAt(String name, int key) {
        for (var fix : TABLES.renames.get("advancement"))
            if (fix.key == key) return fix.names.getOrDefault(name, name);
        return name;
    }

    public static Map<String, Object> groupCounters(Map<String, Object> root) {
        var groups = new LinkedHashMap<String, Map<String, Object>>();
        root.forEach((key, value) -> {
            if (value instanceof NumberToken) {
                var criterion = unpack(key);
                if (criterion != null) groups.computeIfAbsent(criterion.group, ignored -> new LinkedHashMap<>())
                        .put(criterion.name, value);
            }
        });
        return Map.of("stats", groups);
    }

    public static Criterion unpack(String key) {
        if (lookup("legacy_skip", key) != null) return null;
        String stat = lookup("legacy_custom", key);
        if (stat != null) return new Criterion("minecraft:custom", stat);
        int first = key.indexOf('.');
        int second = first < 0 ? -1 : key.indexOf('.', first + 1);
        if (second < 0) return null;
        String prefix = key.substring(0, second);
        String name = key.substring(second + 1).replace('.', ':');
        if (prefix.equals("stat.mineBlock")) return new Criterion("minecraft:mined", flatten("legacy_block", name));
        String item = lookup("legacy_item_group", prefix);
        if (item != null) return new Criterion(item, flatten("legacy_item", name));
        String entity = lookup("legacy_entity_group", prefix);
        if (entity != null) return new Criterion(entity, flatten("legacy_entity", name));
        return null;
    }

    private static String lookup(String group, String name) {
        return TABLES.legacy.get(group).get(name);
    }

    public static String flatten(String group, String name) {
        return TABLES.legacy.get(group).getOrDefault(name, name);
    }

    private static Tables load() {
        var legacy = new LinkedHashMap<String, Map<String, String>>();
        var renames = new LinkedHashMap<String, List<Fix>>();
        try (var source = HistoricalProgressTables.class.getResourceAsStream(RESOURCE)) {
            if (source == null) throw new IOException("missing legacy progress tables");
            try (var reader = new BufferedReader(new InputStreamReader(source, StandardCharsets.UTF_8))) {
                for (String line; (line = reader.readLine()) != null; ) {
                    if (line.isBlank() || line.startsWith("#")) continue;
                    String[] row = line.split("\t", -1);
                    if (row.length != 4) throw new IOException("invalid legacy progress table row");
                    int key = Integer.parseInt(row[1]);
                    if (key == 0) legacy.computeIfAbsent(row[0], ignored -> new LinkedHashMap<>()).put(row[2], row[3]);
                    else {
                        var fixes = renames.computeIfAbsent(row[0], ignored -> new ArrayList<>());
                        if (fixes.isEmpty() || fixes.getLast().key != key) fixes.add(new Fix(key, new LinkedHashMap<>()));
                        if (fixes.getLast().names.put(row[2], row[3]) != null)
                            throw new IOException("duplicate rule in legacy progress tables");
                    }
                }
            }
        } catch (IOException bad) {
            throw new IllegalStateException("cannot read legacy progress tables", bad);
        }
        return new Tables(legacy, renames);
    }
}
