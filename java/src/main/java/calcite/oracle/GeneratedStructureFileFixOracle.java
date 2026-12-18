package calcite.oracle;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.world.CommandSnbtPrefix;
import calcite.world.GeneratedStructureLayout;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;

/** Adds only complete, successful generated template moves to a virtual metadata tree. */
final class GeneratedStructureFileFixOracle {
    private GeneratedStructureFileFixOracle() {}

    static Map<String, Object> run(Map<String, Object> input, Function<Map<String, Object>, Map<String, Object>> metadata) {
        if (!(input.get("files") instanceof List<?> files)) throw outside();
        var levels = new ArrayList<>();
        var templates = new LinkedHashMap<String, Map<String, Object>>();
        for (Object file : files) {
            if (file instanceof Map<?, ?> row && row.get("path") instanceof String path && belongs(path)) {
                String kind = row.containsKey("snbt") ? "snbt" : "text";
                if (!row.keySet().equals(Set.of("path", kind)) || !(row.get(kind) instanceof String data)
                        || data.length() > 65_536 || templates.containsKey(path) || templates.size() == 64) throw outside();
                String value = kind.equals("snbt") ? CommandSnbtPrefix.print(PostLayoutFileFixOracle.compound(data)) : data;
                templates.put(path, Map.of(kind, value));
            } else {
                levels.add(file);
            }
        }

        var empty = new LinkedHashSet<String>();
        var otherDirs = new ArrayList<>();
        if (input.containsKey("dirs")) {
            if (!(input.get("dirs") instanceof List<?> dirs)) throw outside();
            for (Object dir : dirs) {
                if (dir instanceof String path && belongs(path)) {
                    if (!empty.add(path) || empty.size() > 64) throw outside();
                } else {
                    otherDirs.add(dir);
                }
            }
        }
        if (templates.isEmpty() && empty.isEmpty()) return metadata.apply(input);

        var moves = GeneratedStructureLayout.renames(version(levels), empty, templates.keySet());
        if (moves.isEmpty()) throw outside();
        var masked = new LinkedHashMap<>(input);
        masked.put("files", levels);
        if (masked.containsKey("dirs")) masked.put("dirs", otherDirs);
        var output = new LinkedHashMap<>(metadata.apply(masked));
        var tree = new TreeMap<String, Object>();
        for (Object row : (List<?>)output.get("tree")) tree.put((String)((Map<?, ?>)row).get("path"), row);
        for (String old : empty) dir(tree, "world/" + moves.getOrDefault(old, old));
        templates.forEach((old, body) -> {
            String path = "world/" + moves.getOrDefault(old, old);
            dir(tree, path.substring(0, path.lastIndexOf('/')));
            var file = new LinkedHashMap<>(body);
            file.put("path", path);
            tree.put(path, file);
        });
        output.put("tree", List.copyOf(tree.values()));
        return output;
    }

    private static boolean belongs(String path) { return path.equals("generated") || path.startsWith("generated/"); }

    private static int version(List<?> files) {
        String source = null;
        for (Object file : files) {
            if (!(file instanceof Map<?, ?> row) || !(row.get("snbt") instanceof String snbt)) continue;
            if ("level.dat".equals(row.get("path"))) {
                source = snbt;
                break;
            }
            if ("level.dat_old".equals(row.get("path"))) source = snbt;
        }
        if (source == null || source.length() > 65_536
                || !(PostLayoutFileFixOracle.compound(source).children().get("Data") instanceof CompoundTag data)
                || !(data.children().get("DataVersion") instanceof IntTag from)) throw outside();
        return from.value();
    }

    private static void dir(Map<String, Object> tree, String path) {
        for (int i = path.indexOf('/'); i > 0; i = path.indexOf('/', i + 1)) {
            String parent = path.substring(0, i);
            tree.put(parent, Map.of("path", parent, "dir", true));
        }
        tree.put(path, Map.of("path", path, "dir", true));
    }

    private static UnsupportedOperationException outside() {
        return new UnsupportedOperationException("outside the virtual generated structure template rename");
    }
}
