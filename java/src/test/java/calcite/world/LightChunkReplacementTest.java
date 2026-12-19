package calcite.world;

import calcite.wire.PacketWriter;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;

public final class LightChunkReplacementTest {
    private static final ChunkPos CENTER = new ChunkPos(0, 0), NEIGHBOR = new ChunkPos(1, 0);
    private static final BlockPos OLD = new BlockPos(15, -10, 8), NEW = new BlockPos(15, 4, 10);
    private static final BlockPos SOLID = new BlockPos(3, -2, 3);
    private static final int STONE = 1, DIRT = 10, GLOWSTONE = 9099;

    public static void main(String[] args) throws Exception {
        var chunks = new HashMap<ChunkPos, WorldChunk>();
        var sources = new HashMap<ChunkPos, SkyLightSources>();
        var states = LightStates.vanilla26_4_1();
        var light = new WorldLighting(-16, 2, true, states, chunks::get, sources::get);
        var previous = body();
        put(previous, OLD, GLOWSTONE);
        put(previous, SOLID, STONE);
        var neighbor = body();
        put(neighbor, new BlockPos(16, 4, 8), STONE);
        chunks.put(CENTER, previous);
        chunks.put(NEIGHBOR, neighbor);
        chunks.forEach((position, chunk) -> {
            var sky = new SkyLightSources(chunk, states);
            sky.fillFrom();
            sources.put(position, sky);
            light.initializeChunkSections(position);
        });
        light.runLightUpdates();
        light.propagateChunk(CENTER);
        light.propagateChunk(NEIGHBOR);
        light.runLightUpdates();
        hash(light, null, "01cca689bdab99ac9bde34d63ff47bf451c2f95ce95b315cf93b0c7b5ab9d285");

        var replacement = body();
        put(replacement, SOLID, DIRT);
        put(replacement, NEW, GLOWSTONE);
        chunks.put(CENTER, replacement);
        try {
            light.replaceChunkSections(CENTER, previous, List.of(0, 0));
            throw new AssertionError("duplicate replacement section accepted");
        } catch (IllegalArgumentException expected) { }
        require(!light.hasLightWork(), "invalid replacement did not change light");
        require(light.replaceChunkSections(CENTER, previous, List.of(0, 1)) == 3,
                "one section, two light-changing blocks; same-light dirt is not checked");
        require(light.lightValue(false, OLD) == 15 && light.lightValue(false, NEW) == 0,
                "visible light unchanged before the drain");
        var run = light.runLightUpdates();
        hash(light, run, "a543b0eb40428b664d9d7d598cf0ffec4b5e095ce277bd88498fcc6ca9a27dcf");
        require(sources.get(CENTER).lowestSourceY(15, 8) == SkyLightSources.OPEN_BELOW_WORLD,
                "removed block opened the old sky column");
        require(sources.get(CENTER).lowestSourceY(15, 10) == 5, "new block closes its sky column");

        var unchanged = body();
        put(unchanged, SOLID, DIRT);
        put(unchanged, NEW, GLOWSTONE);
        chunks.put(CENTER, unchanged);
        require(light.replaceChunkSections(CENTER, replacement, List.of(0, 1)) == 0 && !light.hasLightWork(),
                "an equal replacement is inert");
        require(light.editBlock(NEW, 0) == GLOWSTONE, "normal edit reads the rebound body");
        light.runLightUpdates();
        require(sources.get(CENTER).lowestSourceY(15, 10) == SkyLightSources.OPEN_BELOW_WORLD
                && light.lightValue(false, NEW) == 0, "later source edits still work");
        System.out.println("light replacement: exact native packet bytes and unchanged-section silence");
    }

    private static WorldChunk body() { return new WorldChunk(-16, 2, ChunkProperties.vanilla26_4_1()); }

    private static void put(WorldChunk chunk, BlockPos position, int state) {
        chunk.setBlock(position.x() & 15, position.y(), position.z() & 15, state);
    }

    private static void hash(WorldLighting light, WorldLighting.Run run, String expected) throws Exception {
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        if (run != null) out.writeInt(run.drainedEntries());
        out.writeBoolean(light.hasLightWork());
        out.writeBoolean(light.lightEnabled(CENTER));
        out.writeBoolean(light.lightEnabled(NEIGHBOR));
        for (boolean sky : new boolean[]{false, true})
            for (var at : List.of(OLD, new BlockPos(16, -10, 8), NEW, new BlockPos(16, 4, 10), SOLID))
                out.writeByte(light.lightValue(sky, at));
        for (var at : List.of(CENTER, NEIGHBOR)) {
            var writer = new PacketWriter();
            light.lightData(at).write(writer);
            out.writeInt(writer.size());
            out.write(writer.toByteArray());
        }
        var actual = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()));
        require(actual.equals(expected), "native light replacement: " + actual + " != " + expected);
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
