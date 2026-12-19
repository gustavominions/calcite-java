package calcite.world;

import calcite.wire.PacketWriter;
import calcite.world.LightSectionTopology.Section;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;

public final class LightArrivalBatchTest {
    private static final ChunkPos SAVED = new ChunkPos(0, 0), FRESH = new ChunkPos(-1, 0);

    public static void main(String[] args) throws Exception {
        var chunks = new HashMap<ChunkPos, WorldChunk>();
        var sources = new HashMap<ChunkPos, SkyLightSources>();
        var states = LightStates.vanilla26_4_1();
        var light = new WorldLighting(-16, 2, true, states, chunks::get, sources::get);
        for (var at : List.of(SAVED, FRESH)) {
            var chunk = new WorldChunk(-16, 2, ChunkProperties.vanilla26_4_1());
            chunk.setBlock(at.equals(SAVED) ? 0 : 15, -5, 8, at.equals(SAVED) ? 1 : 9099);
            chunks.put(at, chunk);
            var sky = new SkyLightSources(chunk, states);
            sky.fillFrom();
            sources.put(at, sky);
        }
        var borrow = new NibbleLayer(7);
        var saved = new WorldLighting.Arrival(SAVED, true, layers(null, borrow, null, new NibbleLayer(9)),
                layers(null, null, new NibbleLayer(5), null));
        var fresh = new WorldLighting.Arrival(FRESH, false, layers(null, new NibbleLayer(3), null, null),
                layers(null, null, null, null));
        borrow.fillWith(14);
        var arrivals = List.of(saved, fresh);
        try {
            light.initializeArrivals(arrivals, List.of(SAVED, SAVED));
            throw new AssertionError("overlapping order accepted");
        } catch (IllegalArgumentException expected) { }
        require(!light.hasLightWork() && !light.lightEnabled(SAVED)
                && light.dataForPacket(false, new Section(0, -1, 0)).isEmpty(), "invalid batch is inert");

        var first = light.initializeArrivals(arrivals, List.of(FRESH, SAVED));
        require(light.lightEnabled(SAVED) && !light.lightEnabled(FRESH), "only prelit column enabled");
        require(light.lightValue(false, new BlockPos(-1, -5, 8)) == 3,
                "fresh emitter not propagated during initialization");
        require(light.dataForPacket(false, new Section(0, 1, 0)).orElseThrow().get(0, 0, 0) == 9,
                "saved layer above current data stays queued");
        hash(light, List.of(first), "d2f4a01e21867b01c4b3b44e243aaaba1c54b15e0305a75924346438e1072056");
        var second = light.runLightUpdates();
        hash(light, List.of(first, second), "3142e1575b869381ca167b0086428054c19bc375979b2fec962045bc33358605");
        System.out.println("mixed saved light arrivals: exact Calx initialize and post-enable packet hashes");
    }

    private static List<NibbleLayer> layers(NibbleLayer ...values) { return Arrays.asList(values); }

    private static void hash(WorldLighting light, List<WorldLighting.Run> runs, String expected) throws Exception {
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        for (var run : runs) out.writeInt(run.drainedEntries());
        out.writeBoolean(light.hasLightWork());
        out.writeBoolean(light.lightEnabled(SAVED));
        out.writeBoolean(light.lightEnabled(FRESH));
        for (boolean sky : new boolean[]{false, true})
            for (var at : List.of(new BlockPos(0, -5, 8), new BlockPos(-1, -5, 8),
                    new BlockPos(0, 2, 8), new BlockPos(-1, 2, 8)))
                out.writeByte(light.lightValue(sky, at));
        for (var at : List.of(SAVED, FRESH)) {
            var writer = new PacketWriter();
            light.lightData(at).write(writer);
            out.writeInt(writer.size());
            out.write(writer.toByteArray());
        }
        var actual = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()));
        require(actual.equals(expected), "native arrival snapshot: " + actual + " != " + expected);
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
