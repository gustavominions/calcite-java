package calcite.pack;

import calcite.data.JsonReader;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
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
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.ZipInputStream;

/** The stock packs witness for captured directories and stock resource listings. */
public final class DirectoryPackProbe {
    private static final String DATA = "data/";
    private static final Set<String> GROUPS = Set.of("dimension_type", "worldgen");
    private static final String BUNDLED = "data/minecraft/datapacks/";
    private static final String META = "pack.mcmeta";
    private static final String NESTED = "META-INF/versions/26.4.1/server-26.4.1.jar";
    private static final String BUNDLE_SHA = "ca9ff6a1b27e603d4abb3660eb00884019675471f8cfe99a4f4659d2c79ffa96";
    private static final String SERVER_SHA = "806f583879ef42ce53b9f2bc27d4af5334168e1d1a6ce39112cfa5c9421aca5f";
    private static final int BUNDLE_SIZE = 64_187_408, MAX_NESTED = 32 << 20, MAX_META = 64 << 10;
    private static final String DATAPACKS = "datapacks";
    private static final int MAX_TRANSCRIPT = 4 << 20;
    private static final boolean WINDOWS = File.separatorChar == '\\';
    private final List<Found> builtins;

    private record InvalidPath(String namespace, String path) {}

    private record Found(String id, PackOrder.Source source, PackMetadata meta, PackResourceStacks.Pack<byte[]> resources,
                         List<PackOrder.Line> namespaceWarnings, List<InvalidPath> invalidPaths) {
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
                    if (file.equals(META) || listedResource(file))
                        bundles.computeIfAbsent(relative.substring(0, slash), ignored -> new LinkedHashMap<>())
                                .put(file, bounded(zip, MAX_META));
                } else if (listedResource(name)) normal.put(name, bounded(zip, MAX_META));
            }
        }
        if (normal.size() != 1_199 || bundles.size() != Integer.bitCount(PackFeatures.ALL) - 1)
            throw new IOException("pack witness JAR data does not have the pinned layout");
        var found = new ArrayList<Found>();
        found.add(new Found("vanilla", PackOrder.Source.BUILT_IN,
                new PackMetadata("{\"translate\":\"dataPack.vanilla.description\"}",
                        PackFormat.Compatibility.COMPATIBLE, 1, List.of()), resources(normal), List.of(), List.of()));
        for (var bundle : bundles.entrySet()) {
            var id = bundle.getKey();
            var raw = bundle.getValue().get(META);
            if (raw == null) throw new IOException("bundled pack has no metadata: " + id);
            var result = metadata(id, raw);
            if (!result.logs().isEmpty() || result.metadata().isEmpty())
                throw new IOException("cannot decode pinned bundled pack " + id);
            var meta = result.metadata().orElseThrow();
            if (!meta.overlays().isEmpty()) throw new IOException("pinned bundled pack has an overlay: " + id);
            found.add(new Found(id, PackOrder.Source.FEATURE, meta, resources(bundle.getValue()), List.of(), List.of()));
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
        boolean opened = false;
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
                    if (found == null || words.size() != 3 || !(words.get(1) instanceof String group) || !GROUPS.contains(group)
                            || !(words.get(2) instanceof String suffix) || !suffix.matches("[.a-z]*"))
                        throw outside("unsupported resource listing");
                    var selected = new ArrayList<Found>();
                    for (int i : selection.order()) selected.add(found.get(i));
                    var logs = new ArrayList<PackOrder.Line>();
                    if (!opened) {
                        var warnings = selected.stream().flatMap(p -> p.namespaceWarnings().stream()).toList();
                        // The native manager enumerates namespaces twice at open, not at every listing.
                        logs.addAll(warnings);
                        logs.addAll(warnings);
                        opened = true;
                    }
                    var invalid = selected.stream().flatMap(p -> p.invalidPaths().stream())
                            .filter(path -> path.path().startsWith(group + "/")).toList();
                    if (invalid.size() > 1 && !WINDOWS) throw outside("filesystem-dependent invalid resource order");
                    for (var bad : invalid)
                        logs.add(new PackOrder.Line(PackOrder.Level.ERROR,
                                "Invalid path in pack: " + bad.namespace() + ":" + bad.path() + ", ignoring"));
                    var listed = PackResourceStacks.list(selected.stream().map(Found::resources).toList(), group, suffix);
                    lines(out, logs);
                    out.writeInt(listed.size());
                    for (var resource : listed) {
                        if ((long) transcript.size() + resource.reference().length > MAX_TRANSCRIPT)
                            throw outside("resource transcript size");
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
        if (transcript.size() > MAX_TRANSCRIPT) throw outside("resource transcript size");
        return transcript.toByteArray();
    }

    private List<Found> discover(Snapshot world, List<PackOrder.Line> logs) {
        if (world.files.containsKey(DATAPACKS)) throw outside("datapacks is not a directory");
        var found = new ArrayList<>(builtins);
        var paths = new ArrayList<>(world.paths.keySet());
        if (WINDOWS) paths.sort(DirectoryPackProbe::windowsPathOrder);
        for (String path : paths) {
            if (!path.startsWith(DATAPACKS + "/")) continue;
            var name = path.substring(DATAPACKS.length() + 1);
            if (name.contains("/")) continue;
            var id = "file/" + name;
            boolean directory = world.paths.get(path);
            if (!directory && name.endsWith(".zip")) {
                if (!WINDOWS) throw outside("world ZIP");
                var archive = readWorldZip(world.files.get(path));
                if (archive == null) {
                    logs.add(new PackOrder.Line(PackOrder.Level.ERROR, "Failed to open pack world/" + path
                            + "\njava.util.zip.ZipException: zip END header not found"));
                    logs.add(new PackOrder.Line(PackOrder.Level.WARN, "Missing metadata in pack " + id));
                    continue;
                }
                var raw = archive.get(META);
                var decoded = raw == null ? PackMetadata.decode(id, null) : metadata(id, raw);
                logs.addAll(decoded.logs());
                if (decoded.metadata().isEmpty()) continue;
                var meta = decoded.metadata().orElseThrow();
                var overlays = new LinkedHashMap<String, List<PackResourceStacks.Entry<byte[]>>>();
                for (String overlay : meta.overlays()) {
                    var entries = new ArrayList<PackResourceStacks.Entry<byte[]>>();
                    String prefix = overlay + "/";
                    for (var entry : archive.entrySet()) {
                        if (entry.getKey().startsWith(prefix) && listedResource(entry.getKey().substring(prefix.length()))) {
                            String relative = entry.getKey().substring(prefix.length());
                            int slash = relative.indexOf('/', DATA.length());
                            entries.add(new PackResourceStacks.Entry<>(new PackResourceStacks.Id(
                                    relative.substring(DATA.length(), slash), relative.substring(slash + 1)), entry.getValue()));
                        }
                    }
                    overlays.put(overlay, entries);
                }
                var entries = archiveEntries(archive);
                found.add(new Found(id, PackOrder.Source.WORLD, meta,
                        PackResourceStacks.index(meta, entries, overlays, List.of()), List.of(), List.of()));
                continue;
            }
            if (!directory || !world.files.containsKey(path + "/" + META)) {
                logs.add(new PackOrder.Line(PackOrder.Level.INFO, "Found non-pack entry 'world/" + path + "', ignoring"));
                continue;
            }
            var decoded = metadata(id, world.files.get(path + "/" + META));
            logs.addAll(decoded.logs());
            if (decoded.metadata().isEmpty()) continue;
            var meta = decoded.metadata().orElseThrow();
            var warnings = new ArrayList<PackOrder.Line>();
            var invalid = new ArrayList<InvalidPath>();
            var overlays = new LinkedHashMap<String, List<PackResourceStacks.Entry<byte[]>>>();
            if (meta.overlays().size() > 64) throw outside("active overlay count");
            for (String overlay : meta.overlays().reversed()) {
                if (overlay.equals(".") || world.files.containsKey(path + "/" + overlay))
                    throw outside("overlay is not a distinct directory");
                // Diagnostics are collected from the top layer first.
                overlays.put(overlay, indexLayer(world, path + "/" + overlay + "/", warnings, invalid));
            }
            var base = indexLayer(world, path + "/", warnings, invalid);
            if (warnings.size() > 1 && !WINDOWS) throw outside("filesystem-dependent namespace warning order");
            found.add(new Found(id, PackOrder.Source.WORLD, meta, PackResourceStacks.index(meta, base, overlays, List.of()),
                    List.copyOf(warnings), List.copyOf(invalid)));
        }
        // Diagnostic iteration may follow the filesystem's native directory enumeration.
        // Only admit multi-entry captures if discovery itself is silent.
        if (!WINDOWS && !logs.isEmpty() && world.paths.keySet().stream().filter(path -> path.startsWith(DATAPACKS + "/")
                && !path.substring(DATAPACKS.length() + 1).contains("/")).count() > 1)
            throw outside("filesystem-dependent diagnostic order");
        found.sort(java.util.Comparator.comparing(Found::id));
        return found;
    }

    private static List<PackResourceStacks.Entry<byte[]>> indexLayer(Snapshot world, String prefix,
                List<PackOrder.Line> warnings, List<InvalidPath> invalid) {
        if (world.files.containsKey(prefix + "data")) throw outside("data is not a directory");
        var entries = new ArrayList<PackResourceStacks.Entry<byte[]>>();
        var paths = new ArrayList<>(world.paths.entrySet());
        if (WINDOWS) paths.sort((a, b) -> windowsPathOrder(a.getKey(), b.getKey()));
        for (var entry : paths) {
            if (!entry.getKey().startsWith(prefix + DATA)) continue;
            var relative = entry.getKey().substring(prefix.length());
            var afterData = relative.substring(DATA.length());
            int slash = afterData.indexOf('/');
            var namespace = slash == -1 ? afterData : afterData.substring(0, slash);
            if (slash == -1 && !entry.getValue()) throw outside("non-directory resource namespace");
            if (!namespace.matches("[a-z0-9_.-]+")) {
                if (slash == -1) warnings.add(new PackOrder.Line(PackOrder.Level.WARN,
                        "Non [a-z0-9_.-] character in namespace " + namespace
                                + " in pack directory world/" + prefix + "data, ignoring"));
                continue;
            }
            if (entry.getValue() || !listedResource(relative)) continue;
            var resourcePath = afterData.substring(slash + 1);
            if (!resourcePath.matches("[a-z0-9_./-]+")) invalid.add(new InvalidPath(namespace, resourcePath));
            else entries.add(new PackResourceStacks.Entry<>(new PackResourceStacks.Id(namespace, resourcePath),
                    world.files.get(entry.getKey())));
        }
        return entries;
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
                    && fields.containsKey("filter")) throw outside("pack filters");
        } catch (IllegalArgumentException | java.nio.charset.CharacterCodingException bad) {
            throw outside("metadata JSON outside the directory slice");
        }
        return PackMetadata.decode(id, text);
    }

    private static boolean listedResource(String path) {
        if (!path.startsWith(DATA)) return false;
        int slash = path.indexOf('/', DATA.length());
        if (slash < 0) return false;
        for (var group : GROUPS) if (path.startsWith(group + "/", slash + 1)) return true;
        return false;
    }

    private static PackResourceStacks.Pack<byte[]> resources(Map<String, byte[]> indexed) {
        return PackResourceStacks.index(archiveEntries(indexed), List.of(), List.of());
    }

    private static List<PackResourceStacks.Entry<byte[]>> archiveEntries(Map<String, byte[]> indexed) {
        var entries = new ArrayList<PackResourceStacks.Entry<byte[]>>();
        for (var file : indexed.entrySet()) {
            String path = file.getKey();
            if (!listedResource(path)) continue;
            int slash = path.indexOf('/', DATA.length());
            entries.add(new PackResourceStacks.Entry<>(
                    new PackResourceStacks.Id(path.substring(DATA.length(), slash), path.substring(slash + 1)), file.getValue()));
        }
        return entries;
    }

    // Compare each directory component as NTFS enumerates it, preserving the captured spelling.
    private static int windowsPathOrder(String a, String b) {
        String[] x = a.split("/", -1), y = b.split("/", -1);
        for (int i = 0; i < Math.min(x.length, y.length); i++) {
            int order = String.CASE_INSENSITIVE_ORDER.compare(x[i], y[i]);
            if (order != 0) return order;
        }
        return Integer.compare(x.length, y.length);
    }

    // Read only bounded, in-memory archive entries. Captured names never reach the host filesystem.
    private static Map<String, byte[]> readWorldZip(byte[] bytes) {
        if (bytes == null || bytes.length > 1 << 20) throw outside("world ZIP size");
        boolean end = false;
        for (int i = bytes.length - 22; i >= Math.max(0, bytes.length - 65557); i--) {
            if (bytes[i] == 0x50 && bytes[i + 1] == 0x4b && bytes[i + 2] == 5 && bytes[i + 3] == 6) {
                end = true;
                break;
            }
        }
        if (!end) return null;
        var entries = new LinkedHashMap<String, byte[]>();
        int total = 0, count = 0;
        try (var zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (++count > 1024) throw outside("world ZIP entry count");
                if (entry.isDirectory()) continue;
                byte[] content = zip.readNBytes(MAX_TRANSCRIPT - total + 1);
                total += content.length;
                if (total > MAX_TRANSCRIPT) throw outside("world ZIP expanded size");
                entries.put(entry.getName(), content);
            }
        } catch (IOException invalid) {
            throw outside("malformed world ZIP");
        }
        return entries;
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
        if (!(raw instanceof String path) || path.length() > 1024 || !path.matches("[a-zA-Z0-9_./ -]+"))
            throw outside("nonstandard capture name");
        for (var component : path.split("/", -1))
            if (component.isEmpty() || component.equals(".") || component.equals("..")) throw outside("nonlocal capture name");
        if (!path.equals(DATAPACKS) && !path.startsWith(DATAPACKS + "/")) throw outside("capture is not under datapacks");
        if (!WINDOWS && path.contains(" ") && !path.matches("datapacks/[a-zA-Z0-9_.-]+/data/.+"))
            throw outside("space outside a resource name");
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
