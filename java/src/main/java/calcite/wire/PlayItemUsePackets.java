package calcite.wire;

import static calcite.wire.PacketRegistry.Direction.SERVERBOUND;
import static calcite.wire.PlayPacketSupport.expect;
import static calcite.wire.PlayPacketSupport.id;

/** Complete pinned Play use-item packet body. */
public final class PlayItemUsePackets {
    public static final int ID = id(SERVERBOUND, "use_item");
    private PlayItemUsePackets() {}
    public record Use(int hand, int sequence, float yaw, float pitch) {}

    public static Use read(byte[] body) throws ProtocolException {
        var r = expect(body, ID);
        var use = new Use(r.varInt(), r.varInt(), r.f32(), r.f32());
        r.finish();
        return use;
    }

    public static byte[] write(Use use) {
        return new PacketWriter(20).varInt(ID).varInt(use.hand()).varInt(use.sequence())
                .f32(use.yaw()).f32(use.pitch()).toByteArray();
    }
}
