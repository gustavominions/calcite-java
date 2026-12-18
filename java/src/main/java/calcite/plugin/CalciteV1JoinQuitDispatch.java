package calcite.plugin;

import calcite.runtime.RegionScheduler;
import calcite.wire.NbtCodec;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Deterministic detached rehearsal of an already-selected join/quit route; no plugin loader. */
public final class CalciteV1JoinQuitDispatch {
    private static final byte[] MESSAGE = "message".getBytes(StandardCharsets.UTF_8);
    private static final int MAX_WRITES = 32_768, MAX_REPLIES = 4096, MAX_EDIT_BYTES = 1_048_576,
            MAX_TRANSCRIPT_BYTES = 16 * 1_048_576;
    private CalciteV1JoinQuitDispatch() {}

    public enum End { RETURNED, FAULT, FAULT_DISABLED, SKIPPED }

    /** Trusted response data, not guest bytecode or a callback; edits are raw V1 message-field values. */
    public record Reply(CalciteV1EventRegistration.Route route, CalciteV1.Invocation invocation,
                        End end, int status, List<byte[]> messageWrites) {
        public Reply {
            Objects.requireNonNull(route);
            Objects.requireNonNull(invocation);
            Objects.requireNonNull(end);
            if (end != End.RETURNED && (!messageWrites.isEmpty() || status != 0))
                throw new IllegalArgumentException("nonreturning response cannot contain staged fields or status");
            if (messageWrites.size() > MAX_WRITES) throw new IllegalArgumentException("too many replayed edits");
            long bytes = 0;
            var copy = new ArrayList<byte[]>();
            for (byte[] value : messageWrites) {
                bytes += value.length;
                if (value.length > MAX_EDIT_BYTES || bytes > MAX_TRANSCRIPT_BYTES)
                    throw new IllegalArgumentException("replayed edit exceeds data bound");
                copy.add(value.clone());
            }
            messageWrites = List.copyOf(copy);
        }
        @Override public List<byte[]> messageWrites() {
            return messageWrites.stream().map(byte[]::clone).toList();
        }
    }

    public record Visit(CalciteV1EventRegistration.Route route, End end, int status,
                        byte[] input, List<Integer> writeStatuses) {
        public Visit {
            input = input.clone();
            writeStatuses = List.copyOf(writeStatuses);
        }
        @Override public byte[] input() { return input.clone(); }
    }

    /** Optional empty + changed means suppress; neither cancellation nor broadcasting is performed. */
    public record Outcome(boolean changed, Optional<NbtCodec.Tag> message, boolean disabled,
                          boolean skipped, List<Visit> visits) {
        public Outcome { visits = List.copyOf(visits); }
    }

    /**
     * Replays a bounded set of trusted replies against owner-bound readonly snapshots.
     * Replies may be supplied in any order, but must cover the exact selected routes once.
     * A later route of a disabled plugin is ignored, as with the original host's disabled guard.
     */
    public static Outcome replay(RegionScheduler.Turn<?> turn, CalciteV1ChunkView.World world,
                                 CalciteV1PlayerView directory, long subject, CalciteV1JoinQuit.Event event,
                                 NbtCodec.Tag original, List<CalciteV1EventRegistration.Plan> loadOrder,
                                 String onlyPlugin, List<Reply> replies) {
        Objects.requireNonNull(event);
        loadOrder = List.copyOf(loadOrder);
        replies = List.copyOf(replies);
        var region = CalciteV1AdmissionView.Region.forTurn(turn, world);
        var player = Objects.requireNonNull(directory).session(CalciteV1.Scope.REGION.code(), subject);
        if (player == null || !region.owns(player) || player.departing() != (event == CalciteV1JoinQuit.Event.QUIT))
            throw new IllegalArgumentException("join/quit subject not lent by this owning region");

        if (replies.size() > MAX_REPLIES) throw new IllegalArgumentException("too many replayed responses");
        var plans = new HashMap<String, CalciteV1EventRegistration.Plan>();
        for (var plan : loadOrder) plans.put(plan.plugin(), plan);
        var routes = CalciteV1EventRegistration.joinQuitRoutes(event, loadOrder).stream()
                .filter(route -> onlyPlugin == null || route.plugin().equals(onlyPlugin)).toList();
        var tokens = new HashSet<Long>();
        var byRoute = new HashMap<CalciteV1EventRegistration.Route, Reply>();
        long totalBytes = 0;
        for (var reply : replies) {
            for (byte[] edit : reply.messageWrites) totalBytes += edit.length;
            if (totalBytes > MAX_TRANSCRIPT_BYTES) throw new IllegalArgumentException("response transcript exceeds data bound");
            var token = reply.invocation().token();
            if (token.raw() == 0 || token.inLoad() || token.scope() != CalciteV1.Scope.REGION.code()
                    || !tokens.add(token.raw()) || byRoute.putIfAbsent(reply.route(), reply) != null)
                throw new IllegalArgumentException("duplicate reply or invalid invocation token");
        }
        if (!byRoute.keySet().equals(new HashSet<>(routes)))
            throw new IllegalArgumentException("response transcript does not match selected routes");

        var disabledPlugins = new HashSet<String>();
        var visits = new ArrayList<Visit>();
        NbtCodec.Tag current = original;
        boolean changed = false, skipped = false;
        for (var route : routes) {
            if (disabledPlugins.contains(route.plugin())) continue;
            var reply = byRoute.get(route);
            if (reply.end() == End.SKIPPED) {
                skipped = true;
                visits.add(new Visit(route, reply.end(), 0, new byte[0], List.of()));
                continue;
            }
            byte[] input = CalciteV1JoinQuit.input(subject, current);
            totalBytes += input.length;
            if (totalBytes > MAX_TRANSCRIPT_BYTES) throw new IllegalArgumentException("response transcript exceeds data bound");
            if (reply.end() == End.FAULT_DISABLED) disabledPlugins.add(route.plugin());
            if (reply.end() != End.RETURNED) {
                visits.add(new Visit(route, reply.end(), 0, input, List.of()));
                continue;
            }
            var status = new ArrayList<Integer>();
            var invocation = reply.invocation();
            var token = invocation.token();
            int mask = plans.get(route.plugin()).eventMasks().get((long) event.id);
            var result = CalciteV1JoinQuit.lendEditable(turn, world, directory, subject, event, route.priority(),
                    mask, current, invocation, route.plugin(), CalciteV1JoinQuit.plainText(), (call, core) -> {
                        if (call.target() != route.target() || call.inputLength() != input.length)
                            throw new IllegalStateException("internal route or frame mismatch");
                        for (byte[] edit : reply.messageWrites) {
                            byte[] memory = new byte[MESSAGE.length + edit.length];
                            System.arraycopy(MESSAGE, 0, memory, 0, MESSAGE.length);
                            System.arraycopy(edit, 0, memory, MESSAGE.length, edit.length);
                            status.add(core.dispatch(77, token, memory, 0, MESSAGE.length, MESSAGE.length, edit.length));
                        }
                        return reply.status();
                    });
            visits.add(new Visit(route, reply.end(), result.status(), input, status));
            if (result.changed()) {
                changed = true;
                current = result.message().orElse(null);
            }
        }
        return new Outcome(changed, Optional.ofNullable(current), !disabledPlugins.isEmpty(), skipped, visits);
    }
}
