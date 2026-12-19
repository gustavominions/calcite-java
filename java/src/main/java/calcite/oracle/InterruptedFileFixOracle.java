package calcite.oracle;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.LongTag;
import calcite.world.CommandSnbtPrefix;
import calcite.world.HistoricalLenientText;
import calcite.world.PostLayoutWorldFileFix;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** In-memory Linux resume of stock Overworld region links. Never opens a save folder. */
final class InterruptedFileFixOracle {
    private static final String LEVEL = "level.dat";
    private static final String STAGE = "filefix/new_world/";
    private static final String RESUME = "filefix/upgrade_in_progress.json";
    private static final String OLD_REGION = "region/";
    private static final String NEW_REGION = "dimensions/minecraft/overworld/region/";
    private static final int LAST_FILEFIX = 4899;
    private static final List<String> START = List.of(
            "INFO Starting upgrade for world \"world\"",
            "WARN Found previously interrupted world upgrade, attempting to continue it");

    private InterruptedFileFixOracle() {}

    static boolean marked(Map<String, Object> input) {
        return input.get("files") instanceof List<?> files && files.stream()
                .anyMatch(row -> row instanceof Map<?, ?> file && RESUME.equals(file.get("path")));
    }

    static Map<String, Object> run(Map<String, Object> input, List<byte[]> blobs) {
        if (!blobs.isEmpty() || !Set.of("files", "dirs").containsAll(input.keySet())
                || !List.of().equals(input.getOrDefault("dirs", List.of()))
                || !(input.get("files") instanceof List<?> files) || files.size() > 67) throw outside();
        var before = new TreeMap<String, Map<String, Object>>();
        var staged = new TreeMap<String, Map<String, Object>>();
        var seen = new HashSet<String>();
        String marker = null;
        CompoundTag old = null, next = null;
        for (Object f : files) {
            if (!(f instanceof Map<?, ?> row) || !(row.get("path") instanceof String path) || !seen.add(path)) throw outside();
            if (path.equals(RESUME)) {
                marker = text(row, "text");
                put(before, path, Map.of("text", marker));
            } else if (path.equals(LEVEL) || path.equals(STAGE + LEVEL)) {
                var level = PostLayoutFileFixOracle.compound(text(row, "snbt"));
                if (!(level.children().get("Data") instanceof CompoundTag data)) throw outside();
                var shown = new HashMap<>(level.children());
                shown.put("Data", displayTime(data));
                var body = Map.<String, Object>of("snbt", CommandSnbtPrefix.print(new CompoundTag(shown)));
                put(before, path, body);
                if (path.equals(LEVEL)) old = data;
                else {
                    next = data;
                    put(staged, LEVEL, body);
                }
            } else if (region(path, OLD_REGION)) {
                put(before, path, Map.of("chunks", chunks(row)));
            } else if (region(path, STAGE + NEW_REGION)) {
                var body = Map.<String, Object>of("chunks", chunks(row));
                put(before, path, body);
                put(staged, path.substring(STAGE.length()), body);
            } else throw outside();
        }
        if (marker == null || old == null || next == null
                || !(old.children().get("DataVersion") instanceof IntTag from) || from.value() < 0 || from.value() >= LAST_FILEFIX
                || !(next.children().get("DataVersion") instanceof IntTag to) || to.value() < LAST_FILEFIX
                || to.value() > MinecraftProtocol.DATA_VERSION) throw outside();

        var lines = new ArrayList<>(START);
        if (marker.chars().allMatch(ch -> " \t\n\r".indexOf(ch) >= 0))
            return refused(before, lines, "java.lang.IllegalStateException: Not a JSON object: null", false);
        Object parsed;
        try { parsed = HistoricalLenientText.parse(marker); }
        catch (HistoricalLenientText.Failure invalid) {
            if (invalid.syntax() == null) throw outside();
            return refused(before, lines, "com.google.gson.JsonSyntaxException: " + invalid.syntax(), false);
        }
        if (!(parsed instanceof Map<?, ?> progress)) {
            String type = parsed == null ? "JsonNull" : parsed instanceof List<?> ? "JsonArray" : "JsonPrimitive";
            return refused(before, lines, "com.google.gson.JsonSyntaxException: Expected a com.google.gson.JsonObject but was"
                    + " com.google.gson." + type + "; at path $", false);
        }
        Object requested = progress.get("moves");
        if (!(requested instanceof List<?> moves)) {
            String problem = requested == null
                    ? "No key moves in MapLike[" + Json.stringifyStableComponent(progress) + "]"
                    : "Not a json array: " + Json.stringifyStableComponent(requested);
            return refused(before, lines, "java.lang.IllegalStateException: " + problem, false);
        }
        if (moves.size() > 64) throw outside();

        var links = new ArrayList<Move>();
        var failures = new ArrayList<String>();
        for (Object move : moves) {
            if (!(move instanceof Map<?, ?> pair)) {
                failures.add("Not a JSON object: " + Json.stringifyStableComponent(move));
                continue;
            }
            var fields = new ArrayList<String>();
            String source, target;
            try {
                source = guarded(pair, "from", fields);
                target = guarded(pair, "to", fields);
            } catch (java.nio.file.InvalidPathException invalid) {
                return refused(before, lines, invalid.toString(), false);
            }
            if (fields.isEmpty()) links.add(new Move(source, target));
            else failures.add(String.join("; ", fields.reversed()));
        }
        if (!failures.isEmpty())
            return refused(before, lines, "java.lang.IllegalStateException: " + String.join("; ", failures.reversed()), false);

        for (var move : links) {
            if (!region(move.source, OLD_REGION) || !move.target.equals(NEW_REGION + move.source.substring(OLD_REGION.length())))
                throw outside();
            if (staged.containsKey("world/" + move.target)) continue;
            var source = before.get("world/" + move.source);
            if (source == null) {
                return refused(before, lines, "net.minecraft.util.filefix.AbortedFileFixException: "
                        + "java.lang.IllegalStateException: Not a regular file: world/" + move.source, true);
            }
            if (!staged.containsKey("world/" + NEW_REGION.substring(0, NEW_REGION.length() - 1))) {
                return refused(before, lines, "net.minecraft.util.filefix.AbortedFileFixException: "
                        + "java.nio.file.NoSuchFileException: world/" + STAGE + move.target + " -> world/" + move.source, true);
            }
            put(staged, move.target, Map.of("chunks", source.get("chunks")));
        }
        lines.addAll(PostLayoutFileFixOracle.VIRTUAL_SWAP);
        put(staged, "session.lock", Map.of("text", "☃"));
        return Map.of("level", CommandSnbtPrefix.print(PostLayoutWorldFileFix.stampVersion(next, 0)),
                "lines", List.copyOf(lines), "tree", List.copyOf(staged.values()));
    }

    private record Move(String source, String target) {}

    private static Map<String, Object> refused(TreeMap<String, Map<String, Object>> before,
                                               List<String> lines, String problem, boolean clean) {
        if (clean) {
            lines.add(PostLayoutFileFixOracle.VIRTUAL_SWAP.getFirst());
            before.keySet().removeIf(path -> path.equals("world/filefix") || path.startsWith("world/filefix/"));
        }
        put(before, "session.lock", Map.of("text", "☃"));
        return Map.of("threw", problem, "lines", List.copyOf(lines), "tree", List.copyOf(before.values()));
    }

    static List<Map<String, Object>> chunks(Map<?, ?> row) {
        var byIndex = new TreeMap<Integer, Map<String, Object>>();
        if (row.keySet().equals(Set.of("path", "chunks")) && row.get("chunks") instanceof List<?> chunks && chunks.size() <= 64) {
            for (Object entry : chunks) {
                if (!(entry instanceof Map<?, ?> chunk) || !chunk.keySet().equals(Set.of("x", "z", "snbt"))
                        || !(chunk.get("x") instanceof Long x) || !(chunk.get("z") instanceof Long z)
                        || x < 0 || x >= 32 || z < 0 || z >= 32
                        || !(chunk.get("snbt") instanceof String snbt) || snbt.length() > 65_536) throw outside();
                if (byIndex.put((int)(x + 32 * z), Map.of("x", x, "z", z, "snbt",
                        CommandSnbtPrefix.print(PostLayoutFileFixOracle.compound(snbt)))) != null) throw outside();
            }
        } else {
            // The rig can carry tiny unreadable region files as text. A complete nonzero
            // header entry is still present, even though its sectors are outside these bytes.
            var bytes = ByteBuffer.wrap(text(row, "text").getBytes(StandardCharsets.UTF_8));
            if (bytes.remaining() >= 4096) throw outside();
            for (int index = 0; bytes.remaining() >= 4; index++) {
                int location = bytes.getInt();
                if (location != 0) {
                    if (location >>> 8 == 0) throw outside();
                    byIndex.put(index, Map.of("x", index % 32, "z", index / 32, "unreadable", true));
                }
            }
        }
        return List.copyOf(byIndex.values());
    }

    private static CompoundTag displayTime(CompoundTag data) {
        if (!data.children().containsKey("LastPlayed")) return data;
        var fields = new HashMap<>(data.children());
        fields.put("LastPlayed", new LongTag(0));
        return new CompoundTag(fields);
    }

    private static String text(Map<?, ?> row, String field) {
        if (!row.keySet().equals(Set.of("path", field)) || !(row.get(field) instanceof String value)
                || value.length() > 65_536) throw outside();
        return value;
    }

    private static String guarded(Map<?, ?> row, String field, List<String> problems) {
        Object raw = row.get(field);
        if (raw == null) {
            problems.add("No key " + field + " in MapLike[" + Json.stringifyStableComponent(row) + "]");
            return null;
        }
        if (!(raw instanceof String path)) {
            problems.add("Not a string: " + Json.stringifyStableComponent(raw));
            return null;
        }
        if (path.indexOf('\0') >= 0) throw new java.nio.file.InvalidPathException(path, "Nul character not allowed");
        boolean absolute = path.startsWith("/");
        var parts = new ArrayList<String>();
        for (String part : path.split("/")) {
            if (part.isEmpty() || part.equals(".")) continue;
            if (!part.equals("..")) parts.add(part);
            else if (!parts.isEmpty() && !parts.getLast().equals("..")) parts.removeLast();
            else if (!absolute) parts.add(part);
        }
        String normal = String.join("/", parts);
        if (absolute) problems.add("Illegal absolute path: /" + normal);
        else if (parts.isEmpty()) problems.add("Path is empty: ");
        else if (parts.getFirst().equals("..")) problems.add("Illegal path traversal: " + normal);
        else return normal;
        return null;
    }

    private static boolean region(String path, String prefix) {
        return path.startsWith(prefix) && path.substring(prefix.length()).matches("r\\.-?[0-9]{1,10}\\.-?[0-9]{1,10}\\.mca");
    }

    private static void put(TreeMap<String, Map<String, Object>> tree, String relative, Map<String, Object> file) {
        String path = "world/" + relative;
        for (int at = path.indexOf('/'); at > 0; at = path.indexOf('/', at + 1)) {
            String dir = path.substring(0, at);
            tree.putIfAbsent(dir, Map.of("path", dir, "dir", true));
        }
        var row = new HashMap<>(file);
        row.put("path", path);
        tree.put(path, Map.copyOf(row));
    }

    private static UnsupportedOperationException outside() {
        return new UnsupportedOperationException("outside the virtual interrupted stock region filefix");
    }
}
