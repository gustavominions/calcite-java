package calcite.pack;

import calcite.data.JsonReader;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipInputStream;

/** The stock packs witness for plain captured directories and dimension-type listings. */
public final class DirectoryPackProbe {
    private static final String DATA = "data/", GROUP = "dimension_type";
    private static final String BUNDLED = "data/minecraft/datapacks/";
    private static final String META = "pack.mcmeta";
    private static final String NESTED = "META-INF/versions/26.4.1/server-26.4.1.jar";
    private static final String BUNDLE_SHA = "ca9ff6a1b27e603d4abb3660eb00884019675471f8cfe99a4f4659d2c79ffa96";
    private static final String SERVER_SHA = "806f583879ef42ce53b9f2bc27d4af5334168e1d1a6ce39112cfa5c9421aca5f";
    private static final int BUNDLE_SIZE = 64_187_408, MAX_NESTED = 32 << 20, MAX_META = 64 << 10;
    private static final String DATAPACKS = "datapacks";
    private final List<Found> builtins;

    private record Found(String id, PackOrder.Source source, PackMetadata meta, PackResourceStacks.Pack<byte[]> resources) {
        PackOrder.Found descriptor() { return new PackOrder.Found(id, source, meta.features()); }
    }

    private DirectoryPackProbe(List<Found> builtins) { this.builtins = List.copyOf(builtins); }

    /** No JAR is loaded as executable code. Parse the exact bytes that were checked. */
    public static DirectoryPackProbe openStock(Path externalBundle) throws IOException {
        byte[] outer;
        try (var in = Files.newInputStream(externalBundle)) { outer = bounded(in, BUNDLE_SIZE); }
        if (outer.length != BUNDLE_SIZE || !BUNDLE_SHA.equals(sha(outer)))
            throw new IOException("pack witness requires the pinned 26.4.1 bundle");
        byte[] nested = null;
        try (var zip = new ZipInputStream(new ByteArrayInputStream(outer))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (entry.getName().equals(NESTED)) {
                    nested = bounded(zip, MAX_NESTED);
                    break;
                }
            }
        }
        if (nested == null || !SERVER_SHA.equals(sha(nested))) throw new IOException("pack witness nested JAR differs from pin");
        var normal = new LinkedHashMap<String, byte[]>();
        var bundles = new TreeMap<String, Map<String, byte[]>>();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(nested))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (entry.isDirectory()) continue;
                var name = entry.getName();
                if (name.startsWith(BUNDLED)) {
                    var relative = name.substring(BUNDLED.length());
                    int slash = relative.indexOf('/');
                    if (slash < 0) continue;
                    var file = relative.substring(slash + 1);
                    if (file.equals(META) || dimension(file))
                        bundles.computeIfAbsent(relative.substring(0, slash), ignored -> new LinkedHashMap<>())
                                .put(file, bounded(zip, MAX_META));
                } else if (dimension(name)) normal.put(name, bounded(zip, MAX_META));
            }
        }
        if (normal.size() != 4 || bundles.size() != Integer.bitCount(PackFeatures.ALL) - 1)
            throw new IOException("pack witness JAR data does not have the pinned layout");
        var found = new ArrayList<Found>();
        found.add(new Found("vanilla", PackOrder.Source.BUILT_IN,
                new PackMetadata("{\"translate\":\"dataPack.vanilla.description\"}",
                        PackFormat.Compatibility.COMPATIBLE, 1, List.of()), resources(normal)));
        for (var bundle : bundles.entrySet()) {
            var id = bundle.getKey();
            var raw = bundle.getValue().get(META);
            if (raw == null) throw new IOException("bundled pack has no metadata: " + id);
            var result = metadata(id, raw);
            if (!result.logs().isEmpty() || result.metadata().isEmpty())
                throw new IOException("cannot decode pinned bundled pack " + id);
            found.add(new Found(id, PackOrder.Source.FEATURE, result.metadata().orElseThrow(), resources(bundle.getValue())));
        }
        return new DirectoryPackProbe(found);
    }

    /** The captured fixture is virtual. None of its names are ever resolved on the host filesystem. */
    public byte[] run(Map<String, Object> input, List<byte[]> blobs) throws IOException {
        if (!(input.get("ops") instanceof List<?> ops) || ops.isEmpty() || ops.size() > 64)
            throw outside("operation list");
        long captured = 0;
        var world = new Snapshot();
        var transcript = new ByteArrayOutputStream();
        var out = new DataOutputStream(transcript);
        List<Found> found = null;
        PackOrder.Selection selection = null;
        for (Object op : ops) {
            if (!(op instanceof List<?> words) || words.isEmpty() || !(words.getFirst() instanceof String name))
                throw outside("malformed operation");
            switch (name) {
                case "put", "dir" -> {
                    if (found != null || words.size() != (name.equals("put") ? 3 : 2))
                        throw outside("write after pick, or malformed capture");
                    var path = path(words.get(1));
                    if (name.equals("dir")) world.directory(path);
                    else {
                        if (!(words.get(2) instanceof Long offset) || offset < 0 || offset >= blobs.size())
                            throw outside("missing blob");
                        var value = blobs.get(offset.intValue());
                        captured += value.length;
                        if (captured > 1 << 20) throw outside("capture size");
                        world.file(path, value);
                    }
                    out.writeInt(0);
                }
                case "pick" -> {
                    if (found != null || words.size() != 2 || !(words.get(1) instanceof Map<?, ?> setup))
                        throw outside("malformed or repeated pick");
                    var logs = new ArrayList<PackOrder.Line>();
                    found = discover(world, logs);
                    selection = PackOrder.select(found.stream().map(Found::descriptor).toList(), boot(setup));
                    logs.addAll(selection.logs());
                    lines(out, logs);
                    out.writeInt(found.size());
                    for (var p : found) {
                        text(out, p.id);
                        out.writeByte(p.source.ordinal());
                        out.writeByte(p.meta.compatibility().ordinal());
                        names(out, p.meta.features());
                        text(out, p.meta.descriptionJson());
                    }
                    strings(out, selection.enabled());
                    strings(out, selection.disabled());
                    names(out, selection.features());
                }
                case "list" -> {
                    if (found == null || words.size() != 3 || !GROUP.equals(words.get(1))
                            || !(words.get(2) instanceof String suffix) || !suffix.matches("[.a-z]*"))
                        throw outside("unsupported resource listing");
                    var selected = new ArrayList<Found>();
                    for (int i : selection.order()) selected.add(found.get(i));
                    var listed = PackResourceStacks.list(selected.stream().map(Found::resources).toList(), GROUP, suffix);
                    out.writeInt(0);
                    out.writeInt(listed.size());
                    for (var resource : listed) {
                        text(out, resource.id().namespace() + ":" + resource.id().path());
                        text(out, selected.get(resource.pack()).id);
                        out.writeInt(resource.reference().length);
                        out.write(resource.reference());
                    }
                }
                default -> throw outside(name);
            }
        }
        if (found == null) throw outside("missing pick");
        return transcript.toByteArray();
    }

    private List<Found> discover(Snapshot world, List<PackOrder.Line> logs) {
        if (world.files.containsKey(DATAPACKS)) throw outside("datapacks is not a directory");
        var found = new ArrayList<>(builtins);
        for (String path : world.paths.keySet()) {
            if (!path.startsWith(DATAPACKS + "/")) continue;
            var name = path.substring(DATAPACKS.length() + 1);
            if (name.contains("/")) continue;
            var id = "file/" + name;
            boolean directory = world.paths.get(path);
            if (!directory && name.endsWith(".zip")) throw outside("world ZIP");
            if (!directory || !world.files.containsKey(path + "/" + META)) {
                logs.add(new PackOrder.Line(PackOrder.Level.INFO, "Found non-pack entry 'world/" + path + "', ignoring"));
                continue;
            }
            var decoded = metadata(id, world.files.get(path + "/" + META));
            logs.addAll(decoded.logs());
            if (decoded.metadata().isEmpty()) continue;
            var views = new LinkedHashMap<String, byte[]>();
            var prefix = path + "/";
            if (world.files.containsKey(prefix + "data")) throw outside("data is not a directory");
            for (var entry : world.paths.entrySet()) {
                if (!entry.getKey().startsWith(prefix + DATA)) continue;
                var relative = entry.getKey().substring(prefix.length());
                var afterData = relative.substring(DATA.length());
                int slash = afterData.indexOf('/');
                var namespace = slash == -1 ? afterData : afterData.substring(0, slash);
                if (!namespace.matches("[a-z0-9_.-]+") || slash == -1 && !entry.getValue())
                    throw outside("nonstandard resource namespace");
                if (entry.getValue() || !dimension(relative)) continue;
                if (!afterData.substring(slash + 1).matches("[a-z0-9_./-]+"))
                    throw outside("nonstandard resource path");
                views.put(relative, world.files.get(entry.getKey()));
            }
            found.add(new Found(id, PackOrder.Source.WORLD, decoded.metadata().orElseThrow(), resources(views)));
        }
        // Diagnostic iteration may follow the filesystem's native directory enumeration.
        // Only admit multi-entry captures if discovery itself is silent.
        if (!logs.isEmpty() && world.paths.keySet().stream().filter(path -> path.startsWith(DATAPACKS + "/")
                && !path.substring(DATAPACKS.length() + 1).contains("/")).count() > 1)
            throw outside("filesystem-dependent diagnostic order");
        found.sort(java.util.Comparator.comparing(Found::id));
        return found;
    }

    private static PackOrder.BootOptions boot(Map<?, ?> setup) {
        if (!(setup.get("init") instanceof Boolean initial) || !(setup.get("safe") instanceof Boolean safe))
            throw outside("missing setup flags");
        int flags = 0;
        for (var name : stringList(setup.get("features"))) {
            int colon = name.indexOf(':');
            var id = colon < 0 ? new PackFeatures.Id("minecraft", name)
                    : new PackFeatures.Id(name.substring(0, colon), name.substring(colon + 1));
            int bit = PackFeatures.bit(id);
            if (bit == 0) throw outside("unknown feature");
            flags |= bit;
        }
        return new PackOrder.BootOptions(stringList(setup.get("enabled")), stringList(setup.get("disabled")), flags, initial, safe);
    }

    private static PackMetadata.Result metadata(String id, byte[] raw) {
        if (raw.length > MAX_META) throw outside("metadata size");
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(raw)).toString();
            var parsed = JsonReader.parseFirstDocument(text);
            if (parsed.isPresent() && parsed.get().value() instanceof Map<?, ?> fields
                    && (fields.containsKey("filter") || fields.containsKey("overlays"))) throw outside("filters or overlays");
        } catch (IllegalArgumentException | java.nio.charset.CharacterCodingException bad) {
            throw outside("metadata JSON outside the plain directory slice");
        }
        return PackMetadata.decode(id, text);
    }

    private static boolean dimension(String path) {
        if (!path.startsWith(DATA)) return false;
        int slash = path.indexOf('/', DATA.length());
        return slash >= 0 && path.startsWith(GROUP + "/", slash + 1);
    }

    private static PackResourceStacks.Pack<byte[]> resources(Map<String, byte[]> indexed) {
        var entries = new ArrayList<PackResourceStacks.Entry<byte[]>>();
        for (var file : indexed.entrySet()) {
            String path = file.getKey();
            if (!dimension(path)) continue;
            int slash = path.indexOf('/', DATA.length());
            entries.add(new PackResourceStacks.Entry<>(
                    new PackResourceStacks.Id(path.substring(DATA.length(), slash), path.substring(slash + 1)), file.getValue()));
        }
        return PackResourceStacks.index(entries, List.of(), List.of());
    }

    private static List<String> stringList(Object value) {
        if (!(value instanceof List<?> items)) throw outside("setup list");
        var strings = new ArrayList<String>();
        for (var item : items) {
            if (!(item instanceof String s)) throw outside("setup string");
            strings.add(s);
        }
        return strings;
    }

    private static String path(Object raw) {
        if (!(raw instanceof String path) || path.length() > 1024 || !path.matches("[a-zA-Z0-9_./-]+"))
            throw outside("nonstandard capture name");
        for (var component : path.split("/", -1))
            if (component.isEmpty() || component.equals(".") || component.equals("..")) throw outside("nonlocal capture name");
        if (!path.equals(DATAPACKS) && !path.startsWith(DATAPACKS + "/")) throw outside("capture is not under datapacks");
        return path;
    }

    private static final class Snapshot {
        final Map<String, Boolean> paths = new LinkedHashMap<>();
        final Map<String, byte[]> files = new LinkedHashMap<>();

        void directory(String path) {
            int split = path.lastIndexOf('/');
            if (split >= 0) directory(path.substring(0, split));
            if (Boolean.FALSE.equals(paths.putIfAbsent(path, true))) throw outside("directory/file conflict");
        }

        void file(String path, byte[] blob) {
            int split = path.lastIndexOf('/');
            if (split >= 0) directory(path.substring(0, split));
            if (Boolean.TRUE.equals(paths.putIfAbsent(path, false))) throw outside("file/directory conflict");
            files.put(path, blob);
        }
    }

    private static void lines(DataOutputStream out, List<PackOrder.Line> lines) throws IOException {
        out.writeInt(lines.size());
        for (var line : lines) {
            out.writeByte(line.level().ordinal());
            text(out, line.message().replace('\\', '/'));
        }
    }

    private static void names(DataOutputStream out, int bits) throws IOException {
        strings(out, PackFeatures.ids(bits));
    }

    private static void strings(DataOutputStream out, List<String> ids) throws IOException {
        out.writeInt(ids.size());
        for (var id : ids) text(out, id);
    }

    private static void text(DataOutputStream out, String value) throws IOException {
        var bytes = value.getBytes(StandardCharsets.UTF_8);
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    private static byte[] bounded(InputStream stream, int limit) throws IOException {
        byte[] bytes = stream.readNBytes(limit + 1);
        if (bytes.length > limit) throw new IOException("pinned pack witness input exceeds byte bound");
        return bytes;
    }

    private static String sha(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    private static UnsupportedOperationException outside(String reason) {
        return new UnsupportedOperationException("outside the directory packs slice: " + reason);
    }
}
