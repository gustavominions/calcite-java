package calcite.world;

import calcite.wire.NbtCodec.StringTag;
import calcite.wire.PacketWriter;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

public final class GeneratedLightHandoffTest {
    private static final ChunkPos CENTER = new ChunkPos(-2, 3);
    private static final int[][] SAMPLES = {
            {-17,-1,54}, {-16,-1,54}, {-18,-1,54}, {-33,-3,55}, {-17,0,54},
            {-18,1,55}, {-22,-1,54}, {-32,-16,55}, {-32,-17,55}, {-24,15,55}
    };

    public static void main(String[] args) throws Exception {
        var columns = fixture();
        compare(columns, false,
                "2a86a75b958fbc4c195f31e1f240f8f18aab2fcd8bffeac77536205a14b43f81",
                "fb3dcc7041458d0fa97cdd8537b6d10f01c0dda8a9dfa18c6a54d3c8de6fc8fd");
        compare(columns, true,
                "e87f1ad4ef80306e70d97eec3da968e691fd910a7fa942370081e26d9d6f3ae2",
                "2461f3765063c1090de9b02ca96f853eb8a8b57bf598bb45e9b0b5e82664f9f8");
        var corner = new ChunkPos(-3, 2);
        columns.remove(corner);
        reject(columns);
        columns.put(new ChunkPos(-3, 1), columns.get(CENTER));
        reject(columns);
        columns.remove(new ChunkPos(-3, 1));
        columns.put(corner, new WorldChunk(0, 2, ChunkProperties.vanilla26_4_1()));
        reject(columns);
        System.out.println("Fresh lighting: native initialize barrier and separate center propagation, with and without sky");
    }

    private static Map<ChunkPos, WorldChunk> fixture() {
        var world = new HashMap<ChunkPos, WorldChunk>();
        var shape = new NoiseTerrain.Level(-16, 32);
        var properties = ChunkProperties.vanilla26_4_1();
        var plains = new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES, properties.biomeCount(), properties.plainsBiome());
        int[] height = new int[256];
        Arrays.fill(height, shape.minY());
        var flat = new NoiseTerrain.Chunk(shape, new int[8192], height, height, List.of(List.of(), List.of()));
        for (int x = -3; x <= -1; x++) for (int z = 2; z <= 4; z++) {
            var neighbors = new HashMap<ChunkPos, List<RuntimePalette>>();
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++)
                neighbors.put(new ChunkPos(x + dx, z + dz), List.of(plains, plains));
            var pos = new ChunkPos(x, z);
            world.put(pos, TerrainHandoff.assemble(pos, flat, 42, neighbors).column());
        }

        // Model the final blocks after a feature writes across column boundaries.
        fill(world, -33,-16,55,-33,-12,55, "stone");
        fill(world, -32,-16,55,-32,-16,55, "water");
        fill(world, -24,0,52,-17,0,59, "stone");
        fill(world, -18,0,55,-18,0,55, "air");
        fill(world, -17,-1,54,-17,-1,54, "glowstone");
        fill(world, -18,-1,54,-18,-1,54, "water");
        fill(world, -16,0,52,-16,2,55, "stone");
        fill(world, -33,-3,55,-33,-3,55, "glowstone");
        return world;
    }

    private static void compare(Map<ChunkPos, WorldChunk> columns, boolean sky, String init, String lit) throws Exception {
        var light = WorldLighting.initializeFreshNeighborhood(CENTER, columns, sky);
        // Native light probe: sources, sections in X/Z order, run, enable false and retain false.
        hash(init, observe(light));
        light.propagateChunk(CENTER);
        var run = light.runLightUpdates();
        var bytes = new ByteArrayOutputStream();
        new DataOutputStream(bytes).writeInt(run.drainedEntries());
        bytes.writeBytes(observe(light));
        // Only this later drain can propagate the center's sources across its borders.
        hash(lit, bytes.toByteArray());
    }

    private static byte[] observe(WorldLighting light) throws Exception {
        var bytes = new ByteArrayOutputStream();
        var data = new DataOutputStream(bytes);
        data.writeBoolean(light.hasLightWork());
        for (int x = -3; x <= -1; x++) for (int z = 2; z <= 4; z++)
            data.writeBoolean(light.lightEnabled(new ChunkPos(x, z)));
        for (var sky : new boolean[]{false,true}) for (var p : SAMPLES)
            data.writeByte(light.lightValue(sky, new BlockPos(p[0], p[1], p[2])));
        for (int x : new int[]{-2,-1,-3}) {
            var sent = new PacketWriter();
            light.lightData(new ChunkPos(x, 3)).write(sent);
            data.writeInt(sent.size());
            data.write(sent.toByteArray());
        }
        return bytes.toByteArray();
    }

    private static void fill(Map<ChunkPos, WorldChunk> columns, int x0, int y0, int z0, int x1, int y1, int z1, String id) {
        int state = VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:" + id));
        for (int y = y0; y <= y1; y++) for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++)
            columns.get(new ChunkPos(x >> 4, z >> 4)).setBlock(x & 15, y, z & 15, state);
    }

    private static void hash(String expected, byte[] bytes) throws Exception {
        String actual = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        if (!actual.equals(expected)) throw new AssertionError(actual + " != " + expected);
    }

    private static void reject(Map<ChunkPos, WorldChunk> columns) {
        try { WorldLighting.initializeFreshNeighborhood(CENTER, columns, true); }
        catch (IllegalArgumentException valid) { return; }
        throw new AssertionError("invalid features neighborhood entered the light owner");
    }
}
