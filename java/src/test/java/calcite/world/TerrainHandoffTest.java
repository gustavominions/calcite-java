package calcite.world;

import calcite.wire.NbtCodec.StringTag;
import calcite.wire.PacketReader;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import static calcite.world.WorldChunk.Heightmap.*;

public final class TerrainHandoffTest {
    private static final long SEED = 42L;
    private static final String OVERWORLD = "minecraft:overworld";
    private static final VanillaWorldRegistries REGISTRIES = VanillaWorldRegistries.v26_4_1();

    public static void main(String[] args) throws Exception {
        var generator = new NoiseTerrain(OVERWORLD, SEED);
        checkBiomeBoundary(generator, new ChunkPos(0, 0), -64, "7f27802fd824742ecfc282626a01fa595972ebbb2a2085b027fb9f9ff4c9ecff");
        checkBiomeBoundary(generator, new ChunkPos(-1, 0), -48, "54fb6800712b2e81853d307d67ce3c5f68aecdc744769e6378b4d8071600d839");
        checkMixedColumn(generator);
        checkVerticalBoundsAndWidePalette();
        System.out.println("Terrain handoff: native block-biome boundaries, owner palettes, six heightmaps and fluid offsets passed");
    }

    private static void checkBiomeBoundary(NoiseTerrain generator, ChunkPos pos, int y, String expected) throws Exception {
        var shape = new NoiseTerrain.Level(y, 16);
        var checkerboard = Map.of("type", "minecraft:checkerboard", "scale", 0L,
                "biomes", List.of("minecraft:plains", "minecraft:forest", "minecraft:desert"));
        var neighbors = neighborhood(pos, shape, checkerboard);
        var terrain = generator.chunk(pos.x(), pos.z(), shape);
        var stage = TerrainHandoff.assemble(pos, terrain, SEED, neighbors);
        var ordinary = stage.column();
        var markerByBiome = Map.of(biome("plains"), state("granite"), biome("forest"), state("andesite"),
                biome("desert"), state("diorite"));
        var cells = ByteBuffer.allocate(4096 * 4);
        for (int dy = 0; dy < 16; dy++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++)
            cells.putInt(markerByBiome.get(ordinary.biome(x, y + dy, z)));
        // Native surface applies these same marker states by biome to an otherwise solid section.
        hash(expected, cells.array());
        int firstQuart = neighbors.get(pos).getFirst().get(0);
        var packetBiomes = new PacketReader(ordinary.writeBiomeSections());
        if (packetBiomes.u8() != 2 || packetBiomes.varInt() != 3 || packetBiomes.varInt() != ordinary.biome(0, y, 0))
            throw new AssertionError("mixed block biomes did not relist in block order");
        neighbors.get(pos).getFirst().set(0, biome("ocean"));
        var saved = RuntimePalette.unpack(RuntimePalette.Kind.NOISE_BIOMES, REGISTRIES.biomes().size(), stage.noiseBiomes().getFirst());
        if (saved.get(0) != firstQuart) throw new AssertionError("owner reused a mutable input palette");
        neighbors.remove(new ChunkPos(pos.x() + 1, pos.z() + 1));
        reject(() -> TerrainHandoff.assemble(pos, terrain, SEED, neighbors));
    }

    private static void checkMixedColumn(NoiseTerrain generator) throws Exception {
        var pos = new ChunkPos(-2, 3);
        var shape = new NoiseTerrain.Level(-16, 32);
        var source = Map.of("type", "minecraft:fixed", "biome", "minecraft:plains");
        var stage = TerrainHandoff.assemble(pos, generator.chunk(pos.x(), pos.z(), shape), SEED,
                neighborhood(pos, shape, source));
        var ordinary = stage.column();
        if (!stage.position().equals(pos) || ordinary.minY() != -16 || ordinary.sectionCount() != 2)
            throw new AssertionError("owner position or bounds changed");
        var bytes = ByteBuffer.allocate((32 * 256 + 512 + 2 + 72) * 4);
        for (int y = -16; y < 16; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++)
            bytes.putInt(ordinary.block(x, y, z));
        for (var kind : List.of(OCEAN_FLOOR_WG, WORLD_SURFACE_WG))
            for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) bytes.putInt(ordinary.height(kind, x, z));
        for (var section : stage.postProcessing()) {
            bytes.putInt(section.size());
            for (int v : section) bytes.putInt(v);
        }
        if (bytes.hasRemaining()) throw new AssertionError("missing fluid offsets");
        // Expanded native terrain cells, generated heightmaps and the actual ordered fluid list.
        hash("43ed90aeb41bc17ddab6f138b02da5c3322bc191484d6a3d0f30a6ba9cb9d967", bytes.array());

        var live = ByteBuffer.allocate(848);
        for (var kind : List.of(WORLD_SURFACE, OCEAN_FLOOR, MOTION_BLOCKING, MOTION_BLOCKING_NO_LEAVES)) {
            long[] words = ordinary.heightWords(kind);
            live.putInt(words.length);
            for (long word : words) live.putLong(word);
        }
        // Native chunk probe also primes the four final maps from these exact terrain states.
        hash("3bac208719bca610246c635d359a665309c8bc530528982e90bb28617256a87d", live.array());

        byte[] sections = ordinary.writeSections();
        if (!HexFormat.of().formatHex(Arrays.copyOf(sections, 8)).equals("100000000001002a"))
            throw new AssertionError("uniform stone section was not installed as a zero-bit palette");
        byte[] mixed = Arrays.copyOfRange(sections, 8, sections.length);
        var t = ordinary.counts(1);
        var witness = ByteBuffer.allocate(20 + mixed.length).putInt(t.nonEmpty()).putInt(t.ticking())
                .putInt(t.fluid()).putInt(t.tickingFluid()).putInt(mixed.length).put(mixed);
        // Actual native generator.to_chunk_view, not the historical air-seeded
        // chunk mutation probe. NativeStockGeneratedSectionsTest emits this same cut.
        hash("ea363996122e1ce77fdc48b3093a9c6e66c8aea570eb70229100ef3bf1ae1af2", witness.array());
    }

    private static void checkVerticalBoundsAndWidePalette() throws Exception {
        var pos = new ChunkPos(2, -1);
        var shape = new NoiseTerrain.Level(-16, 32);
        var neighbors = new HashMap<ChunkPos, List<RuntimePalette>>();
        int[] quartLayers = {biome("plains"), biome("forest"), biome("desert"), biome("ocean")};
        for (int z = -1; z <= 1; z++) for (int x = -1; x <= 1; x++) {
            var sections = new RuntimePalette[2];
            for (int i = 0; i < 2; i++) {
                sections[i] = new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES, REGISTRIES.biomes().size(), quartLayers[0]);
                for (int qy = 1; qy < 4; qy++) for (int qz = 0; qz < 4; qz++) for (int qx = 0; qx < 4; qx++)
                    sections[i].set(qx, qy, qz, quartLayers[qy]);
            }
            neighbors.put(new ChunkPos(pos.x() + x, pos.z() + z), List.of(sections));
        }
        int[] states = new int[8192], heights = new int[256];
        for (int i = 0; i < 4096; i++) states[i] = i % 17 + 1;
        var terrain = new NoiseTerrain.Chunk(shape, states, heights, heights, List.of(List.of(), List.of()));
        var ordinary = TerrainHandoff.assemble(pos, terrain, SEED, neighbors).column();
        var zoom = BiomeZoom.forSeed(SEED);
        int clippedLow = 0, clippedHigh = 0;
        for (int y = -16; y < 16; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
            int selectedY = zoom.corner((pos.x() << 4) + x, y, (pos.z() << 4) + z).y();
            if (selectedY < -4) clippedLow++;
            if (selectedY > 3) clippedHigh++;
            int layer = Math.clamp(selectedY + 4, 0, 7) % 4;
            if (ordinary.biome(x, y, z) != quartLayers[layer])
                throw new AssertionError("quart lookup did not clamp at the world boundary");
        }
        if (clippedLow == 0 || clippedHigh == 0) throw new AssertionError("fixture did not reach both vertical caps");
        var sectionBytes = new PacketReader(ordinary.writeSections());
        sectionBytes.i32();
        if (sectionBytes.u8() != 5 || sectionBytes.varInt() != 17)
            throw new AssertionError("native narrow generated wide palette must not invent an unused air entry");
        for (int i = 1; i <= 17; i++) if (sectionBytes.varInt() != i)
            throw new AssertionError("wide generated palette lost first-seen order");
    }

    private static Map<ChunkPos, List<RuntimePalette>> neighborhood(ChunkPos pos, NoiseTerrain.Level shape, Object source) {
        var resolver = ClimateBiomeSource.read(source).resolver(new ClimateRouter(OVERWORLD, SEED));
        var chunks = new HashMap<ChunkPos, List<RuntimePalette>>();
        for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
            var neighbor = new ChunkPos(pos.x() + dx, pos.z() + dz);
            chunks.put(neighbor, resolver.quartPalettes(neighbor, shape.minY(), shape.height()));
        }
        return chunks;
    }

    private static int biome(String id) { return REGISTRIES.biomes().decode(new StringTag("minecraft:" + id)); }
    private static int state(String id) { return REGISTRIES.blockStates().decode(new StringTag("minecraft:" + id)); }

    private static void hash(String expected, byte[] bytes) throws Exception {
        String actual = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        if (!actual.equals(expected)) throw new AssertionError(actual + " != " + expected);
    }

    private static void reject(Runnable test) {
        try { test.run(); throw new AssertionError("accepted an incomplete terrain neighborhood"); }
        catch (IllegalArgumentException expected) {}
    }
}
