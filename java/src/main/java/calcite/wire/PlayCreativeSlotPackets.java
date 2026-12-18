package calcite.wire;

import java.util.Objects;
import static calcite.wire.PacketRegistry.Direction.SERVERBOUND;
import static calcite.wire.PlayPacketSupport.*;

/** Pinned protocol 779 set_creative_mode_slot. The item codec is an explicit trust boundary. */
public final class PlayCreativeSlotPackets {
    public static final int CREATIVE_SLOT = id(SERVERBOUND, "set_creative_mode_slot");

    private PlayCreativeSlotPackets() {}

    public record Request(short slot, byte[] stackPayload) {
        public Request { stackPayload = stackPayload.clone(); }
        @Override public byte[] stackPayload() { return stackPayload.clone(); }
    }

    /** Thrown when a stack requires a registered item/component codec not implemented by an adapter. */
    public static final class UnsupportedStack extends Exception {
        public UnsupportedStack(String reason) { super(reason); }
    }

    @FunctionalInterface public interface StackDecoder<S> {
        /** Optional, registry-validated untrusted stack; null is empty. */
        S read(PacketReader reader) throws ProtocolException, UnsupportedStack;
    }

    public record UnpatchedStack(int item, int count) {
        public UnpatchedStack {
            if (item < 0 || count < 1 || count > 99) throw new IllegalArgumentException("Invalid unpatched item or count");
        }
    }

    public static Request read(byte[] body) throws ProtocolException {
        var r = expect(body, CREATIVE_SLOT);
        return new Request(r.i16(), r.rest(MAX_PAYLOAD));
    }

    public static <S> S decodeStack(Request request, StackDecoder<S> decoder) throws ProtocolException, UnsupportedStack {
        Objects.requireNonNull(decoder);
        var r = reader(request.stackPayload());
        S stack = decoder.read(r);
        r.finish();
        return stack;
    }

    /** The empty-patch subset only. Never guesses or accepts arbitrary component payloads. */
    public static StackDecoder<UnpatchedStack> unpatched(int itemEntries, int air) {
        if (air < 0 || air >= itemEntries) throw new IllegalArgumentException("invalid air item ID");
        return r -> {
            int count = r.varInt();
            if (count <= 0) return null;
            int item = r.varInt();
            if (item < 0 || item >= itemEntries) throw new ProtocolException("Unknown creative item registry ID: " + item);
            int added = r.count(256), removed = r.count(256);
            if (added != 0 || removed != 0) throw new UnsupportedStack("item component patch needs a validated registry codec");
            if (item == air) return null;
            if (count > 99) throw new ProtocolException("Creative item count outside [1;99]");
            return new UnpatchedStack(item, count);
        };
    }

    public static byte[] writeUnpatched(short slot, UnpatchedStack stack) {
        var out = new PacketWriter().varInt(CREATIVE_SLOT).i16(slot);
        if (stack == null) out.varInt(0);
        else out.varInt(stack.count()).varInt(stack.item()).varInt(0).varInt(0);
        return out.toByteArray();
    }
}
