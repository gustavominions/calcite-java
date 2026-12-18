package calcite.oracle;

import calcite.wire.NbtCodec;
import calcite.wire.PacketReader;
import calcite.world.NbtOracle;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

public final class NbtOracleFixtureTest {
    private NbtOracleFixtureTest() {}

    public static void main(String[] args) throws Exception {
        try (var file = NbtOracleFixtureTest.class.getResourceAsStream("nbt-26.4.1.json")) {
            if (file == null) throw new AssertionError("missing NBT fixture file");
            var doc = Json.object(Json.parse(new String(file.readAllBytes(),StandardCharsets.UTF_8)));
            if (!"2246d8100a78d9ab7784a3907e5d95fb0e051c80".equals(doc.get("upstream_commit")))
                throw new AssertionError("fixture metadata not pinned");
            var cases = (List<?>) doc.get("cases");
            int knownDivergence = 0;
            for (Object raw : cases) {
                var row = Json.object(raw);
                var payloads = ((List<?>)row.get("binary")).stream().map(x -> HexFormat.of().parseHex((String)x)).toList();
                var reply = NbtOracle.run(Json.object(row.get("input")),payloads);
                var digest = MessageDigest.getInstance("SHA-256");
                // The selected exception/output metadata is ASCII, except literal quoted
                // strings; JSON.stringify escapes surrogate units while the canonical tool
                // hashes compact UTF-8. Normalize complete surrogate pairs here, never lone units.
                String wire = Json.stringify(sorted(reply.output()));
                wire = decodePairs(wire);
                digest.update(wire.getBytes(StandardCharsets.UTF_8));
                for (byte[] bytes : reply.data()) {
                    digest.update(ByteBuffer.allocate(8).putLong(bytes.length).array());
                    digest.update(bytes);
                }
                String hash = HexFormat.of().formatHex(digest.digest());
                if (!row.get("native_sha256").equals(hash)) throw new AssertionError(row.get("id") + " " + hash);
                if (!row.get("vanilla_sha256").equals(hash)) knownDivergence++;
            }
            if (cases.size() != 20 || knownDivergence != 2)
                throw new AssertionError("expected 20 fixtures with two representative divergences");
        }
        var deep = NbtOracle.run(Map.of("from","snbt","snbt","{a:".repeat(127) + "{}" + "}".repeat(127)),List.of());
        if (!"ok".equals(deep.output().get("network"))) throw new AssertionError("the local original inspection profile supports depth 128");
        try {
            NbtCodec.readNetwork(new PacketReader(deep.data().getFirst()),NbtCodec.DEFAULT_LIMITS);
            throw new AssertionError("live packet budget was loosened");
        } catch (IOException expected) { /* bounded live profile */ }
        try {
            NbtCodec.readNamed(deep.data().getLast(),NbtCodec.DEFAULT_LIMITS);
            throw new AssertionError("live saved data budget was loosened");
        } catch (IOException expected) { /* bounded live profile */ }
        var longString = NbtOracle.run(Map.of("from","snbt_any","snbt","\"" + "x".repeat(65_536) + "\""),List.of());
        if (!(longString.output().get("network") instanceof Map<?,?> exception)
                || !"UTFDataFormatException".equals(exception.get("exception"))
                || longString.data().getFirst().length != 0 || !(NbtCodec.readNamed(
                        longString.data().getLast(),NbtCodec.DEFAULT_LIMITS).tag() instanceof NbtCodec.StringTag fallback)
                || !fallback.value().isEmpty())
            throw new AssertionError("oversized string must fail network encoding and use the named-file fallback");
        System.out.println("Detached NBT: pinned binary/SNBT hashes, deterministic depth rejection, and unchanged live caps");
    }

    private static Object sorted(Object value) {
        if (value instanceof Map<?,?>) {
            var out = new TreeMap<String,Object>();
            Json.object(value).forEach((key,item) -> out.put(key,sorted(item)));
            return out;
        }
        return value;
    }

    private static String decodePairs(String text) {
        var output = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\\' && i + 1 < text.length()) {
                if (i + 11 < text.length() && text.charAt(i+1) == 'u' && text.charAt(i+6) == '\\' && text.charAt(i+7) == 'u') {
                    char high = (char)Integer.parseInt(text,i+2,i+6,16);
                    char low = (char)Integer.parseInt(text,i+8,i+12,16);
                    if (Character.isSurrogatePair(high,low)) {
                        output.append(high).append(low);
                        i += 11;
                        continue;
                    }
                }
                output.append(c).append(text.charAt(++i));
            } else output.append(c);
        }
        return output.toString();
    }
}
