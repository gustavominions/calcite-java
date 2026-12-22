package calcite.plugin;

import calcite.runtime.RegionScheduler;
import calcite.wire.NbtCodec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import static calcite.wire.NbtCodec.*;

/** Detached movement-event proof. No plugin execution, motion simulation or player correction. */
public final class CalciteV1MovementDispatch {
    private static final int MAX_REPLIES = 4096, MAX_OPS = 1024, MAX_TOTAL_OPS = 32_768, MAX_FIELD = 64;
    private CalciteV1MovementDispatch() {}

    public enum Event {
        MOVE(50), MOVE_BLOCK(6);
        final int id;
        Event(int id) { this.id = id; }
    }

    public enum End { RETURNED, SKIPPED, FAULT, FAULT_DISABLED }

    /**
     * A destination that the caller already accepted in the simulation. Angles must be the
     * caller's final normalized yaw/pitch, not unvalidated packet fields. Look-only packets
     * set positionPacket=false; server-driven movement is not an input to this adapter.
     */
    public record AcceptedMove(double x, double y, double z, float yaw, float pitch, boolean positionPacket) {
        public AcceptedMove {
            floor(x); floor(y); floor(z);
            if (!Float.isFinite(yaw) || !Float.isFinite(pitch)) throw new IllegalArgumentException("nonfinite rotation");
        }
    }

    public sealed interface Operation permits Inspect, Cancel, WriteField {}
    public record Inspect() implements Operation {}
    /** Raw V1 boolean permits negative testing of malformed values. */
    public record Cancel(long value) implements Operation {}
    /** Both events' fields are immutable; this only needs a key, not a value. */
    public record WriteField(String field) implements Operation {
        public WriteField {
            if (Objects.requireNonNull(field).length() > MAX_FIELD) throw new IllegalArgumentException("field too long");
        }
    }

    public record Reply(CalciteV1EventRegistration.Route route, CalciteV1.Invocation invocation,
                        End end, int status, List<Operation> operations) {
        public Reply {
            Objects.requireNonNull(route);
            Objects.requireNonNull(invocation);
            Objects.requireNonNull(end);
            if (operations.size() > MAX_OPS || (end != End.RETURNED && (status != 0 || !operations.isEmpty())))
                throw new IllegalArgumentException("invalid movement reply");
            operations = List.copyOf(operations);
        }
    }

    public record Visit(CalciteV1EventRegistration.Route route, End end, int status,
                        boolean initialCancellation, byte[] input, List<Integer> results) {
        public Visit { input = input.clone(); results = List.copyOf(results); }
        @Override public byte[] input() { return input.clone(); }
    }

    /** MOVE would restore position and facing; MOVE_BLOCK would keep facing. No correction is applied here. */
    public record Outcome(Optional<Event> cancelledBy, boolean skipped, boolean disabled, List<Visit> visits) {
        public Outcome { visits = List.copyOf(visits); }
    }

    public static List<CalciteV1EventRegistration.Route> routes(Event event, List<CalciteV1EventRegistration.Plan> plans) {
        if (plans.size() > MAX_REPLIES) throw new IllegalArgumentException("too many committed plans");
        return CalciteV1EventRegistration.builtInRoutes(Objects.requireNonNull(event).id, plans);
    }

    /**
     * Replay replies for every potentially selected route, including routes that may be
     * bypassed once MOVE cancels or a plugin is disabled. Only this actor's live player is
     * admitted. This trusted adapter never creates an invocation or attaches a real guest.
     */
    public static Outcome replay(RegionScheduler.Turn<?> turn, CalciteV1ChunkView.World world,
                                 CalciteV1PlayerView directory, long subject, AcceptedMove to,
                                 List<CalciteV1EventRegistration.Plan> loadOrder, List<Reply> replies) {
        if (loadOrder.size() > MAX_REPLIES || replies.size() > MAX_REPLIES)
            throw new IllegalArgumentException("movement transcript exceeds route bound");
        loadOrder = List.copyOf(loadOrder);
        replies = List.copyOf(replies);
        var region = CalciteV1AdmissionView.Region.forTurn(turn, world);
        var from = Objects.requireNonNull(directory).session(CalciteV1.Scope.REGION.code(), subject);
        if (from == null || from.departing() || !region.owns(from))
            throw new IllegalArgumentException("movement subject not lent by this owning region");

        int[] src = block(from.x(), from.y(), from.z());
        int[] dst = block(to.x(), to.y(), to.z());
        boolean changedPosition = from.x() != to.x() || from.y() != to.y() || from.z() != to.z();
        if (!Float.isFinite(from.yaw()) || !Float.isFinite(from.pitch()) || (!to.positionPacket() && changedPosition))
            throw new IllegalArgumentException("invalid movement snapshot");
        var moveRoutes = changedPosition || from.yaw() != to.yaw() || from.pitch() != to.pitch()
                ? routes(Event.MOVE, loadOrder) : List.<CalciteV1EventRegistration.Route>of();
        var blockRoutes = to.positionPacket() && !java.util.Arrays.equals(src, dst)
                ? routes(Event.MOVE_BLOCK, loadOrder) : List.<CalciteV1EventRegistration.Route>of();
        if (moveRoutes.size() + blockRoutes.size() > MAX_REPLIES)
            throw new IllegalArgumentException("movement transcript exceeds route bound");

        var required = new HashSet<>(moveRoutes);
        required.addAll(blockRoutes);
        var byRoute = new HashMap<CalciteV1EventRegistration.Route, Reply>();
        var tokens = new HashSet<Long>();
        int ops = 0;
        for (Reply reply : replies) {
            ops += reply.operations().size();
            var token = reply.invocation().token();
            if (ops > MAX_TOTAL_OPS || token.raw() == 0 || token.inLoad()
                    || token.scope() != CalciteV1.Scope.REGION.code() || !tokens.add(token.raw())
                    || byRoute.putIfAbsent(reply.route(), reply) != null)
                throw new IllegalArgumentException("invalid movement response transcript");
        }
        if (!byRoute.keySet().equals(required)) throw new IllegalArgumentException("movement replies do not cover selected routes");

        var admission = new CalciteV1AdmissionView(region, null);
        var visits = new ArrayList<Visit>();
        var disabled = new HashSet<String>();
        boolean skipped = false;
        for (Event event : Event.values()) { // MOVE takes precedence over MOVE_BLOCK
            var selected = event == Event.MOVE ? moveRoutes : blockRoutes;
            if (selected.isEmpty()) continue;
            byte[] input = frame(event, subject, from, to, src, dst);
            boolean cancelled = false, unjudged = false;
            for (var route : selected) {
                if (disabled.contains(route.plugin())) continue;
                var reply = byRoute.get(route);
                boolean writable = route.priority() != CalciteV1JoinQuit.Priority.OBSERVE;
                if (reply.end() == End.SKIPPED) {
                    skipped = true;
                    unjudged |= writable; // announced after all replies, not seen by later routes
                    visits.add(new Visit(route, reply.end(), 0, cancelled, new byte[0], List.of()));
                    continue;
                }
                var results = new ArrayList<Integer>();
                boolean initial = cancelled;
                if (reply.end() == End.FAULT_DISABLED) disabled.add(route.plugin());
                if (reply.end() == End.RETURNED) {
                    var effect = new State(event, input, writable, cancelled);
                    try (var core = new CalciteV1Core(reply.invocation(), route.plugin(), input, new byte[0], null,
                            null, null, directory, admission, false, effect)) {
                        for (Operation action : reply.operations()) results.add(invoke(core, reply.invocation().token(), action));
                    }
                    if (reply.status() >= 0) cancelled = effect.value;
                }
                visits.add(new Visit(route, reply.end(), reply.status(), initial, input, results));
            }
            if (cancelled || unjudged) return new Outcome(Optional.of(event), skipped, !disabled.isEmpty(), visits);
        }
        return new Outcome(Optional.empty(), skipped, !disabled.isEmpty(), visits);
    }

    private static int invoke(CalciteV1Core core, CalciteV1.ContextToken token, Operation action) {
        return switch (action) {
            case Inspect ignored -> core.dispatch(76, token, new byte[0]);
            case Cancel c -> core.dispatch(75, token, new byte[0], c.value());
            case WriteField write -> {
                byte[] key = write.field().getBytes(StandardCharsets.UTF_8);
                yield core.dispatch(77, token, key, 0, key.length, 0, 0);
            }
        };
    }

    static final class State implements CalciteV1Core.EventState {
        private final Event event;
        private final byte[] input;
        private final boolean writable;
        private boolean value;
        State(Event event, byte[] input, boolean writable, boolean value) {
            this.event = event; this.input = input; this.writable = writable; this.value = value;
        }
        @Override public byte[] input() { return input; }
        @Override public boolean canCancel() { return writable; }
        @Override public int cancel(boolean requested) {
            if (!canCancel()) return -10;
            value = requested;
            return CalciteV1.OK;
        }
        @Override public int cancelled() { return value ? 1 : 0; }
        @Override public int set(String name, byte[] memory, long ptr, long length) {
            return switch (name) {
                case "player", "from", "to" -> -10;
                case "from_yaw", "from_pitch", "to_yaw", "to_pitch" -> event == Event.MOVE ? -10 : -9;
                case "cause" -> event == Event.MOVE_BLOCK ? -10 : -9;
                default -> -9;
            };
        }
    }

    /** Frame at the accepted movement check, before the owner snaps to the destination. */
    static byte[] liveFrame(Event event, long subject, calcite.game.AuthoritativeMovement.Proposed move) {
        var from = move.original();
        var to = move.destination();
        var fields = new LinkedHashMap<String, Tag>();
        if (event == Event.MOVE) {
            fields.put("to_yaw", new FloatTag(move.facing().yaw()));
            fields.put("from_pitch", new FloatTag(from.facing().pitch()));
            fields.put("to_pitch", new FloatTag(move.facing().pitch()));
            fields.put("from", position(from.position().x(), from.position().y(), from.position().z()));
            fields.put("to", position(to.x(), to.y(), to.z()));
        } else {
            fields.put("cause", new IntTag(0));
            fields.put("from", new IntArrayTag(block(from.position().x(), from.position().y(), from.position().z())));
            fields.put("to", new IntArrayTag(block(to.x(), to.y(), to.z())));
        }
        fields.put("player", new LongTag(subject));
        if (event == Event.MOVE) fields.put("from_yaw", new FloatTag(from.facing().yaw()));
        try { return writeNetwork(new CompoundTag(fields)); }
        catch (IOException impossible) { throw new IllegalStateException("fixed movement frame", impossible); }
    }

    static CalciteV1Core.EventState liveState(Event event, byte[] input, boolean writable, boolean cancelled) {
        return new State(event, input, writable, cancelled);
    }

    private static int floor(double v) {
        double floored = Math.floor(v);
        if (!Double.isFinite(v) || floored < Integer.MIN_VALUE || floored > Integer.MAX_VALUE)
            throw new IllegalArgumentException("movement outside finite block coordinates");
        return (int) floored;
    }

    private static int[] block(double x, double y, double z) { return new int[]{floor(x), floor(y), floor(z)}; }
    private static Tag position(double x, double y, double z) {
        return new ListTag(6, List.of(new DoubleTag(x), new DoubleTag(y), new DoubleTag(z)));
    }

    private static byte[] frame(Event event, long subject, CalciteV1PlayerView.Player from, AcceptedMove to,
                                int[] src, int[] dst) {
        // Original JavaHashMap traversal: bucket order, then insertion within a bucket.
        var fields = new LinkedHashMap<String, Tag>();
        if (event == Event.MOVE) {
            fields.put("to_yaw", new FloatTag(to.yaw()));
            fields.put("from_pitch", new FloatTag(from.pitch()));
            fields.put("to_pitch", new FloatTag(to.pitch()));
            fields.put("from", position(from.x(), from.y(), from.z()));
            fields.put("to", position(to.x(), to.y(), to.z()));
        } else {
            fields.put("cause", new IntTag(0)); // MOVE_CAUSE_WALK
            fields.put("from", new IntArrayTag(src));
            fields.put("to", new IntArrayTag(dst));
        }
        fields.put("player", new LongTag(subject));
        if (event == Event.MOVE) fields.put("from_yaw", new FloatTag(from.yaw()));
        try { return NbtCodec.writeNetwork(new CompoundTag(fields)); }
        catch (IOException impossible) { throw new IllegalStateException("fixed-size movement frame", impossible); }
    }
}
