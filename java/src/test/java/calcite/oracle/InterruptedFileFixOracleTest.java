package calcite.oracle;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

public final class InterruptedFileFixOracleTest {
    private static final String STAGE = "filefix/new_world/";
    private static final String TARGET = "dimensions/minecraft/overworld/region/";
    private static final Map<String, Object> ORIGINAL = Map.of("path", "level.dat",
            "snbt", "{Data:{DataVersion:4189,LevelName:\"before\",LastPlayed:23L,Time:1L}}");
    private static final Map<String, Object> STAGED = Map.of("path", STAGE + "level.dat",
            "snbt", "{Data:{DataVersion:5035,LevelName:\"staged\",LastPlayed:81L,Time:17L}}");
    private static final Map<String, Object> WEST = Map.of("path", "region/r.0.0.mca",
            "chunks", List.of(chunk(0, 1, 2), chunk(3, 0, 1)));

    public static void main(String[] args) throws Exception {
        var source = Map.<String, Object>of("path", "region/r.1.0.mca", "chunks", List.of(chunk(0, 0, 3)));
        var copied = Map.<String, Object>of("path", STAGE + TARGET + "r.1.0.mca", "chunks", List.of(chunk(1, 0, 4)));
        String west = move("r.0.0.mca", TARGET + "r.0.0.mca");
        String east = move("r.1.0.mca", TARGET + "r.1.0.mca");
        // Full reference digests from the pinned original filefix adapter. These regions have typed NBT chunks.
        nativeDigest(List.of(ORIGINAL, STAGED, WEST, source, copied), "{\"moves\":[" + west + "," + east + "]}",
                "17ceac5dfd63844112088ec596a9f9a9c2b5e2a381086098b4d64349e7685161");
        String missingParent = move("r.0.0.mca", "dimensions/minecraft/overworld//region/./r.0.0.mca/");
        nativeDigest(List.of(ORIGINAL, STAGED, WEST), "{\"moves\":[" + missingParent + "]}",
                "9c100b95cb13877d399a22f1170f462e031f5222b40e322b51198b7423ca620e");
        nativeDigest(List.of(ORIGINAL, STAGED, WEST), " \n",
                "e9a34cef722ef78bfdcc7ec3c199f3b79ced15ee21f3b12a302bd611e5f56f9c");
        refuse(List.of(ORIGINAL, STAGED, WEST), "{\"moves\":[" + move("r.0.0.mca", TARGET + "r.2.0.mca") + "]}");
        refuse(List.of(ORIGINAL, STAGED, WEST), "{\"moves\":[");
        FileFixPlatform.requireSupported();
        FileFixPlatform.checkWindowsInputs(Map.of("dirs", List.of("DIM1", "DIM1/region")));
        for (String bad : List.of("dim1/alias", "../escape", "data/con.txt", "data/CON .txt",
                                 "data/notes:stream", "data/old.", "filefix/NEW_WORLD", "LONGNA~1.DAT")) {
            try {
                FileFixPlatform.checkWindowsInputs(Map.of("dirs", List.of("DIM1", bad)));
                throw new AssertionError("accepted ambiguous Windows fixture path " + bad);
            } catch (UnsupportedOperationException expected) { }
        }
        if (FileFixPlatform.windows()) {
            // These roots aren't all absolute according to WindowsPath.isAbsolute().
            for (String bad : List.of("C:other", "C:\\other", "\\other", "\\\\host\\share\\other")) {
                String manifest = Json.stringify(Map.of("moves", List.of(Map.of("from", bad, "to", "destination"))));
                var denied = run(List.of(ORIGINAL, STAGED, WEST), manifest);
                String expected = "java.lang.IllegalStateException: Illegal absolute path: " + bad.replace('\\', '/');
                if (!expected.equals(denied.get("threw"))) throw new AssertionError(denied.get("threw"));
            }
            String both = Json.stringify(Map.of("moves", List.of(Map.of("from", "region\\r.0.0.mca",
                    "to", TARGET.replace('/', '\\') + "r.0.0.mca"))));
            nativeDigest(List.of(ORIGINAL, STAGED, WEST), both, "9c100b95cb13877d399a22f1170f462e031f5222b40e322b51198b7423ca620e");
        }
        System.out.println("Interrupted filefix: three exact native resume trees, preserving staged chunks and old level on abort");
    }

    private static Map<String, Object> chunk(long x, long z, int value) {
        return Map.of("x", x, "z", z, "snbt", "{payload:" + value + "b}");
    }

    private static String move(String from, String to) {
        return Json.stringify(Map.of("from", "region/" + from, "to", to));
    }

    private static Map<String, Object> run(List<Map<String, Object>> files, String marker) {
        var input = new ArrayList<>(files);
        input.add(Map.of("path", "filefix/upgrade_in_progress.json", "text", marker));
        return PostLayoutFileFixOracle.run(Map.of("files", input, "dirs", List.of()), List.of(), true, true, true);
    }

    private static void refuse(List<Map<String, Object>> files, String marker) {
        try {
            run(files, marker);
            throw new AssertionError("accepted unsupported resume profile");
        } catch (UnsupportedOperationException expected) { }
    }

    private static void nativeDigest(List<Map<String, Object>> files, String marker, String expected) throws Exception {
        var observed = Json.stringify(sorted(run(files, marker)));
        var actual = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(
                observed.getBytes(StandardCharsets.UTF_8)));
        if (!actual.equals(expected)) throw new AssertionError("expected " + expected + ", got " + actual + ": " + observed);
    }

    private static Object sorted(Object value) {
        if (value instanceof Map<?, ?> map) {
            var result = new TreeMap<String, Object>();
            map.forEach((key, member) -> result.put((String)key, sorted(member)));
            return result;
        }
        if (value instanceof List<?> list) return list.stream().map(InterruptedFileFixOracleTest::sorted).toList();
        return value;
    }
}
