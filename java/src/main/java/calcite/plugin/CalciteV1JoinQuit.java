package calcite.plugin;

import calcite.runtime.RegionScheduler;
import calcite.wire.NbtCodec;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.function.BiFunction;
import static calcite.wire.NbtCodec.*;

/**
 * Trusted, synchronous player_join/player_quit read-side adapter.
 * No hook registration, guest loading, game message writes or persistence.
 */
public final class CalciteV1JoinQuit {
    private static final int MAX_PAYLOAD = 1_048_576;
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
        Objects.requireNonNull(event);
        Objects.requireNonNull(priority);
        Objects.requireNonNull(invocation);
        Objects.requireNonNull(trustedCallback);
        var token = invocation.token();
        if (token.scope() != CalciteV1.Scope.REGION.code() || token.inLoad())
            throw new IllegalArgumentException("join/quit requires a non-load region invocation");
        var admission = CalciteV1AdmissionView.Region.forTurn(turn, world);
        var player = Objects.requireNonNull(directory).session(CalciteV1.Scope.REGION.code(), subject);
        if (player == null || !admission.owns(player) || player.departing() != (event == Event.QUIT))
            throw new IllegalArgumentException("join/quit subject not lent by this owning region");
        byte[] input = input(subject, message);
        var call = new Call(0, target(event, priority, subscriptions), input.length);
        try (var host = new CalciteV1Core(invocation, pluginId, input, new byte[0], null, null, null,
                directory, new CalciteV1AdmissionView(admission, null), true)) {
            return trustedCallback.apply(call, host);
        }
    }

    /** Matches the original target convention for a plugin subscribed at multiple priorities. */
    static long target(Event event, Priority priority, int subscriptions) {
        int bit = 1 << priority.wire;
        if ((subscriptions & ~0xf) != 0 || (subscriptions & bit) == 0)
            throw new IllegalArgumentException("invalid priority or subscription mask");
        return subscriptions == bit ? event.id : ((long) (priority.wire + 1) << 32) | event.id;
    }

    private static byte[] input(long player, NbtCodec.Tag message) {
        // The pinned JavaHashMap keeps "message" in bucket 12 and "player" in bucket 15.
        var fields = new LinkedHashMap<String, NbtCodec.Tag>();
        if (message != null && message != End.INSTANCE) fields.put("message", message);
        fields.put("player", new LongTag(player));
        if (fields.containsKey("message")) {
            try {
                byte[] bytes = NbtCodec.writeNetwork(new CompoundTag(fields));
                if (bytes.length <= MAX_PAYLOAD) {
                    NbtCodec.readNetwork(bytes);
                    return bytes;
                }
            } catch (IOException ignored) {
                // Use the same fallback as the original lifecycle callback.
            }
            fields.remove("message");
        }
        try {
            return NbtCodec.writeNetwork(new CompoundTag(fields));
        } catch (IOException e) {
            throw new IllegalStateException("fixed-size player payload is unencodable", e);
        }
    }
}
