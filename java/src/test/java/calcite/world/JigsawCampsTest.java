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
import static calcite.world.JigsawPools.*;

public final class JigsawCampsTest {
    public static void main(String[] args) throws Exception {
        var source=new Connector(new Point(2,3,4),Direction.WEST,Direction.UP,false,
                "minecraft:edge","minecraft:pool","minecraft:link",0,0);
        var candidate=new Connector(new Point(0,0,0),Direction.EAST,Direction.UP,false,
                "minecraft:link",EMPTY,EMPTY,0,0);
        assert source.attaches(candidate);
        assert !source.attaches(new Connector(candidate.pos(),Direction.EAST,Direction.SOUTH,false,
                candidate.name(),candidate.pool(),candidate.target(),0,0));
        assert source.at(new Point(8,9,10),1).pos().equals(new Point(4,12,12));
        assert source.at(new Point(8,9,10),1).front()==Direction.NORTH;
        assert source.at(new Point(8,9,10),1).top()==Direction.UP;

        var wrong=Files.createTempFile("calcite-test-jigsaw-", ".jar");
        try {
            Files.write(wrong,new byte[]{80,75,3,4});
            try {
                JigsawPools.openAbandonedCamps(wrong);
                throw new AssertionError("accepted unauthenticated jigsaw input");
            } catch(IOException rejected) {
                assert rejected.getMessage().contains("pinned official 26.4.1 bundle");
            }
        } finally {
            Files.deleteIfExists(wrong);
        }

        String archive=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(archive==null||archive.isBlank()) {
            System.out.println("Jigsaw bundle integration skipped: set CALCITE_TEST_JIGSAW_BUNDLE and local structure/surface inputs");
            System.out.println("ok");
            return;
        }
        var poolCatalog=JigsawPools.openAbandonedCamps(Path.of(archive));
        var structures=StructureAssets.open(Path.of(System.getenv("CALCITE_TEST_STRUCTURE_ASSETS")));
        var surface=SurfaceAssets.open(Path.of(System.getenv("CALCITE_TEST_SURFACE_ASSETS")));
        var pool=poolCatalog.pool("minecraft:abandoned_camp/tent/forest");
        assert pool.weighted().size()==10 && pool.fallback().equals(EMPTY);
        var forest=poolCatalog.at(pool.weighted().getFirst(),new Point(0,0,0),0,WorldgenRandom.legacy(0));
        assert forest.size()==2 && forest.getFirst().pool().equals("minecraft:abandoned_camp/camp/forest");

        var fixture=Map.of("seed","1","settings","minecraft:overworld","level",List.of(-64L,384L),
                "source",Map.of("type","minecraft:fixed","biome","minecraft:forest"),
                "ops",List.of(List.of("starts",23L,-15L),List.of("starts",40L,-21L),List.of("starts",87L,-11L),
                        List.of("starts",136L,-32L),List.of("starts",-13075L,-12801L),List.of("starts",-13034L,-12776L)));
        var reply=StructurePlacementOracle.run(fixture,List.of(),structures,surface,poolCatalog);
        assert reply.output().isEmpty() && reply.blobs().size()==1;
        byte[] blob=reply.blobs().getFirst();
        var digest=MessageDigest.getInstance("SHA-256");
        digest.update("{}".getBytes(StandardCharsets.US_ASCII));
        digest.update(ByteBuffer.allocate(Long.BYTES).putLong(blob.length).array());
        digest.update(blob);
        assert HexFormat.of().formatHex(digest.digest()).equals("3f6fb234c21520c9b0c615d1713630d02953d4039cef08bcafccc0002eb50a4d");
        System.out.println("Abandoned camp jigsaw: authenticated weighted pool, connector rotation and six ordered reference starts");
    }
}
