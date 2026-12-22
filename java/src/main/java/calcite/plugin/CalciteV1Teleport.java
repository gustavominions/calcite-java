package calcite.plugin;

import calcite.runtime.RegionScheduler;
import calcite.wire.PacketReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import static calcite.wire.NbtCodec.*;

/** Detached ABI player_teleport proposal and data-only post-event resolution. */
public final class CalciteV1Teleport {
    private static final int EVENT = 7, BAD_ARGUMENT = -1, NOT_FOUND = -9, DENIED = -10, BAD_LAYOUT = -14;
    private static final int MAX_STEPS = 512, MAX_VALUE = 128, MAX_FIELD = 64;
    private static final Limits PROBE_LIMITS = new Limits(32, 128, MAX_VALUE, 128);
    private static final byte[] EMPTY = new byte[0];
    private CalciteV1Teleport() {}

    public enum Cause {
        COMMAND(0), PLUGIN(1), PORTAL(2), ENDER_PEARL(3), CHORUS_FRUIT(4);
        final int wire;
        Cause(int wire) { this.wire = wire; }
    }

    /** No bounds at the ABI layer: the declared field type only requires three doubles. */
    public record Point(double x, double y, double z) {
        boolean spawnable() {
            return x >= -30_000_000.0 && x < 30_000_000.0
                    && y >= -20_000_000.0 && y < 20_000_000.0
                    && z >= -30_000_000.0 && z < 30_000_000.0;
        }
    }

    /** A wire proposal, not a live authorized destination. Raw tokens can be stale or non-world. */
    public record Destination(long world, Point point) {
        public Destination { Objects.requireNonNull(point); }
    }

    public sealed interface Step permits ReadInput, ReadCancelled, SetCancelled, SetField {}
    public record ReadInput() implements Step {}
    public record ReadCancelled() implements Step {}
    public record SetCancelled(long raw) implements Step {}
    public record SetField(String field, byte[] value) implements Step {
        public SetField {
            if (Objects.requireNonNull(field).length() > MAX_FIELD
                    || field.getBytes(StandardCharsets.UTF_8).length > MAX_FIELD || value.length > MAX_VALUE)
                throw new IllegalArgumentException("teleport rehearsal field bound");
            value = value.clone();
        }
        @Override public byte[] value() { return value.clone(); }
    }

    public record Observation(int result, byte[] input) {
        public Observation { input = input.clone(); }
        @Override public byte[] input() { return input.clone(); }
    }

    public record Outcome(long target, int status, boolean cancelled, Destination original,
                          Optional<Destination> proposed, List<Observation> observations) {
        public Outcome { observations = List.copyOf(observations); }

        /**
         * Source-derived post-event checks, not a teleport. Inputs are trusted current
         * snapshots: subject still live and exact active-world handles that have live levels.
         * Without edits, the already vetted original destination passes through unchanged.
         */
        public Optional<Destination> resolveAfter(boolean subjectStillLive, Set<Long> activeWorlds) {
            Objects.requireNonNull(activeWorlds);
            if (!subjectStillLive || cancelled) return Optional.empty();
            if (proposed.isEmpty()) return Optional.of(original);
            var candidate = proposed.orElseThrow();
            return isWorldHandle(candidate.world()) && activeWorlds.contains(candidate.world()) && candidate.point().spawnable()
                    ? proposed : Optional.empty();
        }
    }

    public static Outcome replay(RegionScheduler.Turn<?> turn, CalciteV1ChunkView.World fromWorld,
                                 CalciteV1PlayerView directory, long subject, Destination original, Cause cause,
                                 boolean initiallyCancelled, CalciteV1EventRegistration.Plan committed,
                                 CalciteV1JoinQuit.Priority priority, CalciteV1.Invocation invocation,
                                 List<Step> script, int returned) {
        var token = Objects.requireNonNull(invocation).token();
        if (token.raw() == 0 || token.inLoad() || token.scope() != CalciteV1.Scope.REGION.code())
            throw new IllegalArgumentException("teleport proposal requires a non-load region invocation");
        var region = CalciteV1AdmissionView.Region.forTurn(turn, fromWorld);
        var player = Objects.requireNonNull(directory).session(CalciteV1.Scope.REGION.code(), subject);
        if (player == null || player.departing() || !region.owns(player))
            throw new IllegalArgumentException("teleport subject not lent by this owning region");
        if (!isWorldHandle(original.world()) || !original.point().spawnable())
            throw new IllegalArgumentException("expected already validated original teleport destination");
        if (script.size() > MAX_STEPS) throw new IllegalArgumentException("too many teleport steps");
        script = List.copyOf(script);
        long target = CalciteV1EventRegistration.target(EVENT, priority, committed.eventMasks().getOrDefault((long) EVENT, 0));

        var stage = new State(subject, new Point(player.x(), player.y(), player.z()), original, Objects.requireNonNull(cause),
                initiallyCancelled, priority != CalciteV1JoinQuit.Priority.OBSERVE);
        var results = new ArrayList<Observation>(script.size());
        try (var core = new CalciteV1Core(invocation, committed.plugin(), stage.input, EMPTY, null, null, null,
                directory, new CalciteV1AdmissionView(region, null), false, stage)) {
            for (Step step : script) results.add(dispatch(core, token, step, stage.input.length));
        }
        return new Outcome(target, returned, returned < 0 ? initiallyCancelled : stage.cancelled, original,
                returned >= 0 && stage.changed ? Optional.of(stage.destination) : Optional.empty(), results);
    }

    private static boolean isWorldHandle(long raw) {
        var handle = new CalciteV1.Handle(raw);
        return handle.isKind(CalciteV1WorldView.WORLD_KIND) && (handle.generation() == 1 || handle.generation() == 2);
    }

    private static Observation dispatch(CalciteV1Core core, CalciteV1.ContextToken token, Step step, int inputLength) {
        byte[] bytes = EMPTY;
        int result = switch (step) {
            case ReadInput ignored -> {
                bytes = new byte[inputLength];
                yield core.dispatch(6, token, bytes, 0, inputLength);
            }
            case ReadCancelled ignored -> core.dispatch(76, token, EMPTY);
            case SetCancelled cancel -> core.dispatch(75, token, EMPTY, cancel.raw());
            case SetField write -> {
                byte[] key = write.field().getBytes(StandardCharsets.UTF_8);
                var mem = Arrays.copyOf(key, key.length + write.value.length);
                System.arraycopy(write.value, 0, mem, key.length, write.value.length);
                yield core.dispatch(77, token, mem, 0, key.length, key.length, write.value.length);
            }
        };
        return new Observation(result, result < 0 ? EMPTY : bytes);
    }

    private static final class State implements CalciteV1Core.EventState {
        private final long subject;
        private final Point from;
        private final Cause cause;
        private final boolean writable;
        private Destination destination;
        private byte[] input;
        private boolean cancelled;
        private boolean changed;

        State(long subject, Point from, Destination original, Cause cause, boolean initial, boolean writable) {
            this.subject = subject;
            this.from = from;
            this.cause = cause;
            this.writable = writable;
            this.destination = original;
            this.input = frame(subject, from, original, cause);
            this.cancelled = initial;
        }

        @Override public byte[] input() { return input; }
        @Override public boolean canCancel() { return writable; }
        @Override public boolean hasMutableField() { return writable; }
        @Override public int cancel(boolean requested) {
            if (!canCancel()) return DENIED;
            cancelled = requested;
            return CalciteV1.OK;
        }
        @Override public int cancelled() { return cancelled ? 1 : 0; }
        @Override public int set(String name, byte[] memory, long ptr, long length) {
            if (!"to".equals(name) && !"to_world".equals(name))
                return switch (name) { case "player", "from", "cause" -> DENIED; default -> NOT_FOUND; };
            if (!writable) return DENIED;
            if (length == 0 || length > MAX_VALUE) return BAD_ARGUMENT;
            final Tag decoded;
            try {
                var reader = new PacketReader(Arrays.copyOfRange(memory, (int) ptr, (int) (ptr + length)));
                decoded = readNetwork(reader, PROBE_LIMITS);
                reader.finish();
            } catch (IOException ex) {
                return BAD_LAYOUT;
            }
            if ("to".equals(name)) {
                if (!(decoded instanceof ListTag values) || values.elementType() != 6 || values.elements().size() != 3)
                    return BAD_ARGUMENT;
                var v = values.elements();
                var point = new Point(((DoubleTag) v.get(0)).value(), ((DoubleTag) v.get(1)).value(), ((DoubleTag) v.get(2)).value());
                destination = new Destination(destination.world(), point);
            } else {
                if (!(decoded instanceof LongTag world)) return BAD_ARGUMENT;
                destination = new Destination(world.value(), destination.point());
            }
            // Registry and geometric admission happen after the event, not in ABI field validation.
            input = frame(subject, from, destination, cause);
            changed = true;
            return CalciteV1.OK;
        }
    }

    private static Tag vec(Point p) {
        return new ListTag(6, List.of(new DoubleTag(p.x()), new DoubleTag(p.y()), new DoubleTag(p.z())));
    }
    private static byte[] frame(long subject, Point from, Destination to, Cause cause) {
        // Pinned JavaHashMap bucket traversal.
        var fields = new LinkedHashMap<String, Tag>();
        fields.put("to_world", new LongTag(to.world()));
        fields.put("cause", new IntTag(cause.wire));
        fields.put("from", vec(from));
        fields.put("to", vec(to.point()));
        fields.put("player", new LongTag(subject));
        try { return writeNetwork(new CompoundTag(fields)); }
        catch (IOException impossible) { throw new IllegalStateException("bounded teleport frame", impossible); }
    }
}
