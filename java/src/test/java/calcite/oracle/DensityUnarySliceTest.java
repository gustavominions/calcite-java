package calcite.oracle;

import calcite.world.DensityUnarySlice;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

public final class DensityUnarySliceTest {
    private static final Set<String> TYPES = Set.of("abs", "square", "cube", "sqrt", "half_negative", "quarter_negative",
            "reciprocal", "negate", "squeeze", "log", "sign");

    public static void main(String[] args) throws Exception {
        Path repo = Files.isDirectory(Path.of("cases/density")) ? Path.of(".") : Path.of("..");
        var source = Json.object(Json.parse(Files.readString(repo.resolve("cases/density/generated.json"))));
        var expected = Json.object(Json.object(Json.parse(Files.readString(repo.resolve("expected/26.4.1/density.json"))))
                .get("hashes"));
        int count = 0, samples = 0;
        for (var raw : (List<?>)source.get("cases")) {
            var row = Json.object(raw);
            String id = (String)row.get("id");
            String[] parts = id.split("-", 3);
            if (parts.length != 3 || !parts[0].equals("type") || !TYPES.contains(parts[1])) continue;
            var in = Json.object(row.get("input"));
            var spec = (List<?>)((List<?>)row.get("blobs")).getFirst();
            var result = DensityUnarySlice.run(in, List.of(points(spec)));
            check(id, (String)expected.get(id), result);
            samples += result.blobs().getFirst().length / 4;
            count++;
        }
        if (count != 121 || samples != 294041) throw new AssertionError("incomplete unary fixture");
        authored();
        reject();
        System.out.println("Density unary transforms: 121 sealed and two authored native cases match");
    }

    private static void authored() throws Exception {
        try (var stream = DensityUnarySliceTest.class.getResourceAsStream("density-unary-native.json")) {
            if (stream == null) throw new AssertionError("missing native unary fixture");
            var doc = Json.object(Json.parse(new String(stream.readAllBytes(), StandardCharsets.UTF_8)));
            int samples = 0;
            for (var raw : (List<?>)doc.get("cases")) {
                var row = Json.object(raw);
                var xyz = (List<?>)row.get("points");
                var buf = ByteBuffer.allocate(xyz.size() * Integer.BYTES);
                for (var n : xyz) buf.putInt(Math.toIntExact((Long)n));
                var result = DensityUnarySlice.run(Json.object(row.get("input")), List.of(buf.array()));
                check((String)row.get("id"), (String)row.get("sha256"), result);
                samples += result.blobs().getFirst().length / 4;
            }
            if (samples != 390) throw new AssertionError("incomplete authored corpus");
        }
    }

    private static void reject() {
        var good = Map.of("type", "abs", "input", 1L);
        var input = new HashMap<String,Object>(Map.of("seed", "1", "legacy_random", true, "cached", false, "ops", List.of()));
        for (var bad : List.of(
                Map.of("type", "ABS", "input", 2L),
                Map.of("type", "pow", "base", 2L, "exponent", 3L),
                Map.of("type", "abs", "input", "minecraft:overworld/depth"),
                Map.of("type", "square", "input", Map.of("type", "mul", "left", 1L, "right", 2L)),
                Map.of("type", "abs", "input", Map.of("type", "noise", "noise", Map.of("base_octave", -4L))),
                Map.of("type", "abs", "input", Map.of("type", "noise", "noise", "nonexistent")),
                Map.of("type", "sqrt", "input", Map.of("type", "sub", "left", 1L, "right", 2L)))) {
            input.put("functions", List.of(Map.of("function", bad)));
            unsupported(input);
        }
        input.put("functions", List.of(Map.of("function", good)));
        input.put("settings", "minecraft:overworld");
        unsupported(input);
    }

    private static void unsupported(Map<String,Object> input) {
        try {
            DensityUnarySlice.run(input, List.of(new byte[0]));
            throw new AssertionError("accepted a function outside the unary slice");
        } catch (UnsupportedOperationException expected) {}
    }

    private static void check(String id, String expected, DensityUnarySlice.Result result) throws Exception {
        var fields = ((List<?>)result.output().get("functions")).stream()
                .map(raw -> new TreeMap<>(Json.object(raw))).toList();
        var sha = MessageDigest.getInstance("SHA-256");
        sha.update(Json.stringify(Map.of("functions", fields)).getBytes(StandardCharsets.UTF_8));
        for (var bytes : result.blobs()) {
            sha.update(ByteBuffer.allocate(8).putLong(bytes.length).array());
            sha.update(bytes);
        }
        String actual = HexFormat.of().formatHex(sha.digest());
        if (!actual.equals(expected)) throw new AssertionError(id + ": " + actual + " != " + expected);
    }

    private static byte[] points(List<?> spec) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            for (var raw : spec) {
                var field = Json.object(raw);
                if (field.get("i32") instanceof List<?> values) {
                    for (var n : values) out.writeInt(Integer.parseInt(n.toString()));
                } else {
                    if (!"i32_range".equals(field.get("gen"))) throw new IllegalArgumentException("not a coordinate generator");
                    long state = Long.parseUnsignedLong(field.get("seed").toString());
                    int count = Math.toIntExact((Long)field.get("count"));
                    for (int i = 0; i < count; i++) for (var item : (List<?>)field.get("ranges")) {
                        var range = (List<?>)item;
                        long min = Integer.parseInt(range.get(0).toString()), max = Integer.parseInt(range.get(1).toString());
                        state += 0x9e3779b97f4a7c15L;
                        long mix = (state ^ (state >>> 30)) * 0xbf58476d1ce4e5b9L;
                        mix = (mix ^ (mix >>> 27)) * 0x94d049bb133111ebL;
                        out.writeInt((int)(min + Long.remainderUnsigned(mix ^ (mix >>> 31), max - min + 1)));
                    }
                }
            }
        }
        return bytes.toByteArray();
    }
}
