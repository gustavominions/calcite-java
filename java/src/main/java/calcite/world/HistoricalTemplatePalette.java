package calcite.world;

// BlockStateStructureTemplateFix from pinned Calcite datafix/flattening.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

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

    // The legacy state table includes literal FILTER_ME states. Chunk palettes
    // treat these as air, but the template fix copies the table entry verbatim.
    private static final class Filtered {
        static final Map<Integer,CompoundTag> STATES = load();

        private static Map<Integer,CompoundTag> load() {
            var result = new HashMap<Integer,CompoundTag>();
            try (var in = HistoricalTemplatePalette.class.getResourceAsStream("legacy-chunk-1451.tsv")) {
                if (in == null) throw new IOException("missing legacy chunk table");
                try (var reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (!line.startsWith("S\t")) continue;
                        String[] parts = line.split("\t", -1);
                        String flat = parts[3];
                        if (!flat.startsWith("%%FILTER_ME%%")) continue;
                        int open = flat.indexOf('[');
                        var fields = new LinkedHashMap<String,Tag>();
                        fields.put("Name",new StringTag(open < 0 ? flat : flat.substring(0,open)));
                        if (open >= 0) {
                            var properties = new LinkedHashMap<String,Tag>();
                            for (String part : flat.substring(open + 1,flat.length() - 1).split(",")) {
                                int eq = part.indexOf('=');
                                if (eq >= 0) properties.put(part.substring(0,eq),new StringTag(part.substring(eq + 1)));
                            }
                            fields.put("Properties",new CompoundTag(properties));
                        }
                        result.put(Integer.parseInt(parts[1]),new CompoundTag(fields));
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
        var pairs = new ArrayList<String>();
        if (fields.containsKey("Properties")) {
            if (!(fields.get("Properties") instanceof CompoundTag properties)) return state;
            for (var p : properties.children().entrySet()) {
                if (!(p.getValue() instanceof StringTag text)) return state;
                pairs.add(p.getKey()+"="+text.value());
            }
        }
        String key = name.value();
        if (!pairs.isEmpty()) {
            pairs.sort(String::compareTo);
            key += "["+String.join(",",pairs)+"]";
        }
        Integer index = Table.IDS.get(key);
        if (index == null) return state;
        CompoundTag fixed = HistoricalChunkPalette.legacyTemplateState(index);
        if (fixed == null) fixed = Filtered.STATES.get(index);
        return fixed == null ? state : fixed;
    }
}
