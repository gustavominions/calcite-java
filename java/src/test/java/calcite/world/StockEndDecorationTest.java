package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.game.ScheduledBlockTicks;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.LongTag;
import calcite.wire.PacketWriter;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public final class StockEndDecorationTest {
    private static final ChunkPos CENTER = new ChunkPos(64, 0);
    private static final long TIME = 150;

    public static void main(String[] args) throws Exception {
        var facts = System.getenv("CALCITE_TEST_FEATURE_FACTS");
        var surfaces = System.getenv("CALCITE_TEST_SURFACE_ASSETS");
        var carvers = System.getenv("CALCITE_TEST_CARVER_ASSETS");
        var structures = System.getenv("CALCITE_TEST_STRUCTURE_ASSETS");
        if (facts == null || surfaces == null || carvers == null || structures == null) {
            StandaloneSkip.missing("CALCITE_TEST_FEATURE_FACTS, CALCITE_TEST_SURFACE_ASSETS, CALCITE_TEST_CARVER_ASSETS, CALCITE_TEST_STRUCTURE_ASSETS");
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

        var owner = new StockEndDecoration(CENTER, 42, featureAssets,
                surfaceAssets, carverAssets, structureAssets);
        check(owner.decorate().isEmpty() && owner.initializeLight().isEmpty(), "missing starts treated as empty");
        for (int z = -10; z <= 10; z++) for (int x = 54; x <= 74; x++) {
            if (x == 74 && z == 10) continue;
            check(owner.checkStart(new ChunkPos(x, z)), "native halo has no starts at " + x + "," + z);
        }
        check(!owner.checkStart(new ChunkPos(74, 9)) && !owner.checkStart(new ChunkPos(75, 10)),
                "duplicate or out-of-halo result recorded");
        check(owner.decorate().isEmpty() && owner.initializeLight().isEmpty(), "unchecked corner of the 21x21 halo was ignored");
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
            body.emit(out, true); // The expected native frame uses structured entity serialization.
            check(body.post.stream().allMatch(List::isEmpty)
                    && body.blocksScheduled.isEmpty() && body.fluidsScheduled.isEmpty(), "unexpected native post work");
            for (int state : body.blocks) if (state != FeatureRegion.AIR && state != endStone) chorus++;
        }
        out.writeInt(0); // the verified pass would refuse any POI edit
        var hash = hash(frame);
        check(chorus == 351 && frame.size() == 205_708
                && hash.equals("a2bd0f7aeb39d89a282c1b1dab89dc8a75377ab163fa0c2d8fd538a3b1fda453"),
                "native structured stock End cohort did not match: " + chorus + " " + frame.size() + " " + hash);
        // A former terrain copy cannot change the captured light input.
        columns.get(CENTER).store(new FeatureRegion.Pos(1024, 200, 0), SurfaceAssets.state("minecraft:glowstone"));
        checkLightAndPending(owner);
        System.out.println("Stock End decoration: 441 checked starts, 351 chorus blocks, native holder-gated light and pending queues");
    }

    private static void checkLightAndPending(StockEndDecoration owner) throws Exception {
        var initialized = owner.initializeLight().orElseThrow();
        var trace = new StringBuilder();
        report(trace, "stock-init", initialized.initializedColumns(), Optional.empty());
        check(owner.initializeLight().isEmpty() && initialized.stepLight().isEmpty()
                && initialized.takeUnmarkedTicks().isEmpty(), "fresh initialization was reused, lit, or yielded ticks");
        var initial = new ByteArrayOutputStream();
        writeLight(new DataOutputStream(initial), initialized);
        check(hash(initial).equals("a080ad9db11b39f993590ecf415b26c33e72b2c2c8ce079540dc2782e5c8d118"), "native initial light");

        initialized.holderFull(CENTER, true);
        initialized.holderFull(CENTER, false);
        var canceled = initialized.stepLight();
        report(trace, "canceled", List.of(), canceled);
        var edge = new ChunkPos(65, 0);
        initialized.holderFull(edge, true);
        var incomplete = initialized.stepLight();
        report(trace, "edge", List.of(), incomplete);
        check(canceled.isEmpty() && incomplete.isEmpty() && !initialized.lightEnabled(edge)
                && initialized.takeUnmarkedTicks().isEmpty(), "an ineligible request lit terrain");

        initialized.holderFull(CENTER, true);
        check(initialized.takeUnmarkedTicks().isEmpty(), "holder intent alone yielded ticks");
        var lit = initialized.stepLight();
        report(trace, "center", List.of(), lit);
        var settled = new ByteArrayOutputStream();
        var out = new DataOutputStream(settled);
        out.writeInt(lit.orElseThrow().drainedEntries());
        writeLight(out, initialized);
        var digest = hash(settled);
        check(digest.equals("e67104de16f288d979e53de33f44a0d97f2a9ae946948e86d2edeffe6bcc6fee"),
                "native propagated light: " + digest);

        initialized.holderFull(CENTER, true);
        report(trace, "repeat", List.of(), initialized.stepLight());
        check(initialized.stepLight().isEmpty(), "center did not stay drained");
        try (var input = Objects.requireNonNull(StockEndDecorationTest.class.getResourceAsStream("stock-end-light-26.4.1.txt"))) {
            check(new String(input.readAllBytes(), StandardCharsets.UTF_8).contentEquals(trace), trace.toString());
        }

        var pending = initialized.takeUnmarkedTicks().orElseThrow();
        check(pending.position().equals(CENTER) && initialized.takeUnmarkedTicks().isEmpty(), "pending token escaped twice");
        var blocks = new ScheduledBlockTicks();
        var fluids = new ScheduledBlockTicks();
        var metadata = LevelData.parse(new CompoundTag(Map.of("Time", new LongTag(TIME))));
        var prepared = new PreparedOverworldTick(metadata, SavedWorldClocks.load(Optional.empty()), blocks, fluids);
        check(prepared.registerGeneratedPending(pending) && !prepared.registerGeneratedPending(pending),
                "real stock pending registration was missed or repeated");
        prepared.runScheduled(true, Set::of,
                ignored -> { throw new AssertionError("a block tick ran without eligibility"); },
                ignored -> { throw new AssertionError("a fluid tick ran without eligibility"); });
        var key = new calcite.game.BlockPos.ChunkPos(CENTER.x(), CENTER.z());
        for (var queue : List.of(blocks, fluids)) {
            var bytes = new ByteArrayOutputStream();
            var tickTrace = new DataOutputStream(bytes);
            check(queue.scheduled(key).isEmpty(), "stock handoff unpacked work");
            tickTrace.writeInt(queue.save(key, TIME).orElseThrow().size());
            tickTrace.writeInt(0); // no callback selected
            tickTrace.writeInt(queue.count(key));
            check(hash(bytes).equals("15ec7bf0b50732b49f8228e07d24365338f9e3ab994b00af08e5a3bffe55fd8b"),
                    "native pending empty queue did not match");
        }
    }

    private static void report(StringBuilder trace, String phase, List<ChunkPos> initialized,
                               Optional<StockEndDecoration.Lit> lit) {
        trace.append(phase).append(' ').append(keys(initialized)).append(' ')
                .append(keys(lit.stream().map(StockEndDecoration.Lit::position).toList())).append('\n');
    }

    private static String keys(List<ChunkPos> positions) {
        return positions.isEmpty() ? "-" : String.join(",", positions.stream().map(p -> p.x() + ":" + p.z()).toList());
    }

    private static void writeLight(DataOutputStream out, StockEndDecoration.Initialized light) throws Exception {
        out.writeBoolean(light.hasLightWork());
        for (int x = 63; x <= 65; x++) for (int z = -1; z <= 1; z++)
            out.writeBoolean(light.lightEnabled(new ChunkPos(x, z)));
        var samples = List.of(new BlockPos(1024, 64, 0), new BlockPos(1039, 64, 0), new BlockPos(1040, 64, 0),
                new BlockPos(1039, 75, 15), new BlockPos(1039, 75, 16), new BlockPos(1024, 200, 0), new BlockPos(1024, -1, 0));
        for (boolean sky : new boolean[]{false, true}) for (var pos : samples) out.writeByte(light.lightValue(sky, pos));
        for (var pos : List.of(CENTER, new ChunkPos(65, 0), new ChunkPos(64, 1))) {
            var packet = new PacketWriter();
            light.lightData(pos).write(packet);
            out.writeInt(packet.size());
            out.write(packet.toByteArray());
        }
    }

    private static String hash(ByteArrayOutputStream bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()));
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
