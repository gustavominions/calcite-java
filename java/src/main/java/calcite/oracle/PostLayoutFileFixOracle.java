package calcite.oracle;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.LongTag;
import calcite.world.LegacyBuffetOptions;
import calcite.world.LegacyFlatOptions;
import calcite.world.CommandSnbtPrefix;
import calcite.world.LegacyWorldSavedDataPaths;
import calcite.world.PostLayoutWorldFileFix;
import calcite.world.SavedGameRulesFileFix;
import calcite.world.SplitLevelMetadataFileFix;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/** Virtual hard-link transcript for a metadata-only post-4772 world. */
final class PostLayoutFileFixOracle {
    private static final String LEVEL = "level.dat";
    private static final String BACKUP = "level.dat_old";
    private static final String RULES = SavedGameRulesFileFix.PATH;
    private static final Set<String> LEVEL_FILES = Set.of(LEVEL, BACKUP);
    private static final Set<String> POST_LAYOUT_FILES = Set.of(LEVEL, BACKUP, RULES);
    private static final Set<String> STALE_FILES = Set.of("filefix/cow/tmp_1", "filefix/new_world/level.dat");
    private static final Set<String> DIRS = Set.of("data", "data/minecraft");
    static final List<String> VIRTUAL_SWAP = List.of(
            "INFO File system capabilities: FileSystemCapabilities[atomicMove=true, hardLinks=true]",
            "INFO Applying file structure changes for world \"world\"",
            "INFO Moving new hardlinked world to top level",
            "INFO Start cleanup",
            "INFO Moving out old world folder",
            "INFO Moving in new world folder",
            "INFO Done applying file structure changes for world \"world\". Cleaning up outdated data...",
            "INFO Upgrade done for world \"world\"");

    private PostLayoutFileFixOracle() {}

    static Map<String, Object> run(Map<String, Object> input, List<byte[]> blobs, boolean postLayout, boolean splitLevel, boolean legacy) {
        if (!FileFixPlatform.windows()) return transcript(input, blobs, postLayout, splitLevel, legacy);
        FileFixPlatform.checkWindowsInputs(input);
        var output = new LinkedHashMap<>(transcript(input, blobs, postLayout, splitLevel, legacy));
        FileFixPlatform.checkWindowsTree(output);
        // rig.filefix.normal changes separators in diagnostics only, never in file bodies or NBT.
        if (output.get("threw") instanceof String message) output.put("threw", message.replace('\\', '/'));
        if (output.get("lines") instanceof List<?> lines)
            output.put("lines", lines.stream().map(line -> ((String)line).replace('\\', '/')).toList());
        return output;
    }

    private static Map<String, Object> transcript(Map<String, Object> input, List<byte[]> blobs,
                                                  boolean postLayout, boolean splitLevel, boolean legacy) {
        if (legacy && InterruptedFileFixOracle.marked(input)) return InterruptedFileFixOracle.run(input, blobs);
        if (legacy && input.get("files") instanceof List<?> files && files.stream().anyMatch(
                file -> file instanceof Map<?, ?> row && STALE_FILES.contains(String.valueOf(row.get("path")))))
            return stale(input, files, blobs);
        if (legacy) {
            try { return VirtualWorldLayoutOracle.run(input,blobs); }
            catch (UnsupportedOperationException outside) { /* Keep the narrower independent migrations below. */ }
        }
        return GeneratedStructureFileFixOracle.run(input, filtered -> metadata(filtered, blobs, postLayout, splitLevel, legacy));
    }

    // A resume marker changes the native plan. Only mask this complete, uncommitted
    // scratch shape; arbitrary journal contents or real save files are not handled here.
    private static Map<String, Object> stale(Map<String, Object> input, List<?> files, List<byte[]> blobs) {
        if (files.size() != 3 || !List.of().equals(input.getOrDefault("dirs", List.of()))) throw outside();
        var scratch = new HashSet<String>();
        Map<?, ?> level = null;
        for (Object file : files) {
            if (!(file instanceof Map<?, ?> row) || !(row.get("path") instanceof String path)) throw outside();
            if (LEVEL.equals(path) && level == null) {
                level = row;
            } else if (!STALE_FILES.contains(path) || !scratch.add(path) || !row.keySet().equals(Set.of("path", "text"))
                    || !(row.get("text") instanceof String value) || value.length() > 65_536) throw outside();
        }
        if (level == null || !(level.get("snbt") instanceof String text) || text.length() > 65_536
                || !(compound(text).children().get("Data") instanceof CompoundTag data)
                || !new IntTag(4189).equals(data.children().get("DataVersion"))) throw outside();
        var clean = new LinkedHashMap<>(input);
        clean.put("files", List.of(level));
        return legacy(clean, blobs);
    }

    private static Map<String, Object> metadata(Map<String, Object> input, List<byte[]> blobs,
                                                boolean postLayout, boolean splitLevel, boolean legacy) {
        if (legacy) try {
            return legacy(input, blobs);
        } catch (UnsupportedOperationException unsupported) {
            if (!postLayout && !splitLevel) throw unsupported;
        }
        if (splitLevel) try {
            return split(input, blobs);
        } catch (UnsupportedOperationException unsupported) {
            if (!postLayout) throw unsupported;
        }
        if (!postLayout) throw new UnsupportedOperationException("filefix requires a virtual metadata-only profile");
        return run(input, blobs);
    }

    static Map<String, Object> run(Map<String, Object> input, List<byte[]> blobs) {
        var fixture = read(input, blobs, POST_LAYOUT_FILES, false);
        var plan = PostLayoutWorldFileFix.plan(fixture.files.get(LEVEL), Optional.ofNullable(fixture.files.get(RULES)), 0);
        plan.gameRules().ifPresent(rules -> put(fixture.tree, RULES, rules));
        return upgrade(fixture.tree, plan.level(), plan.info());
    }

    static Map<String, Object> split(Map<String, Object> input, List<byte[]> blobs) {
        var fixture = read(input, blobs, LEVEL_FILES, false);
        var plan = SplitLevelMetadataFileFix.plan(fixture.files.get(LEVEL), 0);
        plan.savedData().forEach((name, tag) -> put(fixture.tree, name, tag));
        return upgrade(fixture.tree, plan.level(), plan.info());
    }

    private static Map<String, Object> legacy(Map<String, Object> input, List<byte[]> blobs) {
        var fixture = readLegacy(input, blobs);
        boolean backup = !fixture.files.containsKey(LEVEL);
        var startup = backup ? List.of("WARN Failed to load world data from world/level.dat",
                "INFO Attempting to use fallback world/level.dat_old") : List.<String>of();
        LegacyLevelFileFixOracle.Result packed;
        try {
            packed = LegacyLevelFileFixOracle.pack(fixture.files.get(backup ? BACKUP : LEVEL));
        } catch (LegacyBuffetOptions.MalformedOptions | LegacyFlatOptions.MalformedOptions rejected) {
            return failure(fixture,startup,List.of(),rejected.getMessage());
        } catch (FileFixReadFailure rejected) {
            return failure(fixture,startup,rejected.lines(),rejected.getMessage());
        }
        var plan = packed.plan();
        plan.savedData().forEach((name, tag) -> put(fixture.tree, name, tag));
        return upgrade(fixture.tree, plan.level(), plan.info(), startup, packed.diagnostics());
    }

    private static Map<String,Object> failure(Fixture fixture,List<String> startup,List<String> diagnostics,String message) {
        fixture.files.forEach((name,tag) -> {
            // filefix's on-disk transcript normalizes the current level's clock even if it rolls back.
            if (name.equals(LEVEL) && tag.children().get("Data") instanceof CompoundTag level
                    && level.children().containsKey("LastPlayed")) {
                var fields = new LinkedHashMap<>(level.children());
                fields.put("LastPlayed",new LongTag(0));
                var root = new LinkedHashMap<>(tag.children());
                root.put("Data",new CompoundTag(fields));
                tag = new CompoundTag(root);
            }
            put(fixture.tree,name,tag);
        });
        fixture.tree.put("world/session.lock", Map.of("path","world/session.lock","text","☃"));
        var lines = new ArrayList<>(startup);
        lines.add("INFO Starting upgrade for world \"world\"");
        lines.addAll(diagnostics);
        return Map.of("threw",message,"lines",lines,"tree",List.copyOf(fixture.tree.values()));
    }

    private static Fixture readLegacy(Map<String, Object> input, List<byte[]> blobs) {
        if (!(input.get("files") instanceof List<?> files) || files.size() > 66) throw outside();
        var sources = new HashSet<String>();
        var levels = new ArrayList<>();
        var data = new TreeMap<String, Map<String, Object>>();
        boolean relocated = false;
        for (Object item : files) {
            if (!(item instanceof Map<?, ?> row) || !(row.get("path") instanceof String path) || !sources.add(path))
                throw outside();
            if (LEVEL_FILES.contains(path)) {
                levels.add(row);
                continue;
            }
            if (RegionFreeStructureStarts.contains(path)) {
                if (!row.keySet().equals(Set.of("path", "snbt")) || !(row.get("snbt") instanceof String value)
                        || value.length() > 65_536) throw outside();
                // All other accepted entries are metadata paths, so no region can consume these starts.
                RegionFreeStructureStarts.check(path, compound(value));
                continue;
            }
            var destination = LegacyWorldSavedDataPaths.destination(path);
            if (destination.isEmpty() && !(path.equals("data/maps.dat")
                    || path.startsWith("data/map_") || path.startsWith("data/command_storage_"))) throw outside();
            String kind = path.endsWith(".dat") ? "snbt" : path.endsWith(".txt") ? "text" : "";
            if (kind.isEmpty() || !row.keySet().equals(Set.of("path", kind)) || !(row.get(kind) instanceof String value)
                    || value.length() > 65_536) throw outside();
            String target = "world/" + destination.orElse(path);
            String output = kind.equals("snbt") ? CommandSnbtPrefix.print(compound(value)) : value;
            if (data.put(target, Map.of("path", target, kind, output)) != null) throw outside();
            relocated |= destination.isPresent();
        }
        if (!data.isEmpty() && !relocated) throw outside();
        var onlyLevels = new LinkedHashMap<>(input);
        onlyLevels.put("files", levels);
        var fixture = read(onlyLevels, blobs, LEVEL_FILES, true);
        data.forEach((path, row) -> {
            parents(fixture.tree, path);
            fixture.tree.put(path, row);
        });
        return fixture;
    }

    private record Fixture(Map<String, CompoundTag> files, TreeMap<String, Map<String, Object>> tree) {}

    private static Fixture read(Map<String, Object> input, List<byte[]> blobs, Set<String> names, boolean fallback) {
        if (!blobs.isEmpty() || !Set.of("files", "dirs").containsAll(input.keySet())
                || !(input.get("files") instanceof List<?> files) || files.isEmpty() || files.size() > names.size()) throw outside();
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
                    || !(row.get("path") instanceof String path) || !names.contains(path)
                    || !(row.get("snbt") instanceof String text) || text.length() > 65_536
                    || parsed.containsKey(path)) throw outside();
            parsed.put(path, compound(text));
        }
        if (!parsed.containsKey(LEVEL) && !(fallback && parsed.containsKey(BACKUP))) throw outside();
        return new Fixture(parsed, tree);
    }

    private static void put(Map<String, Map<String, Object>> tree, String relative, CompoundTag value) {
        String path = "world/" + relative;
        parents(tree, path);
        tree.put(path, Map.of("path", path, "snbt", CommandSnbtPrefix.print(value)));
    }

    private static Map<String, Object> upgrade(TreeMap<String, Map<String, Object>> tree, CompoundTag level, List<String> info) {
        return upgrade(tree, level, info, List.of(), List.of());
    }

    private static Map<String, Object> upgrade(TreeMap<String, Map<String, Object>> tree, CompoundTag level, List<String> info,
                                                List<String> startup, List<String> diagnostics) {
        put(tree, LEVEL, new CompoundTag(Map.of("Data", level)));
        tree.put("world/session.lock", Map.of("path", "world/session.lock", "text", "☃"));
        var lines = new ArrayList<>(startup);
        lines.add("INFO Starting upgrade for world \"world\"");
        lines.addAll(diagnostics);
        for (String line : info) lines.add("INFO " + line);
        lines.addAll(VIRTUAL_SWAP);
        return Map.of("level", CommandSnbtPrefix.print(level), "lines", lines, "tree", List.copyOf(tree.values()));
    }

    static CompoundTag compound(String text) {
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
        return new UnsupportedOperationException("outside the virtual metadata-only filefix slice");
    }
}
