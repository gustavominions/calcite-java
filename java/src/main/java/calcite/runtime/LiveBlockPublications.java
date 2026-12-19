package calcite.runtime;

import calcite.wire.PlayBlockActionPackets;
import calcite.world.ChunkPacket;
import calcite.world.ChunkPos;
import calcite.world.LiveChunkEditor;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/** Coalesces persisted block and light changes until the cohort's next publication phase. */
public final class LiveBlockPublications {
    private record BlockKey(String dimension, long position) {}
    private record ColumnKey(String dimension, ChunkPos position) {}
    record Packet(String dimension, ChunkPos column, byte[] body) {}
    private final LinkedHashMap<BlockKey, PlayBlockActionPackets.Update> blocks = new LinkedHashMap<>();
    private final LinkedHashMap<ColumnKey, ChunkPacket.Light> lights = new LinkedHashMap<>();
    private Thread owner;

    /** Install this sink in the dimension's LiveSimulationHooks factory. */
    public Consumer<LiveChunkEditor.Edit> sink(String dimension) {
        Objects.requireNonNull(dimension);
        return edit -> publish(dimension, edit);
    }

    private void publish(String dimension, LiveChunkEditor.Edit edit) {
        checkOwner();
        var block = edit.block();
        blocks.put(new BlockKey(dimension, block.packedPosition()), block);
        for (var change : edit.changes())
            lights.put(new ColumnKey(dimension, change.position()), change.packet().light());
    }

    List<Packet> drain() throws IOException {
        checkOwner();
        var result = new ArrayList<Packet>(blocks.size() + lights.size());
        for (var entry : blocks.entrySet()) {
            var update = entry.getValue();
            var pos = calcite.world.BlockPos.unpack(update.packedPosition());
            result.add(new Packet(entry.getKey().dimension(), pos.chunk(), PlayBlockActionPackets.writeResponse(update)));
        }
        for (var entry : lights.entrySet()) {
            var key = entry.getKey();
            result.add(new Packet(key.dimension(), key.position(), new ChunkPacket.LightUpdate(key.position(), entry.getValue()).encode()));
        }
        blocks.clear();
        lights.clear();
        return List.copyOf(result);
    }

    private void checkOwner() {
        if (owner == null) owner = Thread.currentThread();
        if (owner != Thread.currentThread()) throw new IllegalStateException("block publications belong to the world owner");
    }
}
