package calcite.wire;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

public final class MojangSessionVerifierTest {
    public static void main(String[] args) throws Exception {
        String id = "31323334353637383930313233343536";
        var expected = UUID.fromString("31323334-3536-3738-3930-313233343536");
        String body = """
                {"id":"%s","name":"player","ignored":{"flag":true,"rate":-0.6e+2},"profileActions":[],
                 "properties":[{"name":"textures","value":"example","signature":"abc"}]}
                """.formatted(id);
        var verified = MojangSessionVerifier.interpret(200, bytes(body), "Player").orElseThrow();
        check(verified.id().equals(expected) && verified.name().equals("Player"), "verified identity");
        check(verified.properties().equals(List.of(new LoginPackets.Property("textures", "example", "abc"))),
                "verified properties");
        String legacy = """
                {"id":"%s","properties":{"textures":["sample", "value"]}}
                """.formatted(id);
        check(MojangSessionVerifier.interpret(200, bytes(legacy), "Player").orElseThrow().properties().size() == 2,
                "legacy property map");
        check(MojangSessionVerifier.interpret(204, new byte[0], "Player").isEmpty(), "no authoritative join");
        check(MojangSessionVerifier.interpret(302, bytes(body), "Player").isEmpty(), "redirect denial");
        check(MojangSessionVerifier.interpret(200, bytes(body), "Other").isEmpty(), "name mismatch denial");
        check(MojangSessionVerifier.interpret(200, bytes(body + "bad"), "Player").isEmpty(), "trailing JSON");
        check(MojangSessionVerifier.interpret(200, bytes("{\"id\":\"%s\",\"id\":\"%s\"}".formatted(id, id)),
                "Player").isEmpty(), "duplicate identity field");
        failure(503, new byte[0]);
        failure(200, new byte[MojangSessionVerifier.MAX_BODY + 1]);
        System.out.println("MojangSessionVerifierTest: JSON authority fixtures, denial, service error and bounds passed (no live request)");
    }

    private static void failure(int status, byte[] data) throws Exception {
        try {
            MojangSessionVerifier.interpret(status, data, "Player");
            throw new AssertionError("expected service error");
        } catch (IOException expected) { }
    }
    private static byte[] bytes(String json) { return json.getBytes(StandardCharsets.UTF_8); }
    private static void check(boolean ok, String failure) { if (!ok) throw new AssertionError(failure); }
}
