package calcite.oracle;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;

public final class CollectionsOracleTest {
    private CollectionsOracleTest() {}
    private static void check(boolean value) {
        if (!value) throw new AssertionError("collection oracle mismatch");
    }

    public static void main(String[] args) throws Exception {
        try (var f = CollectionsOracleTest.class.getResourceAsStream("collections-removal-26.4.1.json")) {
            if (f == null) throw new AssertionError("published collection fixture is missing");
            var fixture = Json.object(Json.parse(new String(f.readAllBytes(), StandardCharsets.UTF_8)));
            check("2246d8100a78d9ab7784a3907e5d95fb0e051c80".equals(fixture.get("upstream_commit")));
            for (Object item : (List<?>) fixture.get("cases")) {
                var c = Json.object(item);
                byte[] output = CollectionsOracle.run(Json.object(c.get("input")));
                var digest = MessageDigest.getInstance("SHA-256");
                digest.update(new byte[]{'{', '}'});
                digest.update(ByteBuffer.allocate(8).putLong(output.length).array());
                var actual = HexFormat.of().formatHex(digest.digest(output));
                if (!actual.equals(c.get("sha256"))) throw new AssertionError(c.get("id") + ": " + actual);
            }
        }

        var operations = Json.object(Json.parse("""
                {"collection":"open_hash_map","key":"int","capacity":0,"ops":[
                  ["trim"],["get","0"],["put","0",-2147483648],["get","0"],["iter"],
                  ["remove_iter",3,0],["contains","0"],["size"],["trim"],["put","3",0],["get","3"]]}
                """));
        var out = new DataInputStream(new ByteArrayInputStream(CollectionsOracle.run(operations)));
        check(!out.readBoolean());   // missing zero
        check(!out.readBoolean());   // first put
        check(out.readBoolean() && out.readInt() == Integer.MIN_VALUE);
        check(out.readInt() == 1 && out.readInt() == 0 && out.readInt() == Integer.MIN_VALUE);
        check(out.readInt() == 1 && out.readInt() == 0);
        check(!out.readBoolean() && out.readInt() == 0);
        check(!out.readBoolean() && out.readBoolean() && out.readInt() == 0 && out.read() == -1);
        System.out.println("Collections oracle: three exact removal fixtures, zero-slot and default-value semantics passed");
    }
}
