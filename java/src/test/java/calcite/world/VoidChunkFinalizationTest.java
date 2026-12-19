package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.LongTag;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;

public final class VoidChunkFinalizationTest {
    private record Fixture(ChunkPos pos, String hash, List<Integer> skySections) {}
    private static final ChunkPos ORIGIN = new ChunkPos(0, 0);

    public static void main(String[] args) throws Exception {
        String facts = System.getenv("CALCITE_TEST_FEATURE_FACTS");
        String surface = System.getenv("CALCITE_TEST_SURFACE_ASSETS");
        if (facts == null || surface == null) {
            StandaloneSkip.missing("CALCITE_TEST_FEATURE_FACTS, CALCITE_TEST_SURFACE_ASSETS");
            return;
        }
        var fixtures = List.of(
                at(0, 0, "dab3e810459cfeeaef52fc6eea318ec6a12871cdeb31e3fe28c3f05f14181d13", -4, -3),
                at(-1, 0, "7f063736cb99d8421293354fd26cf23df0bd09acbaee70f75a84446efbae7852", -5, -4, -3),
                at(1, 1, "42cd2a325768f70393f14c602c6e8693044a857351633a0aaf84a898374fe258", -5, -4, -3),
                at(2, 0, "fa47ce95eb4ef538f971a1ebc3d944afcbe4d2773f40a7d3bfcc375be54e3a6a", -5, -4, -3),
                at(5, -6, "ed145ddd34baed63f841ebcdcbe187ffc78e0882c56371fc59257acc3956c377"));
        var temp = Files.createTempDirectory("calcite-java-lit-void");
        try {
            var materials = SurfaceAssets.open(Path.of(surface));
            for (long seed : new long[]{548373029, -9})
                verify(temp.resolve(Long.toString(seed)), VoidChunkGeneration.open(Path.of(facts), materials, seed), fixtures);
        } finally {
            try (var paths = Files.walk(temp)) {
                for (var path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
        System.out.println("Void chunk finalization: ten native save matches and SavedChunkFeed packet round trips");
    }

    private static Fixture at(int x, int z, String hash, Integer... sky) {
        return new Fixture(new ChunkPos(x, z), hash, List.of(sky));
    }

    private static void verify(Path dir, VoidChunkGeneration generator, List<Fixture> fixtures) throws Exception {
        var parked = dir.resolve("parked");
        var finished = dir.resolve("finished");
        var diagonal = new ChunkPos(1, 1);
        var neighborhood = new LinkedHashSet<ChunkPos>();
        for (var fixture : fixtures)
            for (int x = fixture.pos.x() - 1; x <= fixture.pos.x() + 1; x++)
                for (int z = fixture.pos.z() - 1; z <= fixture.pos.z() + 1; z++) neighborhood.add(new ChunkPos(x, z));
        for (var pos : neighborhood) if (!diagonal.equals(pos)) park(generator, parked, pos);
        try (var out = AnvilRegionFile.open(finished, 0, 0, true)) {
            fails(() -> generator.finishParked(ORIGIN, parked, out, 100), "missing parked chunk");
            assert !out.hasChunk(ORIGIN);
        }
        park(generator, parked, diagonal);
        var fingerprint = hashes(parked);

        var feed = SavedChunkFeed.vanilla(finished, new SavedChunkFeed.Dimension(-64, 24, true),
                (chunk, entity) -> Optional.empty());
        for (var fixture : fixtures) {
            var pos = fixture.pos;
            try (var out = AnvilRegionFile.open(finished, pos.regionX(), pos.regionZ(), true)) {
                generator.finishParked(pos, parked, out, 100);
                fails(() -> generator.finishParked(pos, parked, out, 200), "chunk already exists");
            }
            try (var reopened = AnvilRegionFile.openReadOnly(finished, pos.regionX(), pos.regionZ())) {
                assert reopened.timestamp(pos) == 100;
                assert digest(reopened.read(pos).orElseThrow()).equals(fixture.hash) : pos;
                var document = ChunkNbtDocument.readFrom(reopened, pos).orElseThrow();
                assert document.status().orElseThrow().equals("minecraft:full");
                assert document.sections().stream().filter(s -> s.light(true).isPresent())
                        .map(ChunkSectionNbt::y).toList().equals(fixture.skySections);
            }
            var packet = ChunkPacket.decode(feed.read(pos).orElseThrow().encode());
            assert packet.position().equals(pos);
            assert packet.light().sky().size() == fixture.skySections.size();
            assert packet.light().block().isEmpty();
            if (ORIGIN.equals(pos)) {
                var bottom = NibbleLayer.fromBytes(packet.light().sky().getFirst());
                assert bottom.get(8, 2, 8) == 0 && bottom.get(8, 4, 8) == 15;
            }
        }
        assert hashes(parked).equals(fingerprint) : "parked regions changed during finish";

        try (var source = AnvilRegionFile.open(parked, 0, 0, true)) {
            var document = ChunkNbtDocument.readFrom(source, diagonal).orElseThrow();
            var fields = new LinkedHashMap<>(document.tag().children());
            fields.put("LastUpdate", new LongTag(1));
            document.withTag(new CompoundTag(fields)).writeTo(source, AnvilCompression.DEFLATE, 0);
        }
        try (var out = AnvilRegionFile.open(dir.resolve("bad"), 0, 0, true)) {
            fails(() -> generator.finishParked(ORIGIN, parked, out, 0), "not a fresh parked Void chunk");
            assert !out.hasChunk(ORIGIN);
        }
    }

    private static void park(VoidChunkGeneration generator, Path dir, ChunkPos pos) throws IOException {
        try (var region = AnvilRegionFile.open(dir, pos.regionX(), pos.regionZ(), true)) {
            generator.saveNew(pos, region, 0);
        }
    }

    private static LinkedHashMap<Path, String> hashes(Path dir) throws Exception {
        var out = new LinkedHashMap<Path, String>();
        try (var files = Files.list(dir)) {
            for (var path : files.sorted().toList()) out.put(path, digest(Files.readAllBytes(path)));
        }
        return out;
    }

    private static String digest(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    @FunctionalInterface
    private interface Attempt { void run() throws IOException; }

    private static void fails(Attempt work, String expected) throws IOException {
        try {
            work.run();
            throw new AssertionError("accepted invalid finish: " + expected);
        } catch (IOException actual) {
            assert actual.getMessage().startsWith(expected) : actual;
        }
    }
}
