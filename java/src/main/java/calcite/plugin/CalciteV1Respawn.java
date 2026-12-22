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
import static calcite.plugin.CalciteV1Teleport.Destination;
import static calcite.plugin.CalciteV1Teleport.Point;
import static calcite.wire.NbtCodec.*;

/** Detached noncancellable player_respawn event; never spawns an entity or changes worlds. */
public final class CalciteV1Respawn {
    private static final int EVENT = 9, BAD_ARGUMENT = -1, BAD_HANDLE = -2, STALE_HANDLE = -3,
            NOT_FOUND = -9, DENIED = -10, BAD_LAYOUT = -14;
    private static final int MAX_STEPS = 512, MAX_VALUE = 128, MAX_FIELD = 64;
    private static final Limits PROBE_LIMITS = new Limits(32, 128, MAX_VALUE, 128);
    private static final byte[] EMPTY = new byte[0];
    private CalciteV1Respawn() {}

    public sealed interface Step permits ReadInput, ReadCancelled, SetCancelled, SetField {}
    public record ReadInput() implements Step {}
    public record ReadCancelled() implements Step {}
    public record SetCancelled(long raw) implements Step {}
    public record SetField(String field, byte[] value) implements Step {
        public SetField {
            if (Objects.requireNonNull(field).length() > MAX_FIELD
                    || field.getBytes(StandardCharsets.UTF_8).length > MAX_FIELD || value.length > MAX_VALUE)
                throw new IllegalArgumentException("respawn rehearsal field bound");
            value = value.clone();
        }
        @Override public byte[] value() { return value.clone(); }
    }

    public record Observation(int result, byte[] input) {
        public Observation { input = input.clone(); }
        @Override public byte[] input() { return input.clone(); }
    }

    public record Outcome(long target, int status, Destination vanilla,
                          Optional<Destination> proposed, List<Observation> observations) {
        public Outcome { observations = List.copyOf(observations); }

        /** Source-derived fallback with trusted post-event world membership, not a respawn. */
        public Destination resolveAfter(Set<Long> currentWorlds) {
            Objects.requireNonNull(currentWorlds);
            var selected = proposed.orElse(null);
            if (selected == null || !currentWorlds.contains(selected.world()) || !selected.point().spawnable()) return vanilla;
            return selected;
        }
    }

    public static Outcome replay(RegionScheduler.Turn<?> turn, CalciteV1ChunkView.World fromWorld,
                                 CalciteV1PlayerView directory, long subject, Destination vanilla, CalciteV1WorldView worlds,
                                 CalciteV1EventRegistration.Plan committed, CalciteV1JoinQuit.Priority priority,
                                 CalciteV1.Invocation invocation, List<Step> script, int returned) {
        var token = Objects.requireNonNull(invocation).token();
        if (token.raw() == 0 || token.inLoad() || token.scope() != CalciteV1.Scope.REGION.code())
            throw new IllegalArgumentException("respawn event requires a non-load region invocation");
        var region = CalciteV1AdmissionView.Region.forTurn(turn, fromWorld);
        var player = Objects.requireNonNull(directory).session(CalciteV1.Scope.REGION.code(), subject);
        if (player == null || player.departing() || !region.owns(player))
            throw new IllegalArgumentException("respawn subject not lent by this owning region");
        if (!new CalciteV1.Handle(vanilla.world()).isKind(CalciteV1WorldView.WORLD_KIND))
            throw new IllegalArgumentException("respawn original world must be a world handle");
        if (script.size() > MAX_STEPS) throw new IllegalArgumentException("too many respawn steps");
        script = List.copyOf(script);
        long target = CalciteV1EventRegistration.target(EVENT, priority, committed.eventMasks().getOrDefault((long) EVENT, 0));
        var stage = new State(subject, vanilla, worlds, priority != CalciteV1JoinQuit.Priority.OBSERVE);
        var results = new ArrayList<Observation>(script.size());
        try (var core = new CalciteV1Core(invocation, committed.plugin(), stage.input, EMPTY, null, null, worlds,
                directory, new CalciteV1AdmissionView(region, null), false, stage)) {
            for (Step step : script) results.add(dispatch(core, token, step, stage.input.length));
        }
        return new Outcome(target, returned, vanilla,
                returned >= 0 && stage.changed ? Optional.of(stage.destination) : Optional.empty(), results);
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
        private final CalciteV1WorldView worlds;
        private final boolean mutable;
        private Destination destination;
        private byte[] input;
        private boolean changed;

        State(long subject, Destination vanilla, CalciteV1WorldView worlds, boolean mutable) {
            this.subject = subject;
            this.worlds = worlds;
            this.mutable = mutable;
            destination = vanilla;
            input = frame(subject, vanilla);
        }

        @Override public byte[] input() { return input; }
        // EventState defaults deny cancellation and report false, even for a non-observer.
        @Override public boolean hasMutableField() { return mutable; }
        @Override public int set(String name, byte[] memory, long ptr, long length) {
            if (!"world".equals(name) && !"at".equals(name))
                return "player".equals(name) ? DENIED : NOT_FOUND;
            if (!mutable) return DENIED;
            if (length == 0 || length > MAX_VALUE) return BAD_ARGUMENT;
            final Tag decoded;
            try {
                var reader = new PacketReader(Arrays.copyOfRange(memory, (int) ptr, (int) (ptr + length)));
                decoded = readNetwork(reader, PROBE_LIMITS);
                reader.finish();
            } catch (IOException ex) {
                return BAD_LAYOUT;
            }
            if ("world".equals(name)) {
                if (!(decoded instanceof LongTag raw)) return BAD_ARGUMENT;
                var handle = new CalciteV1.Handle(raw.value());
                if (!handle.isKind(CalciteV1WorldView.WORLD_KIND)) return BAD_HANDLE;
                if (worlds == null || !worlds.eventWorldKnown(handle)) return STALE_HANDLE;
                destination = new Destination(raw.value(), destination.point());
            } else {
                if (!(decoded instanceof ListTag vec) || vec.elementType() != 6 || vec.elements().size() != 3)
                    return BAD_ARGUMENT;
                var v = vec.elements();
                var point = new Point(((DoubleTag) v.get(0)).value(), ((DoubleTag) v.get(1)).value(), ((DoubleTag) v.get(2)).value());
                if (!point.spawnable()) return BAD_ARGUMENT;
                destination = new Destination(destination.world(), point);
            }
            input = frame(subject, destination);
            changed = true;
            return CalciteV1.OK;
        }
    }

    private static byte[] frame(long player, Destination destination) {
        // Pinned JavaHashMap places world then at in their shared bucket, before player.
        var fields = new LinkedHashMap<String, Tag>();
        fields.put("world", new LongTag(destination.world()));
        var p = destination.point();
        fields.put("at", new ListTag(6, List.of(new DoubleTag(p.x()), new DoubleTag(p.y()), new DoubleTag(p.z()))));
        fields.put("player", new LongTag(player));
        try { return writeNetwork(new CompoundTag(fields)); }
        catch (IOException impossible) { throw new IllegalStateException("bounded respawn frame", impossible); }
    }
}
