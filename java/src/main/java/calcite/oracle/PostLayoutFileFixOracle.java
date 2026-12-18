package calcite.oracle;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.world.CommandSnbtPrefix;
import calcite.world.PostLayoutWorldFileFix;
import calcite.world.SavedGameRulesFileFix;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/** Virtual Linux hard-link transcript for a metadata-only post-4772 world. */
final class PostLayoutFileFixOracle {
    private static final String LEVEL = "level.dat";
    private static final String RULES = SavedGameRulesFileFix.PATH;
    private static final Set<String> FILES = Set.of(LEVEL, "level.dat_old", RULES);
    private static final Set<String> DIRS = Set.of("data", "data/minecraft");
    private static final List<String> VIRTUAL_SWAP = List.of(
            "INFO File system capabilities: FileSystemCapabilities[atomicMove=true, hardLinks=true]",
            "INFO Applying file structure changes for world \"world\"",
            "INFO Moving new hardlinked world to top level",
            "INFO Start cleanup",
            "INFO Moving out old world folder",
            "INFO Moving in new world folder",
            "INFO Done applying file structure changes for world \"world\". Cleaning up outdated data...",
            "INFO Upgrade done for world \"world\"");

    private PostLayoutFileFixOracle() {}

    static Map<String, Object> run(Map<String, Object> input, List<byte[]> blobs) {
        if (!blobs.isEmpty() || !Set.of("files", "dirs").containsAll(input.keySet())
                || !(input.get("files") instanceof List<?> files) || files.isEmpty() || files.size() > FILES.size()) throw outside();
        var tree = new TreeMap<String, Map<String, Object>>();
        folder(tree, "world");
        if (input.containsKey("dirs")) {
            if (!(input.get("dirs") instanceof List<?> dirs) || dirs.size() > DIRS.size()) throw outside();
            for (Object dir : dirs) {
                if (!(dir instanceof String path) || !DIRS.contains(path)) throw outside();
                parents(tree, "world/" + path);
                folder(tree, "world/" + path);
            }
        }
        var parsed = new TreeMap<String, CompoundTag>();
        for (Object file : files) {
            if (!(file instanceof Map<?, ?> row) || !row.keySet().equals(Set.of("path", "snbt"))
                    || !(row.get("path") instanceof String path) || !FILES.contains(path)
                    || !(row.get("snbt") instanceof String text) || text.length() > 65_536
                    || parsed.containsKey(path)) throw outside();
            parsed.put(path, compound(text));
        }
        if (!parsed.containsKey(LEVEL)) throw outside();
        var plan = PostLayoutWorldFileFix.plan(parsed.get(LEVEL), Optional.ofNullable(parsed.get(RULES)), 0);
        String levelPath = "world/" + LEVEL;
        var levelFile = new CompoundTag(Map.of("Data", plan.level()));
        tree.put(levelPath, Map.of("path", levelPath, "snbt", CommandSnbtPrefix.print(levelFile)));
        plan.gameRules().ifPresent(gameRules -> {
            String path = "world/" + RULES;
            parents(tree, path);
            tree.put(path, Map.of("path", path, "snbt", CommandSnbtPrefix.print(gameRules)));
        });
        tree.put("world/session.lock", Map.of("path", "world/session.lock", "text", "☃"));
        var lines = new ArrayList<String>();
        lines.add("INFO Starting upgrade for world \"world\"");
        for (String line : plan.info()) lines.add("INFO " + line);
        lines.addAll(VIRTUAL_SWAP);
        return Map.of("level", CommandSnbtPrefix.print(plan.level()), "lines", lines, "tree", List.copyOf(tree.values()));
    }

    private static CompoundTag compound(String text) {
        var parsed = CommandSnbtPrefix.read(text, 0).orElseThrow(PostLayoutFileFixOracle::outside);
        if (!(parsed.value() instanceof CompoundTag scope) || !text.substring(parsed.end()).isBlank()) throw outside();
        return scope;
    }

    private static void folder(Map<String, Map<String, Object>> tree, String path) {
        tree.put(path, Map.of("path", path, "dir", true));
    }

    private static void parents(Map<String, Map<String, Object>> tree, String path) {
        for (int separator = path.indexOf('/'); separator > 0; separator = path.indexOf('/', separator + 1))
            folder(tree, path.substring(0, separator));
    }

    private static UnsupportedOperationException outside() {
        return new UnsupportedOperationException("outside the virtual post-layout metadata file fix slice");
    }
}
