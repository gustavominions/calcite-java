package calcite.world;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

public final class StructureWorldSliceTest {
    public static void main(String[] args) throws Exception {
        var invalid=Files.createTempFile("calcite-test-structures-", ".gz");
        try {
            Files.write(invalid,new byte[]{31,-117,8,0});
            try {
                StructureAssets.open(invalid);
                throw new AssertionError("unverified data entered structure world");
            } catch(IOException rejected) {
                if(!rejected.getMessage().contains("file SHA-256 mismatch")) throw rejected;
            }
        } finally {
            Files.deleteIfExists(invalid);
        }
        String catalog=System.getenv("CALCITE_TEST_STRUCTURE_ASSETS"),material=System.getenv("CALCITE_TEST_SURFACE_ASSETS");
        if(catalog==null||catalog.isBlank()||material==null||material.isBlank()) {
            System.out.println("Structure integration skipped: set CALCITE_TEST_STRUCTURE_ASSETS and CALCITE_TEST_SURFACE_ASSETS");
            System.out.println("ok");
            return;
        }
        var structures=StructureAssets.open(Path.of(catalog));
        var surface=SurfaceAssets.open(Path.of(material));
        var fixture=Map.of("seed","86432173","settings","minecraft:nether","level",List.of(0L,128L),
                "source",Map.of("type","minecraft:fixed","biome","minecraft:soul_sand_valley"),
                "ops",List.of(List.of("bearded",-30L,-24L)));
        var data=StructurePlacementOracle.run(fixture,List.of(),structures,surface);
        if(!data.output().isEmpty()||data.blobs().size()!=1) throw new AssertionError("fossil feature not generated");
        byte[] blob=data.blobs().getFirst();
        if(ByteBuffer.wrap(blob).getInt()<1) throw new AssertionError("fossil reference omitted");
        var sha=MessageDigest.getInstance("SHA-256");
        sha.update("{}".getBytes(StandardCharsets.US_ASCII));
        sha.update(ByteBuffer.allocate(Long.BYTES).putLong(blob.length).array());
        sha.update(blob);
        String digest=HexFormat.of().formatHex(sha.digest());
        if(!"8d7be82725913f15a970aab7db7ee2664e87967f0dfc9b6bad5c2ecee6d5226b".equals(digest)) throw new AssertionError("bearded fossil RLE and references: "+digest);
    }
}
