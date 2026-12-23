package calcite.world;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

public final class JigsawStockTest {
    public static void main(String[] args) throws Exception {
        var at=new JigsawPools.Point(-45,25,178);
        var left=Map.of("type","direct","alias","qa:one","target","qa:first");
        var right=Map.of("type","direct","alias","qa:one","target","qa:second");
        var group=Map.of("type","random_group","groups",List.of(Map.of("data",List.of(left),"weight",0L),
                Map.of("data",List.of(right),"weight",3L)));
        var random=Map.of("type","random","alias","qa:two","targets",List.of(
                Map.of("data","qa:unused","weight",0L),Map.of("data","qa:picked","weight",1L)));
        var result=JigsawAliases.at(List.of(group,random),33,at);
        assert result.equals(Map.of("qa:one","qa:second","qa:two","qa:picked"));
        try {
            JigsawAliases.at(List.of(left,right),33,at);
            throw new AssertionError("accepted two bindings of the same alias");
        } catch(IllegalArgumentException expected) {
            assert expected.getMessage().contains("Multiple entries with same key");
        }

        String archive=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(archive==null||archive.isBlank()) {
            System.out.println("Stock jigsaw archive replay skipped: supply CALCITE_TEST_JIGSAW_BUNDLE and verified structure/surface assets");
            System.out.println("ok");
            return;
        }
        var pools=JigsawPools.openStock(Path.of(archive));
        var structures=StructureAssets.open(Path.of(System.getenv("CALCITE_TEST_STRUCTURE_ASSETS")));
        var surface=SurfaceAssets.open(Path.of(System.getenv("CALCITE_TEST_SURFACE_ASSETS")));
        var fixture=Map.of("seed","-5383517710411233858","settings","minecraft:overworld","level",List.of(-64L,384L),
                "source",Map.of("type","minecraft:fixed","biome","minecraft:dark_forest"),
                "ops",List.of(List.of("starts",9L,-28L),List.of("starts",41L,-15L),List.of("starts",75L,-30L),
                        List.of("starts",103L,-30L),List.of("starts",-18648L,-1934L),List.of("starts",-18611L,-1937L)));
        var reply=StructurePlacementOracle.run(fixture,List.of(),structures,surface,pools);
        assert reply.output().isEmpty() && reply.blobs().size()==1;
        byte[] blob=reply.blobs().getFirst();
        var digest=MessageDigest.getInstance("SHA-256");
        digest.update("{}".getBytes(StandardCharsets.US_ASCII));
        digest.update(ByteBuffer.allocate(Long.BYTES).putLong(blob.length).array());
        digest.update(blob);
        assert HexFormat.of().formatHex(digest.digest()).equals("99519ad1cd9928ff37e9c42e181a776b49d0dfd2809d25f895825566f6b3f0eb");
        System.out.println("Stock jigsaw: grouped/weighted alias binding and pinned trial chamber saved bytes");
    }
}
