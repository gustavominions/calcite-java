package calcite.oracle;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** The pinned hand-edits scenario through the real framed oracle adapter. */
public final class LightOracleTest {
    private static final String EXPECTED = "8dd0acba13d4e32894eec3a38a9f71e31364cc26d027a4377ea978441f959fb8";

    public static void main(String[] args) throws Exception {
        Map<String, Object> fixture;
        try (var stream = Objects.requireNonNull(LightOracleTest.class.getResourceAsStream("light-edits-26.4.1.json"))) {
            fixture = Json.object(Json.parse(new String(stream.readAllBytes(), StandardCharsets.UTF_8)));
        }
        var edit = Json.object(((List<?>) fixture.get("cases")).getFirst());
        var requests = new ByteArrayOutputStream();
        var wire = new DataOutputStream(requests);
        Main.emit(wire, Map.of("type", "hello", "protocol", 1), List.of());
        Main.emit(wire, Map.of("type", "run", "id", 32, "probe", "light", "case", edit.get("id"),
                "input", edit.get("input")), List.of());
        Main.emit(wire, Map.of("type", "bye"), List.of());

        var replies = new ByteArrayOutputStream();
        Main.run(new DataInputStream(new ByteArrayInputStream(requests.toByteArray())), new DataOutputStream(replies), false);
        var input = new DataInputStream(new ByteArrayInputStream(replies.toByteArray()));
        var intro = Main.read(input);
        require(Long.valueOf(1).equals(Json.object(intro.header().get("probes")).get("light")), "light probe version");
        var result = Main.read(input);
        require(result.header().get("id").equals(32L) && result.header().get("status").equals("ok")
                && Json.object(result.header().get("output")).isEmpty(), "light result metadata: " + result.header());
        require(result.blobs().size() == 1, "one output blob");
        byte[] data = result.blobs().getFirst();
        var hash = MessageDigest.getInstance("SHA-256");
        hash.update(new byte[]{'{', '}'});
        hash.update(ByteBuffer.allocate(8).putLong(data.length).array());
        require(EXPECTED.equals(HexFormat.of().formatHex(hash.digest(data))), "exact edition transcript hash");
        require(Main.read(input).header().get("type").equals("bye") && Main.read(input) == null, "complete rig exchange");
        System.out.println("LightOracleTest: exact framed 26.4.1 hand-edit case");
    }

    private static void require(boolean match, String explanation) {
        if (!match) throw new AssertionError(explanation);
    }
}
