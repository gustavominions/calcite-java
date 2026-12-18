package calcite.wire;

import static calcite.wire.PacketRegistry.Direction.SERVERBOUND;
import static calcite.wire.PlayPacketSupport.expect;
import static calcite.wire.PlayPacketSupport.id;

/** Pinned protocol 779 ServerboundUseItemOn: complete packet bodies, including the packet ID. */
public final class PlayBlockUsePackets {
    public static final int USE_ITEM_ON_PACKET_ID = id(SERVERBOUND, "use_item_on");

    private PlayBlockUsePackets() {}

    /** Signed VarInts and float cursor bits are retained for the authoritative owner's validation. */
    public record UseItemOn(int hand, long packedPosition, int direction, float x, float y, float z,
                            boolean inside, boolean border, int sequence) {}

    public static UseItemOn read(byte[] body) throws ProtocolException {
        var r = expect(body, USE_ITEM_ON_PACKET_ID);
        var packet = new UseItemOn(r.varInt(), r.i64(), r.varInt(), r.f32(), r.f32(), r.f32(), r.bool(), r.bool(), r.varInt());
        r.finish();
        return packet;
    }

    public static byte[] write(UseItemOn packet) {
        return new PacketWriter(29).varInt(USE_ITEM_ON_PACKET_ID).varInt(packet.hand()).i64(packet.packedPosition())
                .varInt(packet.direction()).f32(packet.x()).f32(packet.y()).f32(packet.z()).bool(packet.inside())
                .bool(packet.border()).varInt(packet.sequence()).toByteArray();
    }
}
