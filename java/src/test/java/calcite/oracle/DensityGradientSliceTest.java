package calcite.oracle;

import calcite.world.DensityGradient;
import calcite.world.DensityGradientSlice;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

public final class DensityGradientSliceTest {
    public static void main(String[] args) throws Exception {
        Path repo = Files.isDirectory(Path.of("cases/density")) ? Path.of(".") : Path.of("..");
        var source = Json.object(Json.parse(Files.readString(repo.resolve("cases/density/generated.json"))));
        var expected = Json.object(Json.object(Json.parse(Files.readString(repo.resolve("expected/26.4.1/density.json"))))
                .get("hashes"));
        int count = 0, floats = 0;
        for (var raw : (List<?>)source.get("cases")) {
            var row = Json.object(raw);
            String id = (String)row.get("id");
            if (!id.startsWith("type-gradient-")) continue;
            var result = DensityGradientSlice.run(Json.object(row.get("input")), List.of(blob(((List<?>)row.get("blobs")).getFirst())));
            check(id, (String)expected.get(id), result);
            count++;
            floats += result.blobs().getFirst().length / 4;
        }
        if (count != 48 || floats != 117189) throw new AssertionError("incomplete gradient corpus");
        authored();
        reject(() -> DensityGradient.read(Map.of("type", "constant", "value", 1)));
        reject(() -> DensityGradient.read(Map.of("type", "gradient", "axis", "x",
                "from_coordinate", Map.of("absolute", -64L), "to_coordinate", 50L, "from_value", 0L, "to_value", 1L)));
        reject(() -> DensityGradient.read(Map.of("type", "gradient", "axis", "y",
                "from_coordinate", 0L, "to_coordinate", 0L, "from_value", 0L, "to_value", 1L)));
        System.out.println("Density gradients: 48 sealed cases and four authored native cases match");
    }

    private static void authored() throws Exception {
        var functions = List.of(
                """
                {"type":"gradient","axis":"y","from_coordinate":{"above_bottom":0},
                 "to_coordinate":{"absolute":-64},"from_value":-0.0,"to_value":1}
                """,
                """
                {"type":"gradient","axis":"y","tiling":"mirrored_repeat","from_coordinate":{"below_top":0},
                 "to_coordinate":{"relative_to_sea_level":4},"from_value":-0.0,"to_value":-2.25}
                """,
                """
                {"type":"gradient","axis":"x","tiling":"repeat","from_coordinate":-2147483648,
                 "to_coordinate":2147483647,"from_value":0,"to_value":1}
                """,
                """
                {"type":"gradient","axis":"z","from_coordinate":-128,
                 "to_coordinate":400,"from_value":0.0,"to_value":-0.0}
                """);
        var expected = List.of("3e825754c2657f148f00b37d28682eb7dce5901c3066fa9ef03bd371838d3f5e",
                "8935b7fc76ed0d23dcbc6921073569e539399554e13990bef076e2a2973351a5",
                "770660e0c7d9b92ee0d4ffd719703d24b09a07b992ee4ad51d159fbeff3dc64b",
                "af645c799a76affa3afad7935d123d3796c2acf27153316a9e303f81a1459eaa");
        int[][] xyz = {{Integer.MIN_VALUE,-65,0},{-3,-64,-3},{0,-63,0},{1,4,4},
                {5,63,5},{9,67,9},{Integer.MAX_VALUE,319,Integer.MAX_VALUE}};
        var points = ByteBuffer.allocate(12 * xyz.length);
        for (var one : xyz) for (int n : one) points.putInt(n);
        for (int i = 0; i < functions.size(); i++) {
            var input = Map.of("seed", "42", "legacy_random", true, "cached", i % 2 != 0,
                    "functions", List.of(Map.of("function", Json.object(Json.parse(functions.get(i))))),
                    "ops", List.of(Map.of("fn", 0L, "volume", List.of(2L,4L,2L,-20L,-65L,0L,8L,128L,5L)),
                            Map.of("fn", 0L, "points", 7L)));
            check("native-authored-" + i, expected.get(i), DensityGradientSlice.run(input, List.of(points.array())));
        }
    }

    private static void check(String name, String expected, DensityGradientSlice.Result result) throws Exception {
        var fields = ((List<?>)result.output().get("functions")).stream()
                .map(raw -> new TreeMap<>(Json.object(raw))).toList();
        byte[] canonical = Json.stringify(Map.of("functions", fields)).getBytes(StandardCharsets.UTF_8);
        var sha = MessageDigest.getInstance("SHA-256");
        sha.update(canonical);
        for (var bytes : result.blobs()) {
            sha.update(ByteBuffer.allocate(8).putLong(bytes.length).array());
            sha.update(bytes);
        }
        String actual = HexFormat.of().formatHex(sha.digest());
        if (!actual.equals(expected)) throw new AssertionError(name + ": " + actual + " != " + expected);
    }

    private static byte[] blob(Object definition) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            for (Object item : (List<?>)definition) {
                var field = Json.object(item);
                if (field.get("i32") instanceof List<?> values) {
                    for (Object value : values) out.writeInt(Integer.parseInt(value.toString()));
                } else {
                    if (!"i32_range".equals(field.get("gen"))) throw new IllegalArgumentException("unknown gradient fixture generator");
                    String seed = field.get("seed").toString();
                    long state = seed.startsWith("-") ? Long.parseLong(seed) : Long.parseUnsignedLong(seed);
                    int count = Math.toIntExact((Long)field.get("count"));
                    for (int i = 0; i < count; i++) for (Object raw : (List<?>)field.get("ranges")) {
                        var range = (List<?>)raw;
                        long min = Integer.parseInt(range.get(0).toString()), max = Integer.parseInt(range.get(1).toString());
                        state += 0x9e3779b97f4a7c15L;
                        long mixed = (state ^ (state >>> 30)) * 0xbf58476d1ce4e5b9L;
                        mixed = (mixed ^ (mixed >>> 27)) * 0x94d049bb133111ebL;
                        out.writeInt((int)(min + Long.remainderUnsigned(mixed ^ (mixed >>> 31), max - min + 1)));
                    }
                }
            }
        }
        return bytes.toByteArray();
    }

    private static void reject(Runnable work) {
        try {
            work.run();
            throw new AssertionError("accepted out-of-slice gradient request");
        } catch (IllegalArgumentException | UnsupportedOperationException expected) {}
    }
}
