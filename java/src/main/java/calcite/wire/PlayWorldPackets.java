package calcite.wire;

import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PacketRegistry.Direction.SERVERBOUND;
import static calcite.wire.PlayPacketSupport.*;

/** Chunk-stream markers and distances independent from the chunk payload codec. */
public final class PlayWorldPackets {
    private static final int START = id(CLIENTBOUND,"chunk_batch_start"), END = id(CLIENTBOUND,"chunk_batch_finished");
    private static final int ACK = id(SERVERBOUND,"chunk_batch_received");
    private static final int CENTER = id(CLIENTBOUND,"set_chunk_cache_center"), RADIUS = id(CLIENTBOUND,"set_chunk_cache_radius");
    private static final int SIMULATION = id(CLIENTBOUND,"set_simulation_distance");
    private PlayWorldPackets() {}
    public record ChunkCenter(int x, int z) {}

    public static byte[] writeBatchStart() { return new PacketWriter(2).varInt(START).toByteArray(); }
    public static void readBatchStart(byte[] p) throws ProtocolException { expect(p,START).finish(); }
    public static byte[] writeBatchFinish(int size) { return number(END,size); }
    public static int readBatchFinish(byte[] p) throws ProtocolException { return number(p,END); }
    public static byte[] writeBatchAcknowledged(float desiredPerTick) {
        return new PacketWriter(6).varInt(ACK).f32(desiredPerTick).toByteArray();
    }
    public static float readBatchAcknowledged(byte[] p) throws ProtocolException {
        var r = expect(p,ACK); float v = r.f32(); r.finish(); return v;
    }
    public static byte[] writeChunkCenter(ChunkCenter pos) {
        return new PacketWriter(12).varInt(CENTER).varInt(pos.x()).varInt(pos.z()).toByteArray();
    }
    public static ChunkCenter readChunkCenter(byte[] p) throws ProtocolException {
        var r = expect(p,CENTER); var v = new ChunkCenter(r.varInt(),r.varInt()); r.finish(); return v;
    }
    public static byte[] writeChunkRadius(int radius) { return number(RADIUS,radius); }
    public static int readChunkRadius(byte[] p) throws ProtocolException { return number(p,RADIUS); }
    public static byte[] writeSimulationDistance(int radius) { return number(SIMULATION,radius); }
    public static int readSimulationDistance(byte[] p) throws ProtocolException { return number(p,SIMULATION); }
    private static int number(byte[] p, int id) throws ProtocolException {
        var r = expect(p,id); int v = r.varInt(); r.finish(); return v;
    }
    private static byte[] number(int id, int v) { return new PacketWriter(7).varInt(id).varInt(v).toByteArray(); }
}
