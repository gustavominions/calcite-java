package calcite.world;

import calcite.test.StandaloneSkip;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

public final class VoidChunkFrontierTest {
    private static final long SEED = 548373029;
    private static final ChunkPos ORIGIN = new ChunkPos(0, 0), EDGE = new ChunkPos(-1, 0);
    // The native fixture cancels a FULL request before lighting, then asks again.
    private static final String NATIVE_EDGE = "7f063736cb99d8421293354fd26cf23df0bd09acbaee70f75a84446efbae7852";
    private static final String NATIVE_REOPENED_PACKET = "0309e51ad68718664e260aa64862fe157785fbeee27bdd11e98dc82263330467";

    public static void main(String[] args) throws Exception {
        String factPath = System.getenv("CALCITE_TEST_FEATURE_FACTS"), surfacePath = System.getenv("CALCITE_TEST_SURFACE_ASSETS");
        if (factPath == null || surfacePath == null) {
            StandaloneSkip.missing("CALCITE_TEST_FEATURE_FACTS, CALCITE_TEST_SURFACE_ASSETS");
            return;
        }
        var facts = Path.of(factPath);
        var surfaces = SurfaceAssets.open(Path.of(surfacePath));
        var gen = VoidChunkGeneration.open(facts, surfaces, SEED);
        var root = Files.createTempDirectory("calcite-void-frontier");
        try {
            var saved = Files.createDirectory(root.resolve("world"));
            var region = saved.resolve("dimensions/minecraft/overworld/region");
            seedSavedWorld(saved, gen);
            var feed = SavedChunkFeed.vanilla(region, new SavedChunkFeed.Dimension(-64, 24, true),
                    (at, entity) -> Optional.empty());
            byte[] originRegion = Files.readAllBytes(region.resolve(ORIGIN.regionFilename()));
            try (var world = SavedWorldStart.open(saved)) {
                fails(() -> world.openVoidFrontier(VoidChunkGeneration.open(facts, surfaces, -9)), "exact stock Void");
                var frontier = world.openVoidFrontier(gen);
                fails(() -> world.openVoidFrontier(gen), "exclusive");
                var canceled = frontier.request(EDGE);
                assert frontier.stage(canceled);
                assert feed.read(EDGE).isEmpty() && !Files.exists(region.resolve(EDGE.regionFilename()));
                frontier.cancel(canceled);
                assert frontier.commit(canceled, 10).isEmpty();
                assert !Files.exists(region.resolve(EDGE.regionFilename()));
                var emptyRegion = Files.createFile(region.resolve(EDGE.regionFilename()));
                try (var empty = AnvilRegionFile.openReadOnly(region, -1, 0)) {
                    assert empty.read(EDGE).isEmpty();
                }
                var orphanInEmpty = Files.write(region.resolve(EDGE.externalFilename()), new byte[]{5});
                fails(() -> frontier.stage(frontier.request(EDGE)), "orphaned external");
                assert Files.size(emptyRegion) == 0 && Files.size(orphanInEmpty) == 1;
                Files.delete(orphanInEmpty);
                var current = frontier.request(EDGE);
                assert !frontier.stage(canceled);
                assert frontier.stage(current);
                assert Files.size(emptyRegion) == 0 && feed.read(EDGE).isEmpty();
                assert frontier.commit(current, 11).orElseThrow() == VoidChunkFrontier.Completion.GENERATED;
                assert frontier.commit(current, 99).isEmpty();
                assert Arrays.equals(originRegion, Files.readAllBytes(region.resolve(ORIGIN.regionFilename())));
            }
            try (var reopened = AnvilRegionFile.openReadOnly(region, -1, 0)) {
                assert reopened.timestamp(EDGE) == 11;
                assert SavedWorldWritePlan.digest(reopened.read(EDGE).orElseThrow()).equals(NATIVE_EDGE);
            }
            var wire = feed.read(EDGE).orElseThrow().encode();
            assert SavedWorldWritePlan.digest(wire).equals(NATIVE_REOPENED_PACKET);
            var packet = ChunkPacket.decode(wire);
            assert packet.position().equals(EDGE) && packet.light().sky().size() == 3;
            assert packet.light().block().isEmpty();
            try (var world = SavedWorldStart.open(saved)) {
                var frontier = world.openVoidFrontier(gen);
                var old = frontier.request(EDGE);
                var before = Files.readAllBytes(region.resolve(EDGE.regionFilename()));
                assert frontier.stage(old);
                assert frontier.commit(old, 44).orElseThrow() == VoidChunkFrontier.Completion.EXISTING;
                assert Arrays.equals(before, Files.readAllBytes(region.resolve(EDGE.regionFilename())));

                fails(() -> frontier.stage(frontier.request(new ChunkPos(10, 10))), "existing canonical FULL neighbor");
                var sidecar = new ChunkPos(1, 1);
                var orphan = region.resolve(sidecar.externalFilename());
                Files.write(orphan, new byte[]{1, 2, 3});
                fails(() -> frontier.stage(frontier.request(sidecar)), "orphaned external");
                assert Files.size(orphan) == 3;
                Files.delete(orphan);

                var entities = saved.resolve("dimensions/minecraft/overworld/entities");
                try (var entityRegion = AnvilRegionFile.open(entities, 0, 0, true)) {
                    entityRegion.write(sidecar, new byte[]{1}, AnvilCompression.DEFLATE, 3);
                }
                fails(() -> frontier.stage(frontier.request(sidecar)), "entity or POI sidecar");
                assert feed.read(sidecar).isEmpty();

                byte[] canonicalOrigin;
                try (var external = AnvilRegionFile.open(region, 0, 0, true)) {
                    canonicalOrigin = external.read(ORIGIN).orElseThrow();
                    var doc = ChunkNbtDocument.read(canonicalOrigin);
                    var section = doc.section(-4).orElseThrow();
                    var registry = VanillaWorldRegistries.v26_4_1().blockStates();
                    var kind = RuntimePalette.Kind.BLOCK_STATES;
                    var blocks = section.palette(kind, registry).orElseThrow();
                    blocks.set(8, 10, 8, SurfaceAssets.state("minecraft:stone"));
                    doc.withSection(section.withPalette(kind, registry, blocks)).writeTo(external, AnvilCompression.DEFLATE, 5);
                }
                var adjacent = new ChunkPos(1, 0);
                fails(() -> frontier.stage(frontier.request(adjacent)), "edited neighbor");
                assert feed.read(adjacent).isEmpty();
                try (var external = AnvilRegionFile.open(region, 0, 0, true)) {
                    external.write(ORIGIN, canonicalOrigin, AnvilCompression.DEFLATE, 0);
                }

                var claim = frontier.request(adjacent);
                assert frontier.stage(claim);
                try (var external = AnvilRegionFile.open(region, 0, 0, true)) {
                    external.write(adjacent, new byte[]{1}, AnvilCompression.DEFLATE, 77);
                }
                fails(() -> frontier.commit(claim, 12), "target already exists");
                // Occupied with invalid NBT, not missing despite failure to decode it.
                fails(() -> frontier.stage(frontier.request(adjacent)), "");
                try (var external = AnvilRegionFile.openReadOnly(region, 0, 0)) {
                    assert external.timestamp(adjacent) == 77;
                    assert external.read(adjacent).orElseThrow()[0] == 1;
                }
                var corrupt = new ChunkPos(32, 32);
                Path damaged = region.resolve(corrupt.regionFilename());
                Files.write(damaged, new byte[]{5, 6, 7, 8});
                fails(() -> frontier.stage(frontier.request(corrupt)), "invalid Void frontier region");
                assert Arrays.equals(new byte[]{5, 6, 7, 8}, Files.readAllBytes(damaged));
            }
        } finally {
            try (var paths = Files.walk(root)) {
                for (var path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
        System.out.println("Void frontier: canceled and reissued owner demand; native cross-region save, exact reload, refusal to overwrite");
    }

    private static void seedSavedWorld(Path world, VoidChunkGeneration gen) throws IOException {
        gen.writeNewWorldSettings(world);
        var level = new LevelData("Void frontier", 0, new LevelData.Difficulty("normal", false, false), false, 0,
                new LevelData.Spawn("minecraft:overworld", new BlockPos(8, -60, 8), 0, 0), true, List.of(), false,
                List.of(), List.of(), Optional.empty(), Optional.of(new LevelData.DataPacks(List.of("vanilla"), List.of())),
                LevelData.VANILLA_FEATURES);
        LevelDatFile.saveCurrent(world, level, 123456789);
        var saved = world.resolve("dimensions/minecraft/overworld/region");
        try (var output = AnvilRegionFile.open(saved, 0, 0, true)) {
            VoidChunkFinalization.finish(ORIGIN, gen::park).writeTo(output, AnvilCompression.DEFLATE, 0);
        }
    }

    @FunctionalInterface
    private interface Attempt { void run() throws IOException; }

    private static void fails(Attempt work, String message) throws IOException {
        try {
            work.run();
            throw new AssertionError("accepted a rejected frontier: " + message);
        } catch (IOException expected) {
            if (!message.isEmpty() && (expected.getMessage() == null || !expected.getMessage().contains(message))) throw expected;
        }
    }
}
