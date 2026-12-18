package calcite.wire;

import calcite.wire.MinecraftProtocol.State;

import java.io.IOException;
import java.util.Objects;

import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;

/** Show and clear dialog packet bodies shared by Configuration and Play. */
public final class DialogPackets {
    private DialogPackets() {}

    public sealed interface Packet permits Show, Clear {}
    public record Show(Holder dialog) implements Packet {
        public Show { Objects.requireNonNull(dialog); }
    }
    public enum Clear implements Packet { INSTANCE }

    public sealed interface Holder permits Registered, Inline {}
    /** A reference uses the synchronized registry index plus one on the wire. */
    public record Registered(int wireId) implements Holder {
        public Registered {
            if (wireId == 0) throw new IllegalArgumentException("zero is reserved for an inline dialog");
        }

        public static Registered atIndex(int registryIndex) {
            if (registryIndex < 0 || registryIndex == Integer.MAX_VALUE)
                throw new IllegalArgumentException("dialog registry index outside wire range");
            return new Registered(registryIndex + 1);
        }
    }
    /** The dialog's already prepared direct-codec NBT, not a data pack definition to resolve. */
    public record Inline(NbtCodec.Tag dialog) implements Holder {
        public Inline { Objects.requireNonNull(dialog); }
    }

    public static byte[] write(State state, Packet packet) throws IOException {
        return switch (packet) {
            case Clear clear -> new PacketWriter().varInt(id(state, "clear_dialog")).toByteArray();
            case Show show -> {
                var out = new PacketWriter().varInt(id(state, "show_dialog"));
                switch (show.dialog()) {
                    case Registered registered -> out.varInt(registered.wireId());
                    case Inline inline -> out.varInt(0).raw(NbtCodec.writeNetwork(inline.dialog()));
                }
                if (out.size() > TcpFrameCodec.MAX_INFLATED_BYTES)
                    throw new ProtocolException("dialog exceeds packet budget");
                yield out.toByteArray();
            }
        };
    }

    public static Packet read(State state, byte[] body) throws IOException {
        if (body.length > TcpFrameCodec.MAX_INFLATED_BYTES)
            throw new ProtocolException("dialog exceeds packet budget");
        var in = new PacketReader(body);
        int packet = in.varInt();
        Packet result;
        if (packet == id(state, "show_dialog")) {
            int holder = in.varInt();
            result = new Show(holder == 0 ? new Inline(NbtCodec.readNetwork(in, NbtCodec.DEFAULT_LIMITS))
                    : new Registered(holder));
        } else if (packet == id(state, "clear_dialog")) {
            result = Clear.INSTANCE;
        } else {
            throw new ProtocolException("expected a dialog packet");
        }
        in.finish();
        return result;
    }

    private static int id(State state, String name) {
        int id = PacketRegistry.id(state, CLIENTBOUND, name);
        if (id < 0) throw new IllegalArgumentException("dialogs not available in " + state);
        return id;
    }
}
