package calcite.world;

// BlockStateStructureTemplateFix from pinned Calcite datafix/flattening.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

final class HistoricalTemplatePalette {
    private HistoricalTemplatePalette() {}

    private static final class Table {
        static final Map<String,Integer> IDS = load();

        private static Map<String,Integer> load() {
            var result = new HashMap<String,Integer>();
            try (var in = HistoricalTemplatePalette.class.getResourceAsStream("legacy-template-states.tsv")) {
                if (in == null) throw new IOException("missing legacy template state table");
                try (var reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line=reader.readLine()) != null) {
                        if (line.startsWith("#")) continue;
                        int at = line.lastIndexOf('\t');
                        result.put(line.substring(0,at),Integer.parseInt(line.substring(at+1)));
                    }
                }
            } catch (IOException | RuntimeException failure) { throw new ExceptionInInitializerError(failure); }
            return Map.copyOf(result);
        }
    }

    static CompoundTag upgrade(CompoundTag state) {
        var fields = state.children();
        if (!(fields.get("Name") instanceof StringTag name)
                || !Set.of("Name","Properties").containsAll(fields.keySet())) return state;
        var pairs = new TreeMap<String,String>();
        if (fields.containsKey("Properties")) {
            if (!(fields.get("Properties") instanceof CompoundTag properties)) return state;
            for (var p : properties.children().entrySet()) {
                if (!(p.getValue() instanceof StringTag text)) return state;
                pairs.put(p.getKey(),text.value());
            }
        }
        String key = name.value();
        if (!pairs.isEmpty()) {
            var suffix = new java.util.StringJoiner(",","[","]");
            pairs.forEach((k,v) -> suffix.add(k+"="+v));
            key += suffix;
        }
        Integer index = Table.IDS.get(key);
        if (index == null) return state;
        CompoundTag fixed = HistoricalChunkPalette.legacyTemplateState(index);
        return fixed == null ? state : fixed;
    }
}
