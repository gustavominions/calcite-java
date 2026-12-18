package calcite.oracle;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

final class DensitySliceFixtures {
    private DensitySliceFixtures() {}

    static void check(String id, String expected, Map<String,Object> output, List<byte[]> blobs) throws Exception {
        String actual = HexFormat.of().formatHex(digest(output, blobs));
        if (!actual.equals(expected)) throw new AssertionError(id + ": " + actual + " != " + expected);
    }

    static byte[] digest(Map<String,Object> output, List<byte[]> blobs) throws Exception {
        var fields = ((List<?>)output.get("functions")).stream()
                .map(raw -> new TreeMap<>(Json.object(raw))).toList();
        var sha = MessageDigest.getInstance("SHA-256");
        sha.update(Json.stringify(Map.of("functions", fields)).getBytes(StandardCharsets.UTF_8));
        for (var bytes : blobs) {
            sha.update(ByteBuffer.allocate(8).putLong(bytes.length).array());
            sha.update(bytes);
        }
        return sha.digest();
    }

    static byte[] points(List<?> spec) throws IOException {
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
