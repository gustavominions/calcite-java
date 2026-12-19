package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.LongArrayTag;
import calcite.wire.NbtCodec.StringTag;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

public final class VoidChunkGenerationTest {
    private record Fixture(ChunkPos pos, String sha) {}

    public static void main(String[] args) throws Exception {
        String facts = System.getenv("CALCITE_TEST_FEATURE_FACTS");
        String surface = System.getenv("CALCITE_TEST_SURFACE_ASSETS");
        if (facts == null || surface == null) {
            StandaloneSkip.missing("CALCITE_TEST_FEATURE_FACTS, CALCITE_TEST_SURFACE_ASSETS");
            return;
        }
        // sha256 of the original generator's parked_data/write_bytes; see tools/native/void_chunk.calx.
        var fixtures = List.of(
                at(0, 0, "373335e81097d39f6555da9aa624589c7288f15f3ef1788f59394d1ceb175748"),
                at(-1, 0, "74ecbc45c8203a0e370019e7585c65a55056ee039315d65415002eec903fd379"),
                at(0, -1, "6d4b967bda1b935186d29d5d7d8980bc76f346c1371073a752f563a300664140"),
                at(1, 0, "5c9d843abe918ae51421e1d2104ffb7fd9c59521525edfc1723b35190e83406b"),
                at(0, 1, "3584609881b9a1b44527a305b86b2724934b9d9442d54e94b4771d46e969faec"),
                at(-1, -1, "59f296d82ddb8b823fae816ba0b23787d4b7ae89da59fab336a9500858a6568d"),
                at(-1, 1, "257652ed3c150d74e28420d49f20c04a0020ac77168c6ecfdf7f8e9328d26dfd"),
                at(1, -1, "c0285b3349337cc974772240026782befa07594250972587ff1625ebd2a70ae3"),
                at(1, 1, "0976e85b649baf331a19c6ec65dec298b82b8699f8d66411e4f6548fdf908e43"),
                at(2, 0, "2051c846cbb401db0d1c78f6d982d5fecb3e7431b514119d2c24c4f9166fc5b7"),
                at(5, -6, "cda82bf9a27dec4f503c044cd557a3436bf9e7464dc6a70d9f42c0854aaa32fb"));
        var folder = Files.createTempDirectory("calcite-java-void");
        try {
            var materials = SurfaceAssets.open(Path.of(surface));
            verify(folder.resolve("one"), VoidChunkGeneration.open(Path.of(facts), materials, 548373029), fixtures);
            var reversed = new ArrayList<>(fixtures);
            Collections.reverse(reversed);
            verify(folder.resolve("two"), VoidChunkGeneration.open(Path.of(facts), materials, -9), reversed);
        } finally {
            try (var paths = Files.walk(folder)) {
                for (var path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
        System.out.println("Void chunk generation: 22 persisted chunks match pinned native NBT");
    }

    private static Fixture at(int x, int z, String sha) { return new Fixture(new ChunkPos(x, z), sha); }

    private static void verify(Path dir, VoidChunkGeneration generator, List<Fixture> fixtures) throws Exception {
        for (var fixture : fixtures) {
            var pos = fixture.pos;
            try (var file = AnvilRegionFile.open(dir, pos.regionX(), pos.regionZ(), true)) {
                generator.saveNew(pos, file, 1234);
                try {
                    generator.saveNew(pos, file, 5678);
                    throw new AssertionError("generation overwrote an existing chunk");
                } catch (IOException expected) {
                    assert expected.getMessage().startsWith("chunk already exists");
                }
            }
        }
        int platforms = 0;
        for (var fixture : fixtures) {
            var pos = fixture.pos;
            try (var file = AnvilRegionFile.openReadOnly(dir, pos.regionX(), pos.regionZ())) {
                assert file.timestamp(pos) == 1234;
                byte[] saved = file.read(pos).orElseThrow();
                assert HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(saved)).equals(fixture.sha)
                        : "wrong parked chunk bytes at " + pos;
                var document = ChunkNbtDocument.readFrom(file, pos).orElseThrow();
                assert document.status().orElseThrow().equals("minecraft:features");
                assert !document.tag().children().containsKey("isLightOn");
                assert document.sections().size() == 24;
                var registry = VanillaWorldRegistries.v26_4_1();
                var lowest = document.section(-4).orElseThrow();
                var blocks = lowest.palette(RuntimePalette.Kind.BLOCK_STATES, registry.blockStates()).orElseThrow();
                var biome = lowest.palette(RuntimePalette.Kind.BIOMES, registry.biomes()).orElseThrow();
                assert registry.biomes().encode(biome.get(0)).equals(new StringTag("minecraft:the_void"));
                for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                    int bx = pos.x() * 16 + x, bz = pos.z() * 16 + z;
                    String block = Math.max(Math.abs(8 - bx), Math.abs(8 - bz)) > 16 ? "air"
                            : bx == 8 && bz == 8 ? "cobblestone" : "stone";
                    assert registry.blockStates().encode(blocks.get(x, 3, z)).equals(new StringTag("minecraft:" + block));
                    if (!block.equals("air")) platforms++;
                }
                var heights = (calcite.wire.NbtCodec.CompoundTag)document.tag().children().get("Heightmaps");
                var finalHeight = new BitStorage(9, 256, ((LongArrayTag)heights.children().get("WORLD_SURFACE")).value());
                var terrainHeight = new BitStorage(9, 256, ((LongArrayTag)heights.children().get("WORLD_SURFACE_WG")).value());
                int center = (8 << 4) | 8;
                assert terrainHeight.get(center) == 0;
                if (pos.equals(new ChunkPos(0, 0))) assert finalHeight.get(center) == 4;
            }
        }
        assert platforms == 33 * 33;
        var savedFeed = SavedChunkFeed.vanilla(dir, new SavedChunkFeed.Dimension(-64, 24, true),
                (chunk, tag) -> Optional.empty());
        try {
            savedFeed.read(new ChunkPos(0, 0));
            throw new AssertionError("a parked chunk must not be streamed as a full chunk");
        } catch (IOException expected) {
            assert expected.getMessage().equals("chunk is not full");
        }
    }
}
