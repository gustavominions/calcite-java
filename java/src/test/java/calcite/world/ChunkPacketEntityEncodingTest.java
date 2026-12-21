package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PacketRegistry;
import calcite.wire.PacketWriter;
import calcite.wire.ProtocolException;
import calcite.wire.TcpFrameCodec;
import java.io.IOException;
import java.io.UTFDataFormatException;
import java.util.*;

/** Independent old stream writer comparison; the tag codec is deliberately not changed. */
public final class ChunkPacketEntityEncodingTest {
    private static final ChunkPos POS = new ChunkPos(Integer.MIN_VALUE, Integer.MAX_VALUE);
    private static final byte[] SECTIONS = {0, 1, 2};
    private static final byte[] MASK = {1};
    private static final List<byte[]> LAYERS = List.of(new byte[2048]);
    private static final ChunkPacket.Light LIGHT =
            new ChunkPacket.Light(MASK, MASK, new byte[0], new byte[0], LAYERS, LAYERS);

    public static void main(String[] args) throws Exception {
        var fields = new LinkedHashMap<String,Tag>();
        fields.put("chave\0é\uD83D\uDE80", new StringTag("値\0\uD83C\uDF10"));
        fields.put("raw float", new FloatTag(Float.intBitsToFloat(0x7fa10123)));
        var entities = List.of(entity(null), entity(new CompoundTag(fields)),
                entity(new ListTag(8,List.of(new StringTag("ação")))));
        byte[] reference = legacy(entities), actual = packet(entities).encode();
        check(Arrays.equals(reference, actual), "network bytes with non-ASCII keys, NUL and surrogate pairs differ");
        check(Arrays.equals(reference, ChunkPacket.decode(actual).encode()), "valid modified UTF is not lossless");
        var corrupted = actual.clone();
        var utfSequence = new byte[]{(byte)0xc3, (byte)0xa9}; // unique first non-ASCII key byte pair
        int where = indexOf(corrupted, utfSequence);
        check(where >= 0, "absent modified UTF byte pair");
        corrupted[where+1] = 0;
        try {
            ChunkPacket.decode(corrupted);
            throw new AssertionError("invalid modified UTF decoded");
        } catch (UTFDataFormatException expected) { /* same reader */ }

        expect(List.of(entity(new StringTag("é".repeat(32_768)))), UTFDataFormatException.class, null);
        expect(List.of(entity(new CompoundTag(Map.of("é".repeat(32_768), new IntTag(1))))), UTFDataFormatException.class, null);
        Tag deep = new IntTag(1);
        for (int i=0;i<130;i++) deep = new CompoundTag(Map.of("payload",deep));
        expect(List.of(entity(deep)), ProtocolException.class, "NBT depth budget exceeded");
        expect(List.of(entity(new ByteArrayTag(new byte[2_097_152]))), ProtocolException.class, "block entity NBT exceeds packet quota");
        var large = entity(new ByteArrayTag(new byte[1_730_000]));
        expect(Collections.nCopies(5,large), ProtocolException.class, "oversized chunk packet");
        System.out.println("ChunkPacketEntityEncodingTest: exact legacy bytes including UTF, NBT and aggregate quotas");
    }

    private static int indexOf(byte[] data, byte[] pair) {
        for (int i=0;i+1<data.length;i++) if (data[i]==pair[0] && data[i+1]==pair[1]) return i;
        return -1;
    }

    private static ChunkPacket.BlockEntity entity(Tag data) {
        return new ChunkPacket.BlockEntity(255,Short.MIN_VALUE,-1,data);
    }

    private static ChunkPacket packet(List<ChunkPacket.BlockEntity> entities) {
        return new ChunkPacket(POS,List.of(),SECTIONS,entities,LIGHT);
    }

    private static byte[] legacy(List<ChunkPacket.BlockEntity> entities) throws IOException {
        int id=PacketRegistry.id(MinecraftProtocol.State.PLAY, PacketRegistry.Direction.CLIENTBOUND, "level_chunk_with_light");
        var out=new PacketWriter(SECTIONS.length+256).varInt(id).i32(POS.x()).i32(POS.z());
        out.varInt(0).byteArray(SECTIONS,2_097_152).varInt(entities.size());
        for (var entity : entities) {
            out.u8(entity.packedXz()).i16(entity.y()).varInt(entity.kind());
            if (entity.data()==null) out.u8(0);
            else {
                byte[] nbt=NbtCodec.writeNetwork(entity.data());
                if(nbt.length>2_097_152) throw new ProtocolException("block entity NBT exceeds packet quota");
                out.raw(nbt);
            }
            if(out.size()>TcpFrameCodec.MAX_INFLATED_BYTES) throw new ProtocolException("oversized chunk packet");
        }
        LIGHT.write(out);
        if(out.size()>TcpFrameCodec.MAX_INFLATED_BYTES) throw new ProtocolException("oversized chunk packet");
        return out.toByteArray();
    }

    private static IOException failure(List<ChunkPacket.BlockEntity> entities, boolean old) throws IOException {
        try {
            if(old) legacy(entities); else packet(entities).encode();
            throw new AssertionError("invalid packet encoded");
        } catch (IOException expected) {
            return expected;
        }
    }

    private static void expect(List<ChunkPacket.BlockEntity> entities, Class<? extends IOException> type, String message)
            throws IOException {
        IOException prior=failure(entities,true), next=failure(entities,false);
        check(prior.getClass()==type && next.getClass()==type, "wrong rejection type: "+next.getClass());
        check(Objects.equals(prior.getMessage(),next.getMessage()), "rejection differs from legacy");
        check(message==null||message.equals(next.getMessage()), "unexpected rejection: "+next.getMessage());
    }

    private static void check(boolean pass,String reason) {
        if(!pass) throw new AssertionError(reason);
    }
}
