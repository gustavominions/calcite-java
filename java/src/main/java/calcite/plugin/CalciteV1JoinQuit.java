package calcite.plugin;

import calcite.runtime.RegionScheduler;
import calcite.wire.NbtCodec;
import java.io.IOException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Optional;
import java.util.Objects;
import java.util.function.BiFunction;
import static calcite.wire.NbtCodec.*;

/**
 * Trusted, synchronous player_join/player_quit read-side adapter.
 * No hook registration, guest loading, game message writes or persistence.
 */
public final class CalciteV1JoinQuit {
    private static final int MAX_PAYLOAD = 1_048_576;
    private static final int EFFECT_BYTES = 8 * 1_048_576;
    private static final int EFFECT_OVERHEAD = 256;
    private static final int BAD_ARGUMENT = -1, NOT_FOUND = -9, DENIED = -10,
            BAD_LAYOUT = -14, BUDGET_EXCEEDED = -15;
    private CalciteV1JoinQuit() {}

    public enum Event {
        JOIN(3), QUIT(4);
        final int id;
        Event(int id) { this.id = id; }
    }

    public enum Priority {
        EARLY(0), NORMAL(1), LATE(2), OBSERVE(3);
        final int wire;
        Priority(int wire) { this.wire = wire; }
    }

    /** on_call parameters other than the context token: kind, target, input_len. */
    public record Call(int kind, long target, int inputLength) {}

    /**
     * Binds only the subject of this actor turn. `message` is canonical text NBT prepared by
     * trusted host code, never decoded from guest output by this adapter. An unencodable
     * message is omitted from the frame; the caller's announcement is not changed.
     */
    public static <R> R lend(RegionScheduler.Turn<?> turn, CalciteV1ChunkView.World world,
                             CalciteV1PlayerView directory, long subject, Event event,
                             Priority priority, int subscriptions, NbtCodec.Tag message,
                             CalciteV1.Invocation invocation, String pluginId,
                             BiFunction<Call, CalciteV1Core, R> trustedCallback) {
        Objects.requireNonNull(trustedCallback);
        var admission = check(turn, world, directory, subject, event, invocation);
        byte[] input = input(subject, message);
        var call = new Call(0, target(event, priority, subscriptions), input.length);
        try (var host = new CalciteV1Core(invocation, pluginId, input, new byte[0], null, null, null,
                directory, admission, true)) {
            return trustedCallback.apply(call, host);
        }
    }

    /** Trusted registry-aware codec, or the explicitly limited plain-text codec below. Null refuses replacements. */
    @FunctionalInterface
    public interface MessageCodec {
        /** Return normalized text NBT; null means the component was refused. No I/O. */
        NbtCodec.Tag normalize(NbtCodec.Tag supplied);
    }

    /** Exact subset: strings and bare one-field text objects, with no rich-component parity promise. */
    public static MessageCodec plainText() {
        return supplied -> {
            if (supplied instanceof StringTag text) return text;
            if (supplied instanceof CompoundTag obj && obj.children().size() == 1
                    && obj.children().get("text") instanceof StringTag text) return text;
            return null;
        };
    }

    /** Detached staged decision only. Empty + changed means suppress; it never broadcasts. */
    public record MessageResult(int status, boolean changed, Optional<NbtCodec.Tag> message) {}

    public static MessageResult lendEditable(RegionScheduler.Turn<?> turn, CalciteV1ChunkView.World world,
                                             CalciteV1PlayerView directory, long subject, Event event,
                                             Priority priority, int subscriptions, NbtCodec.Tag original,
                                             CalciteV1.Invocation invocation, String pluginId, MessageCodec codec,
                                             BiFunction<Call, CalciteV1Core, Integer> trustedCallback) {
        Objects.requireNonNull(trustedCallback);
        var admission = check(turn, world, directory, subject, event, invocation);
        byte[] input = input(subject, original);
        var edits = new EditState(subject, priority != Priority.OBSERVE, codec, input);
        var call = new Call(0, target(event, priority, subscriptions), input.length);
        try (var host = new CalciteV1Core(invocation, pluginId, input, new byte[0], null, null, null,
                directory, admission, true, edits)) {
            int status = trustedCallback.apply(call, host);
            return status >= 0 && edits.touched
                    ? new MessageResult(status, true, Optional.ofNullable(edits.message))
                    : new MessageResult(status, false, Optional.ofNullable(original));
        }
    }

    private static CalciteV1AdmissionView check(RegionScheduler.Turn<?> turn, CalciteV1ChunkView.World world,
                                                CalciteV1PlayerView directory, long subject, Event event,
                                                CalciteV1.Invocation invocation) {
        Objects.requireNonNull(event);
        var token = Objects.requireNonNull(invocation).token();
        if (token.scope() != CalciteV1.Scope.REGION.code() || token.inLoad())
            throw new IllegalArgumentException("join/quit requires a non-load region invocation");
        var admission = CalciteV1AdmissionView.Region.forTurn(turn, world);
        var player = Objects.requireNonNull(directory).session(CalciteV1.Scope.REGION.code(), subject);
        if (player == null || !admission.owns(player) || player.departing() != (event == Event.QUIT))
            throw new IllegalArgumentException("join/quit subject not lent by this owning region");
        return new CalciteV1AdmissionView(admission, null);
    }

    static final class EditState implements CalciteV1Core.EventState {
        private final long subject;
        private final boolean mutable;
        private final MessageCodec codec;
        private byte[] bytes;
        private boolean touched;
        private NbtCodec.Tag message;
        private int left = EFFECT_BYTES;

        EditState(long subject, boolean mutable, MessageCodec codec, byte[] input) {
            this.subject = subject;
            this.mutable = mutable;
            this.codec = codec;
            this.bytes = input;
        }

        @Override public byte[] input() { return bytes; }

        boolean touched() { return touched; }
        NbtCodec.Tag message() { return message; }

        @Override public boolean hasMutableField() { return mutable; }
        @Override public int set(String name, byte[] memory, long ptr, long length) {
            if (!"player".equals(name) && !"message".equals(name)) return NOT_FOUND;
            if (!mutable || !"message".equals(name)) return DENIED;
            if (length > MAX_PAYLOAD) return BAD_ARGUMENT;
            NbtCodec.Tag normalized = null;
            if (length != 0) {
                final NbtCodec.Tag supplied;
                try {
                    supplied = NbtCodec.readNetwork(Arrays.copyOfRange(memory, (int) ptr, (int) (ptr + length)));
                } catch (IOException e) { return BAD_LAYOUT; }
                if (codec == null) return CalciteV1.WRONG_PHASE;
                normalized = codec.normalize(supplied);
                if (normalized == null || normalized == End.INSTANCE) return BAD_ARGUMENT;
            }
            final byte[] next;
            try {
                next = frame(subject, normalized);
            } catch (IOException e) { return BAD_ARGUMENT; }
            long charge = EFFECT_OVERHEAD + 7 + Math.max(length, next.length);
            if (charge > left) return BUDGET_EXCEEDED;
            left -= (int) charge;
            message = normalized;
            bytes = next;
            touched = true;
            return CalciteV1.OK;
        }
    }

    /** Matches the original target convention for a plugin subscribed at multiple priorities. */
    static long target(Event event, Priority priority, int subscriptions) {
        return CalciteV1EventRegistration.target(event.id, priority, subscriptions);
    }

    static byte[] input(long player, NbtCodec.Tag message) {
        try {
            return frame(player, message == End.INSTANCE ? null : message);
        } catch (IOException ignored) {
            // Use the original fallback: a bad announcement doesn't remove the callback.
            try { return frame(player, null); }
            catch (IOException impossible) { throw new IllegalStateException("fixed-size player payload", impossible); }
        }
    }

    private static byte[] frame(long player, NbtCodec.Tag message) throws IOException {
        // The pinned JavaHashMap keeps "message" in bucket 12 and "player" in bucket 15.
        var fields = new LinkedHashMap<String, NbtCodec.Tag>();
        if (message != null) fields.put("message", message);
        fields.put("player", new LongTag(player));
        byte[] out = NbtCodec.writeNetwork(new CompoundTag(fields));
        if (out.length > MAX_PAYLOAD) throw new IOException("event payload too large");
        NbtCodec.readNetwork(out); // enforce the Java network NBT resource bounds before accepting the frame
        return out;
    }
}
