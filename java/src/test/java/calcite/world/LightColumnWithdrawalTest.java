package calcite.world;

import calcite.wire.PacketWriter;
import calcite.world.LightSectionTopology.Section;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

public final class LightColumnWithdrawalTest {
    private static final ChunkPos GONE = new ChunkPos(0, 0), STAY = new ChunkPos(1, 0);
    private static final Section QUEUED = new Section(0, 2, 0), REMOVED = new Section(0, -2, 0);
    private static final Section SHARED = new Section(0, -1, 0);
    private static final BlockPos EMITTER = new BlockPos(15, -18, 8);
    private static final int MIN_Y = -32, SECTIONS = 4;

    public static void main(String[] args) throws Exception {
        var chunks = new HashMap<ChunkPos, WorldChunk>();
        var sources = new HashMap<ChunkPos, SkyLightSources>();
        var states = LightStates.vanilla26_4_1();
        var light = new WorldLighting(MIN_Y, SECTIONS, true, states, chunks::get, sources::get);
        add(chunks, sources, GONE, states, EMITTER, 9099);
        add(chunks, sources, STAY, states, new BlockPos(16, 4, 8), 1);
        light.initializeChunkSections(GONE);
        light.initializeChunkSections(STAY);
        light.runLightUpdates();
        light.propagateChunk(GONE);
        light.propagateChunk(STAY);
        light.runLightUpdates();
        light.retainData(GONE, true);
        light.queueSectionData(false, QUEUED, new NibbleLayer(9));
        light.queueSectionData(true, QUEUED, new NibbleLayer(7));

        // Pinned Calx rig digest: the light service's went sequence is composed from the
        // same primitive controls. No block accesses are made during its withdrawal drain.
        hash(light, null, "498086a0d3b30b9a42607cec4e3ed705bee2c6a3749bb7fc92a8393dbb984bed");
        refuses(light);
        chunks.remove(GONE);
        refuses(light);
        sources.remove(GONE);
        light.forgetChunk(GONE);
        require(!light.lightEnabled(GONE) && light.lightEnabled(STAY), "unloads only the requested column");
        require(light.dataForPacket(false, QUEUED).isEmpty() && light.dataForPacket(true, QUEUED).isEmpty(),
                "pending layers cancelled before publication");
        var run = light.runLightUpdates();
        require(run.block().removed().contains(REMOVED) && run.sky().orElseThrow().removed().contains(REMOVED),
                "exclusive layers removed by drain");
        require(!run.block().removed().contains(SHARED) && light.dataForPacket(false, SHARED).isPresent(),
                "neighbor's shared layer is retained");
        hash(light, run, "4037326be7cc8c91faa4fa82f783dc17384e715d29eacb4b5e837cab0acf049f");
        light.forgetChunk(GONE);
        require(!light.hasLightWork(), "repeat withdrawal is inert");

        add(chunks, sources, GONE, states, EMITTER, 1);
        light.initializeChunkSections(GONE);
        light.runLightUpdates();
        light.propagateChunk(GONE);
        light.runLightUpdates();
        require(light.lightEnabled(GONE) && light.lightValue(false, EMITTER) == 0,
                "reloaded body does not inherit the departed emitter");
        System.out.println("light withdrawal: exact native packet hashes, shared layers and clean reattachment");
    }

    private static void add(Map<ChunkPos, WorldChunk> chunks, Map<ChunkPos, SkyLightSources> sources,
                            ChunkPos at, LightStates states, BlockPos sample, int block) {
        var column = new WorldChunk(MIN_Y, SECTIONS, ChunkProperties.vanilla26_4_1());
        column.setBlock(sample.x() & 15, sample.y(), sample.z() & 15, block);
        chunks.put(at, column);
        var sky = new SkyLightSources(column, states);
        sky.fillFrom();
        sources.put(at, sky);
    }

    private static void refuses(WorldLighting light) {
        try {
            light.forgetChunk(GONE);
            throw new AssertionError("withdrew light from a still owned column");
        } catch (IllegalStateException expected) { }
        require(light.lightEnabled(GONE) && light.dataForPacket(false, QUEUED).isPresent(), "refusal changes nothing");
    }

    private static void hash(WorldLighting light, WorldLighting.Run run, String expected) throws Exception {
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        if (run != null) out.writeInt(run.drainedEntries());
        out.writeBoolean(light.hasLightWork());
        out.writeBoolean(light.lightEnabled(GONE));
        out.writeBoolean(light.lightEnabled(STAY));
        for (boolean sky : new boolean[]{false, true})
            for (var p : List.of(EMITTER, new BlockPos(16, -18, 8), new BlockPos(16, 4, 8), new BlockPos(15, -1, 8)))
                out.writeByte(light.lightValue(sky, p));
        for (var pos : List.of(GONE, STAY)) {
            var writer = new PacketWriter();
            light.lightData(pos).write(writer);
            out.writeInt(writer.size());
            out.write(writer.toByteArray());
        }
        var actual = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()));
        require(actual.equals(expected), "native light snapshot: " + actual + " != " + expected);
    }

    private static void require(boolean condition, String reason) {
        if (!condition) throw new AssertionError(reason);
    }
}
