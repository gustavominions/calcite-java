package calcite.world;

import calcite.data.JsonReader;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

public final class DensityDistanceSliceTest {
    private static final Map<String, Object> FIELD = Map.of("axes", 7, "range", List.of("00000000", "7f800000"));
    private static final String FIELD_JSON = "{\"axes\":7,\"range\":[\"00000000\",\"7f800000\"]}";

    public static void main(String[] args) throws Exception {
        Path repo = Files.isDirectory(Path.of("cases/density")) ? Path.of(".") : Path.of("..");
        var source = object(JsonReader.parseFrame(Files.readString(repo.resolve("cases/density/generated.json"))));
        var expected = object(object(JsonReader.parseFrame(Files.readString(repo.resolve("expected/26.4.1/density.json"))))
                .get("hashes"));
        int count = 0, samples = 0;
        for (var raw : (List<?>)source.get("cases")) {
            var row = object(raw);
            String id = (String)row.get("id");
            if (!id.startsWith("type-distance-")) continue;
            var reply = DensityDistanceSlice.run(object(row.get("input")), List.of(blob(((List<?>)row.get("blobs")).getFirst())));
            check(id, (String)expected.get(id), 1, reply);
            samples += reply.blobs().getFirst().length / 4;
            count++;
        }
        if (count != 16 || samples != 37230) throw new AssertionError("incomplete distance fixture");
        authored();
        unsupported();
        System.out.println("Density distances: 16 sealed cases and one authored native case match");
    }

    private static void authored() throws Exception {
        var input = object(JsonReader.parseFrame("""
                {"seed":"42","legacy_random":false,"cached":true,"functions":[
                 {"function":{"type":"distance_to_point","metric":"euclidean","point":[-2147483648,2147483647,34]}},
                 {"function":{"type":"distance_to_point","metric":"euclidean_squared","point":[2147483647,-2147483648,-35]}},
                 {"function":{"type":"distance_to_point","metric":"manhattan","point":[0,0,-2147483648]}},
                 {"function":{"type":"distance_to_point","metric":"chebyshev","point":[0,0,2147483647]}}],
                 "ops":[{"fn":3,"volume":[2,3,2,-2147483648,2147483646,-1,2,5,5]},
                        {"fn":1,"points":3},{"fn":2,"points":2},{"fn":0,"volume":[2,2,2,2147483646,-2147483648,18,3,7,2]}]}
                """));
        var points = ByteBuffer.allocate(60);
        for (int[] p : new int[][]{{Integer.MIN_VALUE,Integer.MAX_VALUE,34},{Integer.MAX_VALUE,Integer.MIN_VALUE,-35},
                {-2,-2,-2},{1,2,3},{Integer.MIN_VALUE,Integer.MIN_VALUE,Integer.MIN_VALUE}})
            for (int v : p) points.putInt(v);
        check("native multipoint wrap", "01be863477c7e5378e6e280df3821c190f77936b6eba0aa38339b60a25078a9e",
                4, DensityDistanceSlice.run(input, List.of(points.array())));
    }

    private static void unsupported() {
        for (String invalid : List.of(
                """
                {"seed":"42","legacy_random":false,"cached":false,
                 "functions":[{"function":{"type":"gradient","axis":"x","from_coordinate":0,"to_coordinate":10,
                                            "from_value":0,"to_value":1}}],"ops":[]}
                """,
                """
                {"seed":"42","legacy_random":false,"cached":false,
                 "functions":[{"function":{"type":"distance_to_point","metric":"none","point":[0,0,0]}}],"ops":[]}
                """)) {
            try {
                DensityDistanceSlice.run(object(JsonReader.parseFrame(invalid)), List.of(new byte[0]));
                throw new AssertionError("out-of-slice function accepted");
            } catch (UnsupportedOperationException | IllegalArgumentException expected) {}
        }
    }

    private static void check(String id, String expected, int roots, DensityDistanceSlice.Result reply) throws Exception {
        if (!reply.output().equals(Map.of("functions", Collections.nCopies(roots, FIELD))))
            throw new AssertionError(id + ": wrong range or axes: " + reply.output());
        String json = "{\"functions\":[" + String.join(",", Collections.nCopies(roots, FIELD_JSON)) + "]}";
        var sha = MessageDigest.getInstance("SHA-256");
        sha.update(json.getBytes(StandardCharsets.UTF_8));
        for (var bytes : reply.blobs()) {
            sha.update(ByteBuffer.allocate(8).putLong(bytes.length).array());
            sha.update(bytes);
        }
        String actual = HexFormat.of().formatHex(sha.digest());
        if (!actual.equals(expected)) throw new AssertionError(id + ": " + actual + " != " + expected);
    }

    private static Map<?,?> object(Object raw) { return (Map<?,?>)raw; }

    private static byte[] blob(Object definition) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            for (Object item : (List<?>)definition) {
                var field = object(item);
                if (field.get("i32") instanceof List<?> values) {
                    for (var v : values) out.writeInt(Integer.parseInt(v.toString()));
                    continue;
                }
                if (!"i32_range".equals(field.get("gen"))) throw new IllegalArgumentException("unknown distance fixture generator");
                String seed = field.get("seed").toString();
                long state = seed.startsWith("-") ? Long.parseLong(seed) : Long.parseUnsignedLong(seed);
                int count = Math.toIntExact((Long)field.get("count"));
                for (int i = 0; i < count; i++) for (var raw : (List<?>)field.get("ranges")) {
                    var range = (List<?>)raw;
                    long min = Integer.parseInt(range.get(0).toString()), max = Integer.parseInt(range.get(1).toString());
                    state += 0x9e3779b97f4a7c15L;
                    long mix = (state ^ (state >>> 30)) * 0xbf58476d1ce4e5b9L;
                    mix = (mix ^ (mix >>> 27)) * 0x94d049bb133111ebL;
                    out.writeInt((int)(min + Long.remainderUnsigned(mix ^ (mix >>> 31), max - min + 1)));
                }
            }
        }
        return bytes.toByteArray();
    }
}
