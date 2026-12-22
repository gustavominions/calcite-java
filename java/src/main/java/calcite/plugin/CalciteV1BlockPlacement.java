package calcite.plugin;

import calcite.runtime.RegionScheduler;
import calcite.wire.PacketReader;
import calcite.world.BlockPos;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.OptionalLong;
import static calcite.wire.NbtCodec.*;

/** Detached single-call rehearsal of built-in block_place. Never applies a placement. */
public final class CalciteV1BlockPlacement {
    private static final int EVENT = 15, BAD_ARGUMENT = -1, NOT_FOUND = -9, DENIED = -10, BAD_LAYOUT = -14;
    private static final int MAX_STEPS = 1024, MAX_FIELD_BYTES = 64, MAX_VALUE_BYTES = 64;
    private static final Limits PROBE_LIMITS = new Limits(MAX_VALUE_BYTES, MAX_VALUE_BYTES, MAX_VALUE_BYTES, MAX_VALUE_BYTES);
    private CalciteV1BlockPlacement() {}

    /**
     * Original position, clicked block and current registry-state ID as unsigned ABI bits.
     * Range checks here are wire checks only. The game owns registry and placement validity.
     */
    public record Input(BlockPos pos, BlockPos against, long state) {
        public Input {
            Objects.requireNonNull(pos);
            Objects.requireNonNull(against);
            if ((state & ~0xffff_ffffL) != 0) throw new IllegalArgumentException("state is not unsigned 32-bit");
        }
    }

    public sealed interface Step permits ReadInput, ReadCancelled, SetCancelled, SetField {}
    public record ReadInput() implements Step {}
    public record ReadCancelled() implements Step {}
    public record SetCancelled(long raw) implements Step {}
    /**
     * A small raw ABI probe, sufficient for every valid state and common malformed values.
     * Large/deep guest values are outside this data-only rehearsal, not parsed here.
     */
    public record SetField(String field, byte[] value) implements Step {
        public SetField {
            if (Objects.requireNonNull(field).length() > MAX_FIELD_BYTES
                    || field.getBytes(StandardCharsets.UTF_8).length > MAX_FIELD_BYTES
                    || value.length > MAX_VALUE_BYTES)
                throw new IllegalArgumentException("block placement rehearsal field bound");
            value = value.clone();
        }
        @Override public byte[] value() { return value.clone(); }
    }

    public record Observation(int result, byte[] input) {
        public Observation { input = input.clone(); }
        @Override public byte[] input() { return input.clone(); }
    }

    /** Replacement is a proposed unsigned state, not an authorized game state, even if nonempty. */
    public record Outcome(long target, int status, boolean cancelled, OptionalLong replacement,
                          List<Observation> observations) {
        public Outcome { observations = List.copyOf(observations); }
    }

    /**
     * Replays a single returned invocation at one committed priority. No executable callback,
     * loader, reroute, simulation, block mutation, inventory action or packet output.
     */
    public static Outcome replay(RegionScheduler.Turn<?> turn, CalciteV1ChunkView.World world,
                                 CalciteV1PlayerView directory, long subject, Input original,
                                 boolean initiallyCancelled, CalciteV1EventRegistration.Plan committed,
                                 CalciteV1JoinQuit.Priority priority, CalciteV1.Invocation invocation,
                                 List<Step> script, int returned) {
        Objects.requireNonNull(original);
        var token = Objects.requireNonNull(invocation).token();
        if (token.raw() == 0 || token.inLoad() || token.scope() != CalciteV1.Scope.REGION.code())
            throw new IllegalArgumentException("block placement requires a non-load region invocation");
        var region = CalciteV1AdmissionView.Region.forTurn(turn, world);
        var player = Objects.requireNonNull(directory).session(CalciteV1.Scope.REGION.code(), subject);
        if (player == null || player.departing() || !region.owns(player))
            throw new IllegalArgumentException("block placement subject not lent by this owning region");
        if (script.size() > MAX_STEPS) throw new IllegalArgumentException("too many placement steps");
        script = List.copyOf(script);
        int subscriptions = committed.eventMasks().getOrDefault((long) EVENT, 0);
        long target = CalciteV1EventRegistration.target(EVENT, priority, subscriptions);

        var edits = new State(subject, original, initiallyCancelled, priority != CalciteV1JoinQuit.Priority.OBSERVE);
        var observations = new ArrayList<Observation>(script.size());
        try (var core = new CalciteV1Core(invocation, committed.plugin(), edits.input, new byte[0], null, null,
                null, directory, new CalciteV1AdmissionView(region, null), false, edits)) {
            for (Step step : script) observations.add(dispatch(core, token, step, edits.input.length));
        }
        return new Outcome(target, returned, returned < 0 ? initiallyCancelled : edits.cancelled,
                returned >= 0 && edits.changed ? OptionalLong.of(edits.proposed) : OptionalLong.empty(), observations);
    }

    private static Observation dispatch(CalciteV1Core core, CalciteV1.ContextToken token, Step step, int inputLength) {
        byte[] bytes = new byte[0];
        int result = switch (step) {
            case ReadInput ignored -> {
                bytes = new byte[inputLength];
                yield core.dispatch(6, token, bytes, 0, inputLength);
            }
            case ReadCancelled ignored -> core.dispatch(76, token, bytes);
            case SetCancelled write -> core.dispatch(75, token, bytes, write.raw());
            case SetField write -> {
                byte[] key = write.field().getBytes(StandardCharsets.UTF_8);
                var mem = Arrays.copyOf(key, key.length + write.value.length);
                System.arraycopy(write.value, 0, mem, key.length, write.value.length);
                yield core.dispatch(77, token, mem, 0, key.length, key.length, write.value.length);
            }
        };
        return new Observation(result, result < 0 ? new byte[0] : bytes);
    }

    static final class State implements CalciteV1Core.EventState {
        private final long subject;
        private final Input original;
        private final boolean writable;
        private byte[] input;
        private boolean cancelled;
        private boolean changed;
        private long proposed;

        State(long subject, Input original, boolean initial, boolean writable) {
            this.subject = subject;
            this.original = original;
            this.writable = writable;
            this.cancelled = initial;
            this.input = frame(subject, original, original.state());
        }

        @Override public byte[] input() { return input; }
        int state() { return changed ? (int)proposed : (int)original.state(); }
        @Override public boolean canCancel() { return writable; }
        @Override public boolean hasMutableField() { return writable; }
        @Override public int cancel(boolean requested) {
            if (!canCancel()) return DENIED;
            cancelled = requested;
            return CalciteV1.OK;
        }
        @Override public int cancelled() { return cancelled ? 1 : 0; }

        @Override public int set(String name, byte[] memory, long ptr, long length) {
            if (!"state".equals(name)) {
                return switch (name) { case "player", "pos", "against" -> DENIED; default -> NOT_FOUND; };
            }
            if (!writable) return DENIED;
            if (length == 0 || length > MAX_VALUE_BYTES) return BAD_ARGUMENT;
            final Tag decoded;
            try {
                var reader = new PacketReader(Arrays.copyOfRange(memory, (int) ptr, (int) (ptr + length)));
                decoded = readNetwork(reader, PROBE_LIMITS);
                reader.finish();
            } catch (IOException ex) {
                return BAD_LAYOUT;
            }
            if (!(decoded instanceof IntTag state)) return BAD_ARGUMENT;
            proposed = Integer.toUnsignedLong(state.value());
            input = frame(subject, original, proposed);
            changed = true;
            // The entire fixed-size frame is far below native effect quota at MAX_STEPS.
            return CalciteV1.OK;
        }
    }

    private static byte[] frame(long player, Input original, long state) {
        // Pinned JavaHashMap bucket order.
        var fields = new LinkedHashMap<String, Tag>();
        fields.put("pos", block(original.pos()));
        fields.put("against", block(original.against()));
        fields.put("state", new IntTag((int) state));
        fields.put("player", new LongTag(player));
        try { return writeNetwork(new CompoundTag(fields)); }
        catch (IOException impossible) { throw new IllegalStateException("fixed-size placement frame", impossible); }
    }

    private static IntArrayTag block(BlockPos pos) {
        return new IntArrayTag(new int[]{pos.x(), pos.y(), pos.z()});
    }
}
