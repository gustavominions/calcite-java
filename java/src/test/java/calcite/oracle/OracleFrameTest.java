package calcite.oracle;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.nio.ByteBuffer;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class OracleFrameTest {
    private OracleFrameTest() {}

    public static void main(String[] args) throws Exception {
        Map<String,Object> input = new LinkedHashMap<>();
        input.put("echo", Arrays.asList("é 中 😀 \0 \t \"q\"", 9007199254740991L, null));
        byte[] blob = {0, -1, 16};
        var requests = new ByteArrayOutputStream();
        var req = new DataOutputStream(requests);
        Main.emit(req, Map.of("type", "hello", "protocol", 1), List.of());
        Main.emit(req, Map.of("type", "run", "id", 7L, "probe", "ping", "input", input), List.of(blob, new byte[0]));
        Main.emit(req, Map.of("type", "bye"), List.of());
        var parsedIn = new DataInputStream(new ByteArrayInputStream(requests.toByteArray()));
        var replies = new ByteArrayOutputStream();
        Main.run(parsedIn, new DataOutputStream(replies), false);
        var parsed = new DataInputStream(new ByteArrayInputStream(replies.toByteArray()));
        check(Main.read(parsed).header().get("protocol").equals(1L));
        var result = Main.read(parsed);
        check(result.header().get("output").equals(input));
        check(result.header().get("id").equals(7L));
        check(Arrays.equals(result.blobs().getFirst(), blob));
        check(result.blobs().get(1).length == 0);
        check(Main.read(parsed).header().get("type").equals("bye"));
        check(Main.read(parsed) == null);

        byte[] computed = MathProbes.mth("floor", List.of(ByteBuffer.allocate(24)
                .putDouble(Double.NEGATIVE_INFINITY).putDouble(-1.01).putDouble(Double.NaN).array()));
        var ints = ByteBuffer.wrap(computed);
        check(ints.getInt() == Integer.MIN_VALUE && ints.getInt() == -2 && ints.getInt() == 0);
        try {
            Main.read(new DataInputStream(new ByteArrayInputStream(new byte[]{0, 0, 0, 5, '{'})));
            throw new AssertionError("a truncated frame was accepted");
        } catch (EOFException expected) {
            // Expected.
        }
        String longToken = "simple key and value".repeat(5_000);
        check(Json.parse(Json.stringify(longToken)).equals(longToken));
        var escaped = "prefix \" \\ \n \t \r \b \f \u0000 é 中 😀 suffix";
        check(Json.parse(Json.stringify(escaped)).equals(escaped));
        check(Json.parse("9223372036854775807").equals(Long.MAX_VALUE));
        check(Json.parse("-9223372036854775808").equals(Long.MIN_VALUE));
        check(Json.parse("2.50e-2").equals(new BigDecimal("0.0250")));
        for (String invalid : List.of("\"bad\\u0x00\"", "{\"dup\":null,\"dup\":2}", "1.", "2e+", "00")) {
            try {
                Json.parse(invalid);
                throw new AssertionError("accepted invalid JSON: " + invalid);
            } catch (IllegalArgumentException expected) {
                // Expected.
            }
        }
        System.out.println("Oracle framing, numeric semantics and round-trip checks OK");
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError("Oracle check failed");
    }
}
