package calcite.wire;

import java.util.Objects;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PacketRegistry.Direction.SERVERBOUND;
import static calcite.wire.PlayPacketSupport.MAX_STRING;
import static calcite.wire.PlayPacketSupport.expect;
import static calcite.wire.PlayPacketSupport.id;

/** Pinned Play item use request and cooldown presentation. */
public final class PlayItemUsePackets {
    public static final int ID = id(SERVERBOUND, "use_item");
    private static final int COOLDOWN=id(CLIENTBOUND,"cooldown");
    private PlayItemUsePackets() {}
    public record Use(int hand, int sequence, float yaw, float pitch) {}
    /** A group update; zero duration clears the client timer. */
    public record Cooldown(String group,int ticks) {
        public Cooldown { Objects.requireNonNull(group); }
    }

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

    public static byte[] writeCooldown(String group,int ticks)throws ProtocolException {
        return new PacketWriter().varInt(COOLDOWN)
                .string(ConfigurationPackets.id(group),MAX_STRING).varInt(ticks).toByteArray();
    }

    public static Cooldown readCooldown(byte[] body)throws ProtocolException {
        var r=expect(body,COOLDOWN);
        var cooldown=new Cooldown(ConfigurationPackets.id(r.string(MAX_STRING)),r.varInt());
        r.finish();
        return cooldown;
    }
}
