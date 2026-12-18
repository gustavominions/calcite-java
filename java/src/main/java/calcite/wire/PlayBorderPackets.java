package calcite.wire;

import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PlayPacketSupport.*;

/** Protocol 779 incremental world-border messages, separate from initialize_border and world state. */
public final class PlayBorderPackets {
    private static final int CENTER = id(CLIENTBOUND, "set_border_center");
    private static final int LERP = id(CLIENTBOUND, "set_border_lerp_size");
    private static final int SIZE = id(CLIENTBOUND, "set_border_size");
    private static final int DELAY = id(CLIENTBOUND, "set_border_warning_delay");
    private static final int DISTANCE = id(CLIENTBOUND, "set_border_warning_distance");

    private PlayBorderPackets() {}

    public sealed interface Update permits Center, LerpSize, Size, WarningDelay, WarningDistance {
        byte[] encode() throws ProtocolException;
    }
    public record Center(double x, double z) implements Update {
        @Override public byte[] encode() throws ProtocolException {
            return finish(new PacketWriter(17).varInt(CENTER).f64(x).f64(z));
        }
    }
    /** Starting from the current diameter, not the original diameter of an interrupted interpolation. */
    public record LerpSize(double oldSize, double targetSize, long remainingTicks) implements Update {
        @Override public byte[] encode() throws ProtocolException {
            return finish(new PacketWriter(27).varInt(LERP).f64(oldSize).f64(targetSize).varLong(remainingTicks));
        }
    }
    public record Size(double diameter) implements Update {
        @Override public byte[] encode() throws ProtocolException {
            return finish(new PacketWriter(9).varInt(SIZE).f64(diameter));
        }
    }
    /** The raw warning-time setting, written as a signed VarInt with no implicit conversion. */
    public record WarningDelay(int delay) implements Update {
        @Override public byte[] encode() throws ProtocolException {
            return finish(new PacketWriter(6).varInt(DELAY).varInt(delay));
        }
    }
    public record WarningDistance(int blocks) implements Update {
        @Override public byte[] encode() throws ProtocolException {
            return finish(new PacketWriter(6).varInt(DISTANCE).varInt(blocks));
        }
    }
    public static Update decode(byte[] body) throws ProtocolException {
        var r = reader(body);
        int opcode = r.varInt();
        Update update;
        if (opcode == CENTER) update = new Center(r.f64(), r.f64());
        else if (opcode == LERP) update = new LerpSize(r.f64(), r.f64(), r.varLong());
        else if (opcode == SIZE) update = new Size(r.f64());
        else if (opcode == DELAY) update = new WarningDelay(r.varInt());
        else if (opcode == DISTANCE) update = new WarningDistance(r.varInt());
        else throw new ProtocolException("not a border update packet: " + opcode);
        r.finish();
        return update;
    }
}
