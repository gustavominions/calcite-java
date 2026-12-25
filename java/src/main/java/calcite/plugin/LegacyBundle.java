package calcite.plugin;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Read-only discovery of upstream .calcite bundles.
 * Does not unpack, execute, authenticate, or assert canonical directory ZIP form.
 */
public final class LegacyBundle {
    public static final long BUNDLE_MAX = 512L * 1024 * 1024;
    public static final long ENTRY_MAX = 128L * 1024 * 1024;
    public static final int MANIFEST_MAX = 1024 * 1024;
    private static final int ENTRY_COUNT_MAX = 65_534;
    private static final String MANIFEST = "plugin.toml", PACK_META = "pack.mcmeta";

    /** D2686: an exact root pack.mcmeta has the same local bundle limit as plugin.toml. */
    static long entryMax(String name){
        return MANIFEST.equals(name)||PACK_META.equals(name)?MANIFEST_MAX:ENTRY_MAX;
    }

    public record Inspection(String manifest, boolean wasm, boolean source,
                             List<String> nativeTargets, List<String> buildEntries,
                             List<String> dataEntries, List<String> assetEntries,
                             long packedBytes, long declaredUnpackedBytes, boolean packMeta, String dataHash) {
        /** Older read-only inspection consumers do not supply pack metadata. */
        public Inspection(String manifest,boolean wasm,boolean source,List<String> nativeTargets,
                          List<String> buildEntries,List<String> dataEntries,List<String> assetEntries,
                          long packedBytes,long declaredUnpackedBytes){
            this(manifest,wasm,source,nativeTargets,buildEntries,dataEntries,assetEntries,
                    packedBytes,declaredUnpackedBytes,false,"");
        }
    }

    private LegacyBundle() {}

    public static Inspection inspect(Path path) throws IOException {
        if (path.getFileName() == null || !path.getFileName().toString().endsWith(".calcite")
                || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Expected a regular .calcite archive");
        long packed = Files.size(path);
        if (packed > BUNDLE_MAX) throw new IOException("Archive is over 512 MiB");
        var targets = new ArrayList<String>();
        var builds = new ArrayList<String>();
        var data = new ArrayList<String>();
        var assets = new ArrayList<String>();
        var packs = new ArrayList<String>();
        boolean packMeta = false;
        boolean source = false;
        boolean wasm = false;
        long unpacked = 0;
        Map<String, EntryName> paths = new HashMap<>();
        Set<String> explicit = new HashSet<>();
        try (var zip = new ZipFile(path.toFile(), StandardCharsets.UTF_8)) {
            if (zip.size() > ENTRY_COUNT_MAX) throw new IOException("Too many ZIP entries");
            ZipEntry manifest = null;
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                checkName(name);
                if (!explicit.add(name.toLowerCase(Locale.ROOT))) throw new IOException("Duplicate entry: " + name);
                checkPath(name, entry.isDirectory(), paths);
                long max = entryMax(name);
                long size = entry.getSize();
                if (size < 0 || size > max || (unpacked += size) > BUNDLE_MAX)
                    throw new IOException("Entry/archive exceeds size limit: " + name);
                if (entry.isDirectory()) continue;
                if (name.equals(MANIFEST)) {
                    manifest = entry;
                } else if (name.equals("plugin.wasm")) {
                    builds.add(name);
                    wasm = true;
                } else if (name.equals(PACK_META)) {
                    packMeta = true;
                    packs.add(packEntry(entry));
                } else if (name.startsWith("native/")) {
                    String tail = name.substring("native/".length());
                    if (tail.indexOf('/') != -1 || !(tail.endsWith(".so") || tail.endsWith(".dll")
                            || tail.endsWith(".dylib")))
                        throw new IOException("Invalid native build path: " + name);
                    targets.add(tail.substring(0, tail.lastIndexOf('.')));
                    builds.add(name);
                } else if (name.startsWith("src/")) {
                    source = true;
                } else if (name.startsWith("data/")) {
                    data.add(name);
                    packs.add(packEntry(entry));
                } else if (name.startsWith("assets/")) {
                    assets.add(name);
                }
            }
            if (manifest == null) throw new IOException("Missing plugin.toml");
            byte[] raw;
            try (var input = zip.getInputStream(manifest)) {
                raw = input.readNBytes(MANIFEST_MAX + 1);
            }
            if (raw.length > MANIFEST_MAX || raw.length != manifest.getSize())
                throw new IOException("Invalid inflated plugin.toml size");
            var crc = new CRC32();
            crc.update(raw);
            if (crc.getValue() != manifest.getCrc()) throw new IOException("Invalid plugin.toml CRC");
            String text = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(raw)).toString();
            targets.sort(String::compareTo); builds.sort(String::compareTo);
            data.sort(String::compareTo); assets.sort(String::compareTo);
            return new Inspection(text, wasm, source, List.copyOf(targets), List.copyOf(builds),
                    List.copyOf(data), List.copyOf(assets), packed, unpacked, packMeta,
                    data.isEmpty() ? "" : packHash(packs));
        } catch (IllegalArgumentException e) {
            throw new IOException("Malformed UTF-8 or ZIP archive", e);
        }
    }

    /** Artifact.data_hash covers exactly the native sorted name, CRC32 and size rows.
     * Like the native local inspection, it is not an authentication of entries. */
    private static String packEntry(ZipEntry entry){
        return entry.getName()+"\0"+entry.getCrc()+"\0"+entry.getSize();
    }

    private static String packHash(List<String> entries){
        entries.sort(String::compareTo);
        try{
            var digest=MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(String.join("\n",entries).getBytes(StandardCharsets.UTF_8)));
        }catch(NoSuchAlgorithmException e){throw new IllegalStateException("Missing required SHA-256 algorithm",e);}
    }

    /** Digest identifies bytes, not authorship. The requested archive is streamed, not buffered. */
    public static String sha256(Path path) throws IOException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) > BUNDLE_MAX)
            throw new IOException("Invalid archive for digest");
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            var bytes = new byte[16_384];
            long total = 0;
            try (var input = new DigestInputStream(Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS), digest)) {
                for (int read; (read = input.read(bytes)) != -1; )
                    if ((total += read) > BUNDLE_MAX) throw new IOException("Archive changed or exceeds size limit");
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Missing required SHA-256 algorithm", e);
        }
    }

    private static void checkName(String name) throws IOException {
        if (name.isEmpty() || name.length() > 200) throw new IOException("Invalid ZIP path length");
        String full = name.endsWith("/") ? name.substring(0, name.length() - 1) : name;
        for (String part : full.split("/", -1)) {
            if (!part.matches("[a-zA-Z0-9._-]{1,100}") || part.startsWith(".") || part.endsWith("."))
                throw new IOException("Invalid ZIP path component");
            int dot = part.indexOf('.');
            String base = (dot == -1 ? part : part.substring(0, dot)).toLowerCase(Locale.ROOT);
            if (base.equals("con") || base.equals("prn") || base.equals("aux") || base.equals("nul")
                    || base.matches("(com|lpt)[0-9]")) throw new IOException("Reserved ZIP path component");
        }
    }

    private record EntryName(String canonical, boolean directory) {}

    private static void checkPath(String name, boolean directory, Map<String, EntryName> paths)
            throws IOException {
        String canon = directory ? name.substring(0, name.length() - 1) : name;
        var segments = canon.split("/");
        var prefix = new StringBuilder();
        for (int i = 0; i < segments.length; i++) {
            if (i > 0) prefix.append('/');
            prefix.append(segments[i]);
            String full = prefix.toString();
            boolean isFolder = directory || i < segments.length - 1;
            var previous = paths.putIfAbsent(full.toLowerCase(Locale.ROOT), new EntryName(full, isFolder));
            if (previous != null && (!previous.canonical.equals(full) || previous.directory != isFolder))
                throw new IOException("Ambiguous file/directory or case: " + full);
        }
    }
}
