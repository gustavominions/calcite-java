package calcite.pack;

import calcite.test.StandaloneSkip;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

public final class DirectoryPackProbeTest {
    private static final List<String> LIST = List.of("list", "dimension_type", ".json");
    private static final List<String> WORLDGEN = List.of("list", "worldgen", ".json");
    private static final Map<String, Object> NEW = setup(List.of("vanilla"), List.of(""), true);
    private static final byte[] META = bytes("{\"pack\": {\"description\": \"a pack\", \"min_format\": 121, \"max_format\": 121}}");

    public static void main(String[] args) throws Exception {
        String path = args.length > 0 ? args[0] : System.getenv("CALCITE_TEST_VANILLA_BUNDLE");
        if (path == null) {
            StandaloneSkip.missing("CALCITE_TEST_VANILLA_BUNDLE");
            return;
        }
        var probe = DirectoryPackProbe.openStock(Path.of(path));
        // Original 2246d810 adapter plus sealed 26.4.1 cases.
        hash(probe, "a735bdbc9a6357adf0c8a1c31ee2c331f6afd9a1a32dea7e4d6748848cba54b4", List.of(), pick(NEW), LIST);
        hash(probe, "855e7b952fd936885cff81d622b06f1137b0b7fc71d9a65410ffe6e395bc325f",
                List.of(bytes("{\"pack\": {\"description\": \"a pack\", \"min_format\": 121, \"max_format\": 121}, "
                        + "\"features\": {\"enabled\": [\"minecraft:redstone_experiments\", \"minecraft:trade_rebalance\", "
                        + "\"minecraft:minecart_improvements\"]}}"), bytes("features-several")),
                put("p/pack.mcmeta", 0), put("p/data/minecraft/dimension_type/p.json", 1), pick(NEW), LIST);
        hash(probe, "16bf25f4e314879c2da58c03c74cb33d492d04b954ebebac7e81787cbb67a7da",
                List.of(META, bytes("from a"), META, bytes("from b")),
                put("a/pack.mcmeta", 0), put("a/data/minecraft/dimension_type/x.json", 1),
                put("b/pack.mcmeta", 2), put("b/data/minecraft/dimension_type/x.json", 3),
                pick(setup(List.of("vanilla", "file/b", "file/a"), List.of(), false)), LIST);
        hash(probe, "b4e587d088f3aa30bd9fc70a936a12e5aa0b8b2d9b2f0373e476962f2b22ca7b",
                List.of(), List.of("dir", "datapacks/p/pack.mcmeta"), pick(NEW));

        // A normal worldgen file from the higher pack masks the pinned stock file.
        hash(probe, "f0a555ee4b28bd08df6dd74abe5482dc642914825980584c51f2ba25f4fd0d74",
                List.of(META, bytes("typed worldgen text not interpreted")),
                put("p/pack.mcmeta", 0), put("p/data/minecraft/worldgen/density_function/overworld/continents.json", 1),
                pick(NEW), List.of("list", "worldgen", "continents.json"));
        names(probe, "minecraft/dimension_type/Upper.json",
                "6f5cacaf3f644ca9304841fba5feb5675e0d684f206e4d191372d8eb04e50f45");
        names(probe, "minecraft/dimension_type/sp ace.json",
                "0a6f4074efbe3a40d002774b131d0186e6cd851b96b3049c109ea344a6911e45");
        names(probe, "Bad/dimension_type/x.json",
                "fbf8672f8dab9eecd34fbe313d9360a0295088336fb424c36460e15cc0a12988");
        names(probe, "sp ace/dimension_type/x.json",
                "5051a1274f5a5d1faa8ce0c4fc4f8ec46cdc6cd375e5ed6609a3406af0930e8e");

        // Sealed 26.4.1 directory overlays: compatible resources win, old layers stay out.
        hash(probe, "27b7316baad08750a69e4587ac734c4a3b93a842a2d2ccc74434f9a848f16609",
                List.of(overlayMeta(overlay("one", "121", "121"), overlay("old", "82", "100"),
                                overlay("two", "[121, 0]", "200")), bytes("base"), bytes("base x"), bytes("one x"),
                        bytes("one y"), bytes("two y"), bytes("old x"), bytes("old")),
                put("p/pack.mcmeta", 0), put("p/data/minecraft/dimension_type/base.json", 1),
                put("p/data/minecraft/dimension_type/x.json", 2), put("p/one/data/minecraft/dimension_type/x.json", 3),
                put("p/one/data/minecraft/dimension_type/y.json", 4), put("p/two/data/minecraft/dimension_type/y.json", 5),
                put("p/old/data/minecraft/dimension_type/x.json", 6), put("p/old/data/minecraft/dimension_type/old.json", 7),
                pick(NEW), LIST);
        hash(probe, "c864073db85d4ac003232a53644c6eb6e33bcbfb936d2f6f54884086ffd809aa",
                List.of(overlayMeta(overlay("gone", "121", "121")), bytes("p")),
                put("p/pack.mcmeta", 0), put("p/data/minecraft/dimension_type/p.json", 1), pick(NEW), LIST);
        hash(probe, "267bd04a886fc2391fce4d5b11c1322214e113bf033a5d3d69380363bcd757ff",
                List.of(overlayMeta(overlay("Bad Name", "121", "121"))), put("p/pack.mcmeta", 0), pick(NEW), LIST);
        // Activating a missing layer or an equivalent lower layer preserves the corresponding transcript.
        hash(probe, "c864073db85d4ac003232a53644c6eb6e33bcbfb936d2f6f54884086ffd809aa",
                List.of(overlayMeta(overlay("gone", "129", "129")), bytes("p")),
                put("p/pack.mcmeta", 0), put("p/data/minecraft/dimension_type/p.json", 1), pick(NEW), LIST);
        hash(probe, "27b7316baad08750a69e4587ac734c4a3b93a842a2d2ccc74434f9a848f16609",
                List.of(overlayMeta(overlay("one", "129", "129"), overlay("old", "82", "100"),
                                overlay("two", "129", "129")), bytes("base"), bytes("base x"), bytes("base x"),
                        bytes("one y"), bytes("two y"), bytes("old x"), bytes("old")),
                put("p/pack.mcmeta", 0), put("p/data/minecraft/dimension_type/base.json", 1),
                put("p/data/minecraft/dimension_type/x.json", 2), put("p/one/data/minecraft/dimension_type/x.json", 3),
                put("p/one/data/minecraft/dimension_type/y.json", 4), put("p/two/data/minecraft/dimension_type/y.json", 5),
                put("p/old/data/minecraft/dimension_type/x.json", 6), put("p/old/data/minecraft/dimension_type/old.json", 7),
                pick(NEW), LIST);

        rejects(probe, List.of(META), put("../pack.mcmeta", 0), pick(NEW));
        rejects(probe, List.of(META), put("p.zip", 0), pick(NEW));
        rejects(probe, List.of(overlayMeta(overlay(".", "129", "129"))), put("p/pack.mcmeta", 0), pick(NEW), LIST);
        rejects(probe, List.of(overlayMeta(overlay("file", "129", "129")), bytes("not a directory")),
                put("p/pack.mcmeta", 0), put("p/file", 1), pick(NEW), LIST);
        rejects(probe, List.of(), List.of("link", "datapacks/p", "p"), pick(NEW));
        rejects(probe, List.of(), pick(NEW), List.of("load"));
        rejects(probe, List.of(), pick(NEW), List.of("list", "recipe", ".json"));
        rejects(probe, List.of(), pick(NEW), WORLDGEN, WORLDGEN);
        rejects(probe, List.of(META), put("bad name/pack.mcmeta", 0), pick(NEW));
        rejects(probe, List.of(META, bytes("bad")), put("p/pack.mcmeta", 0),
                put("p/data/Bad/dimension_type/x.json", 1), put("p/data/AlsoBad/dimension_type/y.json", 1),
                pick(NEW), LIST);
        System.out.println("Directory packs: twelve pinned discovery, diagnostic and resource listing transcripts");
    }

    private static String overlay(String name, String min, String max) {
        return "{\"directory\": \"" + name + "\", \"min_format\": " + min + ", \"max_format\": " + max + "}";
    }

    private static byte[] overlayMeta(String... entries) {
        return bytes("{\"pack\": {\"description\": \"a pack\", \"min_format\": 121, \"max_format\": 121}, "
                + "\"overlays\": {\"entries\": [" + String.join(", ", entries) + "]}}");
    }

    private static void names(DirectoryPackProbe probe, String bad, String digest) throws Exception {
        hash(probe, digest, List.of(META, bytes("bad"), bytes("ok")),
                put("p/pack.mcmeta", 0), put("p/data/" + bad, 1),
                put("p/data/minecraft/dimension_type/ok.json", 2), pick(NEW), LIST, WORLDGEN);
    }

    private static Map<String,Object> setup(List<String> enabled, List<String> disabled, boolean init) {
        return Map.of("enabled", enabled, "disabled", disabled, "features", List.of("minecraft:vanilla"),
                "init", init, "safe", false);
    }

    private static List<?> pick(Map<String,Object> config) { return List.of("pick", config); }
    private static List<?> put(String path, long blob) { return List.of("put", "datapacks/" + path, blob); }
    private static byte[] bytes(String text) { return text.getBytes(StandardCharsets.UTF_8); }

    private static void hash(DirectoryPackProbe probe, String expected, List<byte[]> blobs, List<?>... ops) throws Exception {
        var body = probe.run(Map.of("ops", List.of(ops)), blobs);
        var sha = MessageDigest.getInstance("SHA-256");
        sha.update(bytes("{}"));
        sha.update(ByteBuffer.allocate(Long.BYTES).putLong(body.length).array());
        var observed = HexFormat.of().formatHex(sha.digest(body));
        if (!expected.equals(observed)) throw new AssertionError("packs transcript: " + observed);
    }

    private static void rejects(DirectoryPackProbe probe, List<byte[]> blobs, List<?>... ops) throws Exception {
        try {
            probe.run(Map.of("ops", List.of(ops)), blobs);
        } catch (UnsupportedOperationException expected) {
            return;
        }
        throw new AssertionError("outside-slice operation accepted");
    }
}
