package calcite.plugin;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Ensures bundle discovery stays read-only and rejects ambiguous/traversal names. */
public final class LegacyBundleTest {
    private LegacyBundleTest() {}

    public static void main(String[] args) throws Exception {
        var folder = Files.createTempDirectory("calcite-bundle-test-");
        try {
            String manifest = "id = \"showcase\"\nversion = \"1.0.0\"\napi_version = \"1.1\"\n";
            var normal = write(folder, "showcase", Map.of("plugin.toml", bytes(manifest),
                    "plugin.wasm", new byte[]{0, 0x61, 0x73, 0x6d}, "native/linux-x64.so", bytes("not executable"),
                    "data/structures/room.nbt", bytes("x"), "src/foo.calx", bytes("x"),
                    "assets/lang/en_us.json", bytes("{}")));
            var result = LegacyBundle.inspect(normal);
            check(manifest.equals(result.manifest()) && result.wasm() && result.source(), "manifest/runtime report");
            check(result.nativeTargets().equals(List.of("linux-x64")), "native target classification");
            check(result.dataEntries().equals(List.of("data/structures/room.nbt")), "data classification");
            check(result.assetEntries().equals(List.of("assets/lang/en_us.json")), "asset classification");
            check(LegacyBundle.sha256(normal).matches("[0-9a-f]{64}"), "digest");
            // D2686: exact root metadata is separately classified and has the
            // local 1 MiB entry ceiling, never the store's upload-only limit.
            var baseEntries=new LinkedHashMap<String,byte[]>();
            baseEntries.put("plugin.toml",bytes(manifest));
            baseEntries.put("data/foo/function/test.mcfunction",bytes("say hello"));
            var noMeta=LegacyBundle.inspect(write(folder,"no-meta",baseEntries));
            baseEntries.put("pack.mcmeta",pack(false,LegacyBundle.MANIFEST_MAX));
            var withMetaPath=write(folder,"pack-meta",baseEntries);
            var withMeta=LegacyBundle.inspect(withMetaPath);
            check(withMeta.packMeta()&&!noMeta.packMeta(),"root pack.mcmeta classified");
            check(withMeta.dataEntries().equals(noMeta.dataEntries()),"root metadata is not a data/ entry");
            // Independent CRC32 and SHA-256 of native rows, including trailing
            // JSON whitespace at the exact local 1 MiB metadata boundary.
            check(withMeta.dataHash().equals("ff4821c9bbd6f2d1b4bf556ab8b8b51380db2be3af60d0de7cea92fbefa15548")
                    &&!withMeta.dataHash().equals(noMeta.dataHash()),"native CRC/size data hash includes pack metadata");
            baseEntries.put("pack.mcmeta",pack(true,LegacyBundle.MANIFEST_MAX));
            var below=LegacyBundle.inspect(write(folder,"pack-below",baseEntries));
            check(below.packMeta()&&below.dataHash().equals("8d14cd34707f0369c985d03d13d9ed5cdb2d7d367417909a1570abdaddabf21d"),
                    "pack-only change alters reload fingerprint");
            baseEntries.put("pack.mcmeta",pack(false,LegacyBundle.MANIFEST_MAX+1));
            reject(write(folder,"pack-oversized",baseEntries),"Entry/archive exceeds size limit: pack.mcmeta");
            baseEntries.remove("pack.mcmeta");
            baseEntries.put("data/pack.mcmeta",pack(false,LegacyBundle.MANIFEST_MAX+1));
            var nested=LegacyBundle.inspect(write(folder,"nested-meta",baseEntries));
            check(!nested.packMeta()&&nested.dataEntries().contains("data/pack.mcmeta"),"nested data entry retains ordinary entry ceiling");
            var justMeta=LegacyBundle.inspect(write(folder,"meta-alone",Map.of("plugin.toml",bytes(manifest),"pack.mcmeta",pack(false,128))));
            check(justMeta.packMeta()&&justMeta.dataHash().isEmpty(),"no data pack hash without data entries");
            reject(write(folder, "traversal", Map.of("plugin.toml", bytes(manifest),
                    "data/../outside", bytes("x"))), "path component");
            reject(write(folder, "reserved", Map.of("plugin.toml", bytes(manifest),
                    "data/a/COM1.log", bytes("x"))), "Reserved");
            reject(write(folder, "cased", Map.of("plugin.toml", bytes(manifest),
                    "data/X/A", bytes("x"), "data/x/B", bytes("x"))), "Ambiguous");
            reject(write(folder, "file-folder", Map.of("plugin.toml", bytes(manifest),
                    "data/file", bytes("x"), "data/file/a", bytes("x"))), "Ambiguous");
            reject(write(folder, "bad-native", Map.of("plugin.toml", bytes(manifest),
                    "native/sub/linux-x64.so", bytes("x"))), "Invalid native");
            reject(write(folder, "bad-utf8", Map.of("plugin.toml", new byte[]{(byte) 0xff})), "");
            reject(write(folder, "missing", Map.of("plugin.wasm", bytes("x"))), "Missing plugin.toml");
            try (var ls = Files.list(folder)) {
                check(ls.allMatch(p -> p.getFileName().toString().endsWith(".calcite")), "probe extracted a file");
            }
            System.out.println("LegacyBundleTest passed: manifest, runtime names, no extraction, portable path rules");
        } finally {
            try (var ls = Files.list(folder)) {
                for (var p : ls.toList()) Files.delete(p);
            }
            Files.delete(folder);
        }
    }

    private static byte[] bytes(String value) { return value.getBytes(StandardCharsets.UTF_8); }
    private static byte[] pack(boolean below,int size){
        var header=bytes("{\"pack\":{\"description\":\"fixture\"},\"calcite\":{\"below_world\":"+below+"}}");
        var out=new byte[size];java.util.Arrays.fill(out,(byte)' ');
        System.arraycopy(header,0,out,0,header.length);return out;
    }
    private static Path write(Path folder, String stem, Map<String, byte[]> contents) throws IOException {
        Path path = folder.resolve(stem + ".calcite");
        try (var zip = new ZipOutputStream(Files.newOutputStream(path))) {
            for (var entry : new java.util.TreeMap<>(contents).entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        return path;
    }

    private static void check(boolean result, String why) {
        if (!result) throw new AssertionError(why);
    }

    private static void reject(Path bad, String why) throws IOException {
        try {
            LegacyBundle.inspect(bad);
            throw new AssertionError("legacy bundle should fail: " + bad);
        } catch (IOException error) {
            check(why.isEmpty() || error.getMessage().contains(why), "unexpected refusal: " + error);
        }
    }
}
