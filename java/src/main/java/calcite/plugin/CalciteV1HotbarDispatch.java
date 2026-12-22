package calcite.plugin;

import calcite.runtime.RegionScheduler;
import calcite.wire.NbtCodec;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Set;

import static calcite.wire.NbtCodec.*;

/** Detached owner decision for a client hotbar request. No inventory or connection is changed. */
public final class CalciteV1HotbarDispatch {
    static final int EVENT = 55;
    private static final int MAX_ROUTES = 4096, MAX_STEPS = 512, MAX_TOTAL_STEPS = 32_768;
    private static final byte[] EMPTY = new byte[0];

    private CalciteV1HotbarDispatch() {}

    public enum End { RETURNED, SKIPPED, FAULT, FAULT_DISABLED }
    public enum Decision { INVALID_SLOT, UNCHANGED, APPLY, KEEP }

    public sealed interface Step permits ReadInput, ReadCancellation, SetCancellation, WriteField {}
    public record ReadInput() implements Step {}
    public record ReadCancellation() implements Step {}
    public record SetCancellation(long raw) implements Step {}
    public record WriteField(String name) implements Step {
        public WriteField {
            if (Objects.requireNonNull(name).length() > 64 || name.getBytes(StandardCharsets.UTF_8).length > 64)
                throw new IllegalArgumentException("slot field name too large");
        }
    }

    public record Reply(CalciteV1EventRegistration.Route route, CalciteV1.Invocation invocation,
                        End end, int status, List<Step> steps) {
        public Reply {
            Objects.requireNonNull(route);
            Objects.requireNonNull(invocation);
            Objects.requireNonNull(end);
            if (steps.size() > MAX_STEPS || end != End.RETURNED && (status != 0 || !steps.isEmpty()))
                throw new IllegalArgumentException("invalid hotbar reply");
            steps = List.copyOf(steps);
        }
    }

    public record Observation(int status, byte[] bytes) {
        public Observation { bytes = bytes.clone(); }
        @Override public byte[] bytes() { return bytes.clone(); }
    }

    public record Visit(CalciteV1EventRegistration.Route route, End end, int status, boolean initiallyCancelled,
                        List<Observation> observations) {
        public Visit { observations = List.copyOf(observations); }
    }

    /** The correction, activity and hand-use fields are proposals for the caller, not effects. */
    public record Outcome(Decision decision, int slot, OptionalInt correction, boolean activity,
                          boolean advanceHandEpoch, boolean stopMainHandUse, boolean skipped,
                          Set<String> disabledPlugins, List<Visit> visits) {
        public Outcome { disabledPlugins = Set.copyOf(disabledPlugins); visits = List.copyOf(visits); }
    }

    @FunctionalInterface
    interface OwnerHook {
        int invoke(CalciteV1Core core, CalciteV1.ContextToken token, long target, int inputLength);
    }

    /** Narrow owner loan for one committed route. The caller owns the actual slot change. */
    static boolean cancelSelection(RegionScheduler.Turn<?> turn, CalciteV1ChunkView.World world,
                                   CalciteV1PlayerView directory, long subject, int current, int requested,
                                   CalciteV1EventRegistration.ActiveBuiltIns hooks, CalciteV1.Invocation invocation,
                                   OwnerHook backend) {
        var admission = ownerAdmission(turn, world, directory, subject);
        var token = invocation.token();
        var routes = hooks.routes(EVENT);
        if (!validSlot(current) || !validSlot(requested) || current == requested || !validRegionToken(token)
                || routes.size() != 1)
            throw new IllegalArgumentException("selection needs a changed slot and one active region route");
        var route = routes.getFirst();
        byte[] input = frame(subject, current, requested);
        var stage = new Stage(input, false, route.priority() != CalciteV1JoinQuit.Priority.OBSERVE);
        try (var core = loan(invocation, route, directory, admission, stage)) {
            return backend.invoke(core, token, route.target(), input.length) >= 0 && stage.cancelled;
        }
    }

    public static Outcome replay(RegionScheduler.Turn<?> turn, CalciteV1ChunkView.World world,
                                 CalciteV1PlayerView directory, long subject, int current, int requested,
                                 boolean usingMainHand, CalciteV1EventRegistration.ActiveBuiltIns hooks,
                                 List<Reply> replies) {
        var admission = ownerAdmission(turn, world, directory, subject);
        if (!validSlot(current)) throw new IllegalArgumentException("invalid owner hotbar snapshot");
        if (replies.size() > MAX_ROUTES) throw new IllegalArgumentException("too many hotbar replies");
        replies = List.copyOf(replies);

        if (!validSlot(requested) || current == requested) {
            if (!replies.isEmpty()) throw new IllegalArgumentException("slot does not have selected routes");
            boolean valid = validSlot(requested);
            return new Outcome(valid ? Decision.UNCHANGED : Decision.INVALID_SLOT, current, OptionalInt.empty(),
                    valid, false, false, false, Set.of(), List.of());
        }
        var routes = hooks.routes(EVENT);
        if (routes.size() > MAX_ROUTES) throw new IllegalArgumentException("too many hotbar routes");
        var byRoute = new HashMap<CalciteV1EventRegistration.Route, Reply>();
        var tokens = new HashSet<Long>();
        int steps = 0;
        for (Reply reply : replies) {
            steps += reply.steps().size();
            var token = reply.invocation().token();
            if (steps > MAX_TOTAL_STEPS || !validRegionToken(token) || !tokens.add(token.raw())
                    || byRoute.putIfAbsent(reply.route(), reply) != null)
                throw new IllegalArgumentException("duplicate or invalid hotbar reply");
        }
        if (!byRoute.keySet().equals(new HashSet<>(routes)))
            throw new IllegalArgumentException("hotbar replies do not cover selected routes");

        byte[] frame = routes.isEmpty() ? EMPTY : frame(subject, current, requested);
        var disabled = new HashSet<String>();
        var visits = new ArrayList<Visit>();
        boolean cancelled = false, skipped = false, unjudged = false;
        for (var route : routes) {
            if (disabled.contains(route.plugin())) continue;
            var reply = byRoute.get(route);
            boolean writable = route.priority() != CalciteV1JoinQuit.Priority.OBSERVE;
            boolean initial = cancelled;
            var results = new ArrayList<Observation>();
            switch (reply.end()) {
                case SKIPPED -> {
                    skipped = true;
                    unjudged |= writable;
                }
                case FAULT_DISABLED -> disabled.add(route.plugin());
                case FAULT -> {}
                case RETURNED -> {
                    var event = new Stage(frame, initial, writable);
                    var token = reply.invocation().token();
                    try (var core = loan(reply.invocation(), route, directory, admission, event)) {
                        for (var step : reply.steps()) results.add(invoke(core, token, step, frame.length));
                    }
                    if (reply.status() >= 0) cancelled = event.cancelled;
                }
            }
            visits.add(new Visit(route, reply.end(), reply.status(), initial, results));
        }

        // Client-budget skips veto only after later handlers have seen the staged decision.
        if (cancelled || unjudged)
            return new Outcome(Decision.KEEP, current, OptionalInt.of(current), true, false, false, skipped, disabled, visits);
        return new Outcome(Decision.APPLY, requested, OptionalInt.empty(), true, true, usingMainHand, skipped, disabled, visits);
    }

    private static CalciteV1AdmissionView ownerAdmission(RegionScheduler.Turn<?> turn, CalciteV1ChunkView.World world,
                                                         CalciteV1PlayerView directory, long subject) {
        var region = CalciteV1AdmissionView.Region.forTurn(turn, world);
        var player = Objects.requireNonNull(directory).session(CalciteV1.Scope.REGION.code(), subject);
        if (player == null || player.departing() || !region.owns(player))
            throw new IllegalArgumentException("hotbar subject not lent by this owning region");
        return new CalciteV1AdmissionView(region, null);
    }

    private static boolean validRegionToken(CalciteV1.ContextToken token) {
        return token.raw() != 0 && !token.inLoad() && token.scope() == CalciteV1.Scope.REGION.code();
    }

    private static CalciteV1Core loan(CalciteV1.Invocation invocation, CalciteV1EventRegistration.Route route,
                                       CalciteV1PlayerView directory, CalciteV1AdmissionView admission, Stage stage) {
        return new CalciteV1Core(invocation, route.plugin(), stage.input, EMPTY, null, null,
                null, directory, admission, false, stage);
    }

    static boolean validSlot(int slot) { return slot >= 0 && slot < 9; }

    static byte[] frame(long player, int old, int next) {
        // These three inserts use the pinned String JavaHashMap's bucket order and insertion ties.
        var fields = new HashMap<String, NbtCodec.Tag>();
        fields.put("old_slot", new IntTag(old));
        fields.put("new_slot", new IntTag(next));
        fields.put("player", new LongTag(player));
        try { return writeNetwork(new CompoundTag(fields)); }
        catch (IOException impossible) { throw new IllegalStateException("bounded slot frame", impossible); }
    }

    private static Observation invoke(CalciteV1Core core, CalciteV1.ContextToken token, Step step, int inputLength) {
        return switch (step) {
            case ReadInput ignored -> {
                byte[] bytes = new byte[inputLength];
                int result = core.dispatch(6, token, bytes, 0, bytes.length);
                yield new Observation(result, result < 0 ? EMPTY : bytes);
            }
            case ReadCancellation ignored -> new Observation(core.dispatch(76, token, EMPTY), EMPTY);
            case SetCancellation write -> new Observation(core.dispatch(75, token, EMPTY, write.raw()), EMPTY);
            case WriteField write -> {
                var key = write.name().getBytes(StandardCharsets.UTF_8);
                yield new Observation(core.dispatch(77, token, key, 0, key.length, 0, 0), EMPTY);
            }
        };
    }

    static final class Stage implements CalciteV1Core.EventState {
        private final byte[] input;
        private final boolean writable;
        private boolean cancelled;

        Stage(byte[] input, boolean initial, boolean writable) {
            this.input = input;
            this.cancelled = initial;
            this.writable = writable;
        }

        @Override public byte[] input() { return input; }
        @Override public int cancelled() { return cancelled ? 1 : 0; }
        @Override public boolean canCancel() { return writable; }
        @Override public int cancel(boolean requested) {
            if (!canCancel()) return -10;
            cancelled = requested;
            return CalciteV1.OK;
        }
        @Override public int set(String name, byte[] memory, long pointer, long length) {
            return switch (name) {
                case "old_slot", "new_slot", "player" -> -10;
                default -> -9;
            };
        }
    }
}
