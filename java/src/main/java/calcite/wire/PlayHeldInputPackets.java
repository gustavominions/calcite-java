package calcite.wire;

import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PacketRegistry.Direction.SERVERBOUND;
import static calcite.wire.PlayPacketSupport.expect;
import static calcite.wire.PlayPacketSupport.id;
import static calcite.wire.PlayPacketSupport.reader;

/** Protocol 779 carried slot, raw input, empty punch, and clientbound swing bodies. */
public final class PlayHeldInputPackets {
    public static final int CARRIED = id(SERVERBOUND, "set_carried_item");
    public static final int INPUT = id(SERVERBOUND, "player_input");
    public static final int PUNCH = id(SERVERBOUND, "punch");
    private static final int SWING = id(CLIENTBOUND, "swing_animation");

    private PlayHeldInputPackets() {}

    public sealed interface Inbound permits Carried, Input, Punch {}
    public record Carried(short slot) implements Inbound {}
    public record Input(int flags) implements Inbound {
        public Input {
            if (flags < 0 || flags > 255) throw new IllegalArgumentException("input flags are not an unsigned byte");
        }
    }
    public record Punch() implements Inbound {}
    public record SwingAnimation(int entity, int hand, int kind, int duration) {}

    public static Inbound read(byte[] body) throws ProtocolException {
        var r = reader(body);
        int pid = r.varInt();
        Inbound packet;
        if (pid == CARRIED) packet = new Carried(r.i16());
        else if (pid == INPUT) packet = new Input(r.u8());
        else if (pid == PUNCH) packet = new Punch();
        else throw new ProtocolException("Not a held-input packet: " + pid);
        r.finish();
        return packet;
    }

    public static byte[] write(Inbound packet) {
        var w = new PacketWriter(4);
        switch (packet) {
            case Carried p -> w.varInt(CARRIED).i16(p.slot());
            case Input p -> w.varInt(INPUT).u8(p.flags());
            case Punch p -> w.varInt(PUNCH);
        }
        return w.toByteArray();
    }

    public static SwingAnimation readSwing(byte[] body) throws ProtocolException {
        var r = expect(body, SWING);
        var packet = new SwingAnimation(r.varInt(), r.varInt(), r.varInt(), r.varInt());
        r.finish();
        return packet;
    }

    public static byte[] writeSwing(SwingAnimation packet) {
        return new PacketWriter(21).varInt(SWING).varInt(packet.entity()).varInt(packet.hand())
                .varInt(packet.kind()).varInt(packet.duration()).toByteArray();
    }
}
