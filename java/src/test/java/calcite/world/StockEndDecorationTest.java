package calcite.world;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;

public final class StockEndDecorationTest {
    public static void main(String[] args) throws Exception {
        var facts = System.getenv("CALCITE_TEST_FEATURE_FACTS");
        var surfaces = System.getenv("CALCITE_TEST_SURFACE_ASSETS");
        var carvers = System.getenv("CALCITE_TEST_CARVER_ASSETS");
        var structures = System.getenv("CALCITE_TEST_STRUCTURE_ASSETS");
        if (facts == null || surfaces == null || carvers == null || structures == null) {
            System.out.println("Stock End decoration skipped: requires pinned feature, surface, carver and structure exports");
            return;
        }
        var featureAssets = FeatureFacts.open(Path.of(facts));
        var surfaceAssets = SurfaceAssets.open(Path.of(surfaces));
        var carverAssets = CarverAssets.open(Path.of(carvers));
        var structureAssets = StructureAssets.open(Path.of(structures));
        var cityHalo = new StockEndDecoration(new ChunkPos(114, 34), 42, featureAssets,
                surfaceAssets, carverAssets, structureAssets);
        // pinned structures returns an end-city start at the outside corner of this halo.
        check(!cityHalo.checkStart(new ChunkPos(124, 44)) && cityHalo.decorate().isEmpty()
                && !cityHalo.checkStart(new ChunkPos(114, 34)), "nonempty halo did not close the cohort");

        var owner = new StockEndDecoration(new ChunkPos(64, 0), 42, featureAssets,
                surfaceAssets, carverAssets, structureAssets);
        check(owner.decorate().isEmpty(), "missing starts treated as empty");
        for (int z = -10; z <= 10; z++) for (int x = 54; x <= 74; x++) {
            if (x == 74 && z == 10) continue;
            check(owner.checkStart(new ChunkPos(x, z)), "native halo has no starts at " + x + "," + z);
        }
        check(!owner.checkStart(new ChunkPos(74, 9)) && !owner.checkStart(new ChunkPos(75, 10)),
                "duplicate or out-of-halo result recorded");
        check(owner.decorate().isEmpty(), "unchecked corner of the 21x21 halo was ignored");
        check(owner.checkStart(new ChunkPos(74, 10)), "final verified empty start was refused");
        var columns = owner.decorate().orElseThrow();
        check(columns.size() == 25, "missing shared output");
        check(owner.decorate().isEmpty() && !owner.checkStart(new ChunkPos(74, 10)), "cohort was opened after transfer");

        var frame = new ByteArrayOutputStream();
        var out = new DataOutputStream(frame);
        out.writeInt(columns.size());
        var order = columns.keySet().stream().sorted(Comparator.comparingInt(ChunkPos::z).thenComparingInt(ChunkPos::x)).toList();
        int chorus = 0;
        int endStone = SurfaceAssets.state("minecraft:end_stone");
        for (var position : order) {
            var body = columns.get(position);
            out.writeInt(position.x());
            out.writeInt(position.z());
            body.emit(out);
            check(body.post.stream().allMatch(List::isEmpty)
                    && body.blocksScheduled.isEmpty() && body.fluidsScheduled.isEmpty(), "unexpected native post work");
            for (int state : body.blocks) if (state != FeatureRegion.AIR && state != endStone) chorus++;
        }
        out.writeInt(0); // the verified pass would refuse any POI edit
        var hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(frame.toByteArray()));
        check(chorus == 351 && frame.size() == 205_708
                && hash.equals("a2bd0f7aeb39d89a282c1b1dab89dc8a75377ab163fa0c2d8fd538a3b1fda453"),
                "native structured stock End cohort did not match: " + chorus + " " + frame.size() + " " + hash);
        System.out.println("Stock End decoration: 441 checked start cells and 25 native-matched columns with 351 chorus blocks");
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
