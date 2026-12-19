package calcite.wire;

import calcite.world.BlockPos;
import calcite.world.ChunkPos;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PacketRegistry.Direction.SERVERBOUND;
import static calcite.wire.PlayPacketSupport.*;

/** Chunk-stream markers, distances, and client-side world presentation. */
public final class PlayWorldPackets {
    private static final int START = id(CLIENTBOUND,"chunk_batch_start"), END = id(CLIENTBOUND,"chunk_batch_finished");
    private static final int ACK = id(SERVERBOUND,"chunk_batch_received");
    private static final int CENTER = id(CLIENTBOUND,"set_chunk_cache_center"), RADIUS = id(CLIENTBOUND,"set_chunk_cache_radius");
    private static final int SIMULATION = id(CLIENTBOUND,"set_simulation_distance");
    private static final int BIOMES = id(CLIENTBOUND,"chunks_biomes");
    private static final int FORGET = id(CLIENTBOUND,"forget_level_chunk");
    private static final int TRANSIENT = id(CLIENTBOUND,"add_transient_block");
    private PlayWorldPackets() {}
    public record ChunkCenter(int x, int z) {}
    /** A temporary rendered block, not a change to the saved chunk. */
    public record TransientBlock(BlockPos position,int stateId) {
        public TransientBlock {
            Objects.requireNonNull(position);
            if(stateId<0)throw new IllegalArgumentException("negative transient block state ID");
        }
    }
    public record BiomeData(ChunkPos position, byte[] sections) {
        public BiomeData {
            Objects.requireNonNull(position);
            if(sections.length>MAX_PAYLOAD)throw new IllegalArgumentException("biome column exceeds packet budget");
            sections=sections.clone();
        }
        @Override public byte[] sections(){return sections.clone();}
        @Override public boolean equals(Object other){
            return other instanceof BiomeData data && position.equals(data.position) && Arrays.equals(sections,data.sections);
        }
        @Override public int hashCode(){return 31*position.hashCode()+Arrays.hashCode(sections);}
    }

    public static byte[] writeBiomes(List<BiomeData> chunks)throws ProtocolException{
        var w=new PacketWriter().varInt(BIOMES).varInt(chunks.size());
        for(var chunk:chunks){
            if((long)w.size()+Long.BYTES+chunk.sections.length>MAX_PAYLOAD)
                throw new ProtocolException("biome refresh exceeds packet budget");
            w.i64(chunk.position.pack()).byteArray(chunk.sections,MAX_PAYLOAD);
        }
        return finish(w);
    }

    public static List<BiomeData> readBiomes(byte[] body)throws ProtocolException{
        var r=expect(body,BIOMES);
        int n=count(r,MAX_PAYLOAD/9,9);
        var out=new ArrayList<BiomeData>(Math.min(n,256));
        for(int i=0;i<n;i++)out.add(new BiomeData(ChunkPos.unpack(r.i64()),r.byteArray(MAX_PAYLOAD)));
        r.finish();
        return List.copyOf(out);
    }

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
    public static byte[] writeForgetChunk(ChunkPos pos) {
        return new PacketWriter(9).varInt(FORGET).i64(pos.pack()).toByteArray();
    }
    public static ChunkPos readForgetChunk(byte[] body)throws ProtocolException {
        var r=expect(body,FORGET);
        var pos=ChunkPos.unpack(r.i64());
        r.finish();
        return pos;
    }
    public static byte[] writeTransientBlock(TransientBlock block) {
        return new PacketWriter(14).varInt(TRANSIENT).i64(block.position().pack()).varInt(block.stateId()).toByteArray();
    }
    public static TransientBlock readTransientBlock(byte[] body)throws ProtocolException {
        var r=expect(body,TRANSIENT);
        var pos=BlockPos.unpack(r.i64());
        int state=r.varInt();
        if(state<0)throw new ProtocolException("negative transient block state ID");
        r.finish();
        return new TransientBlock(pos,state);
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
