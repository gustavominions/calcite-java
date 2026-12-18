package calcite.oracle;

import calcite.data.JsonReader;
import calcite.world.TerrainOracle;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

public final class TerrainOracleTest {
    public static void main(String[] args) throws Exception {
        var aquifers=run("""
                {"seed":"-8145740175391374633","settings":"minecraft:overworld","level":[-64,384],
                 "ops":[["fill",58,-105],["fill",-17,30]]}
                """);
        require(aquifers.output().isEmpty()&&aquifers.blobs().size()==1,"real water/stone/air chunk result");
        byte[] data=aquifers.blobs().getFirst();
        var md=MessageDigest.getInstance("SHA-256");
        md.update("{}".getBytes(StandardCharsets.UTF_8));
        md.update(ByteBuffer.allocate(Long.BYTES).putLong(data.length).array());
        String digest=HexFormat.of().formatHex(md.digest(data));
        require(digest.equals("36e85c08eb3f83c3e3ea8cbed00adef4ac1e7b999919de58c66616db6df3a780"),
                "sealed aquifers-0 exact reference");

        int marks=0;
        var body=ByteBuffer.wrap(data);
        for(int fill=0;fill<2;fill++) {
            int runs=body.getInt();
            body.position(body.position()+runs*8+2*256*4);
            for(int section=0;section<24;section++) {
                int size=body.getInt();
                marks+=size;
                body.position(body.position()+size*4);
            }
        }
        require(!body.hasRemaining()&&marks>0,"real distinct fluid-boundary marks");

        var lower=run("""
                {"seed":"-7528703902232790928","settings":"minecraft:overworld","level":[-64,384],
                 "ops":[["fill",-134217728,-134217728]]}
                """);
        require(lower.blobs().isEmpty()&&lower.output().equals(Map.of("exception","NegativeArraySizeException","error","-536870597")),
                "overflow checked without allocating");
        var upper=run("""
                {"seed":"-9223372036854775808","settings":"minecraft:overworld","level":[-64,384],
                 "ops":[["column",2147483607,7]]}
                """);
        byte[] column=upper.blobs().getFirst();
        md=MessageDigest.getInstance("SHA-256");
        md.update("{}".getBytes(StandardCharsets.UTF_8));
        md.update(ByteBuffer.allocate(Long.BYTES).putLong(column.length).array());
        require("d22dfc1cc9211755028807ebd44728cfbf77e43cb8a1e85bdaec34edaf30ce9c".equals(HexFormat.of().formatHex(md.digest(column))),
                "valid near-integer-edge column generates normally");
    }

    private static TerrainOracle.Result run(String json) throws Exception {
        return TerrainOracle.run((Map<?,?>)JsonReader.parseFrame(json),List.of());
    }

    private static void require(boolean pass,String description) {
        if(!pass) throw new AssertionError(description);
    }
}
