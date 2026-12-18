package calcite.plugin;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

import calcite.plugin.CalciteV1Core.ScheduledTask;
import calcite.plugin.CalciteV1PlayerTaskReadiness.Snapshot;
import calcite.plugin.CalciteV1PlayerTaskReadiness.Task;
import calcite.plugin.CalciteV1TaskInvalidation.Owners;
import calcite.plugin.CalciteV1TaskInvalidation.Session;

/**
 * Explicit detached route for one synthetic player and plugin; unused by any server entry,
 * service or Wasm profile. The caller supplies only trusted fixture code and session facts.
 */
final class CalciteV1TaskRehearsal {
    private static final int BAD_ARGUMENT = -1, BAD_HANDLE = -2, STALE_HANDLE = -3;
    private static final int PLAYER = 1, PLAYER_KIND = 1, TASK_KIND = 7, CALL_KIND_TASK = 2;
    private static final int LOG_WARN = 3;
    private static final int LAST_REGION_SERIAL = 0xff_fffe, MAX_FIXTURE_TASKS = 64;
    private final Thread owner = Thread.currentThread();
    private final String plugin;
    private final UUID player;
    private final int limit;
    private final Map<Integer, Integer> serials = new HashMap<>();
    private final Map<Integer, List<Draft>> queued = new TreeMap<>(Integer::compareUnsigned);
    private final Map<Long, byte[]> captures = new HashMap<>();
    // Original committed regional cancellations stop take immediately, but ready lists the row
    // and its quota slot remains occupied until the barrier.
    private final Map<Integer, Set<Long>> canceled = new HashMap<>();
    private Snapshot schedule = new Snapshot(Map.of());
    private Owners lifetime = new Owners(Map.of(), Map.of());
    private Binding binding;
    private int tokenSerial;
    private long order;
    private boolean busy;
    private boolean revoked;

    record Binding(long handle, int region) {
        Binding {
            if (!new CalciteV1.Handle(handle).isKind(PLAYER_KIND))
                throw new IllegalArgumentException("not a player handle");
        }
    }
    record Delivery(int kind, long target, int inputLength, int region, long sessionHandle) {}
    record BarrierWarning(String plugin, long id) {
        long handle() {
            return CalciteV1.Handle.make(TASK_KIND, id, (int)(id >>> 32) + 1).raw();
        }

        CalciteV1Core.Log log() {
            return new CalciteV1Core.Log(LOG_WARN,
                    "Task " + Long.toUnsignedString(handle()) + " rejected at the barrier: plugin task limit reached");
        }
    }
    private record Draft(long id, long due, int period, int callback, byte[] captures, long session) {}
    private static final class Batch {
        final List<Draft> pending = new ArrayList<>();
        final Map<Long, Integer> cancellations = new HashMap<>();
    }

    interface FixtureCode {
        int call(CalciteV1.ContextToken ctx, CalciteV1Core core);
    }

    interface TaskCode {
        int call(Delivery delivery, CalciteV1.ContextToken ctx, CalciteV1Core core);
    }

    CalciteV1TaskRehearsal(String plugin, UUID syntheticPlayer, int limit) {
        if (limit < 1 || limit > MAX_FIXTURE_TASKS) throw new IllegalArgumentException("fixture quota");
        this.plugin = Objects.requireNonNull(plugin);
        player = Objects.requireNonNull(syntheticPlayer);
        this.limit = limit;
    }

    void publish(Binding current) {
        requireIdle();
        requireEnabled();
        var next = CalciteV1TaskInvalidation.publish(lifetime, Map.of(player, current.handle()), Set.of(), Set.of());
        lifetime = next.next();
        if (next.ended().contains(player)) discardTasks();
        binding = current;
    }

    void finishQuit(long handle) {
        requireIdle();
        if (revoked) return;
        var next = CalciteV1TaskInvalidation.finishQuit(lifetime, new Session(player, handle));
        lifetime = next.next();
        if (next.ended().contains(player)) {
            discardTasks();
            binding = null;
        }
    }

    int lend(long tick, FixtureCode code) {
        return lend(tick, new byte[0], code);
    }

    int lend(long tick, byte[] input, FixtureCode code) {
        requireIdle();
        requireEnabled();
        Objects.requireNonNull(code);
        if (binding == null) throw new IllegalStateException("no synthetic owner");
        var at = binding;
        var batch = new Batch();
        var ctx = context();
        busy = true;
        try (var core = CalciteV1Core.taskLoan(invocation(ctx), plugin, input, new CalciteV1Core.TaskRecords() {
            @Override public ScheduledTask schedule(int kind, long key, int delay, int period, int callback,
                                                    byte[] memory, long ptr, long length) {
                return reserve(batch, at, tick, kind, key, delay, period, callback, memory, ptr, length);
            }

            @Override public int cancel(CalciteV1.Handle task) { return stageCancel(batch, at, task); }
        })) {
            int status = code.call(ctx, core);
            if (status >= 0) accept(batch, at.region());
            return status;
        } finally {
            busy = false;
        }
    }

    /**
     * Retires this single plugin between loans. Unlike a player quit, a new owner snapshot
     * cannot reopen the lane. Ready IDs and accepted provisional rows both lose authority.
     */
    void revokePlugin() {
        requireIdle();
        if (revoked) return;
        revoked = true;
        discardTasks();
        lifetime = new Owners(Map.of(), Map.of());
        binding = null;
    }

    /** Commits inert regional proposals in unsigned region and submission order. */
    List<Long> barrier() {
        return settleBarrier().stream().map(BarrierWarning::id).toList();
    }

    /** Returns the owner warnings for provisional tasks lost to the shared quota this barrier. */
    List<BarrierWarning> settleBarrier() {
        requireIdle();
        var next = new HashMap<>(schedule.tasks());
        for (var ids : canceled.values()) {
            for (long id : ids) {
                next.remove(id);
                captures.remove(id);
            }
        }
        canceled.clear();
        var warnings = new ArrayList<BarrierWarning>();
        for (var rows : queued.values()) {
            for (var task : rows) {
                if (next.size() >= limit) {
                    warnings.add(new BarrierWarning(plugin, task.id()));
                    continue;
                }
                next.put(task.id(), new Task(task.id(), ++order, task.due(), task.period(), task.callback(), Optional.of(player)));
                captures.put(task.id(), task.captures());
            }
        }
        queued.clear();
        schedule = new Snapshot(next);
        return List.copyOf(warnings);
    }

    List<Long> ready(long tick, boolean configuring) {
        requireIdle();
        var prepared = CalciteV1PlayerTaskReadiness.readyForPlay(schedule, tick, awaiting(configuring));
        schedule = prepared.next();
        return prepared.ready().stream().map(CalciteV1PlayerTaskReadiness.Ready::id).toList();
    }

    Optional<Integer> take(long tick, long id, boolean configuring, TaskCode code) {
        requireIdle();
        Objects.requireNonNull(code);
        if (binding == null) return Optional.empty();
        boolean canceledInAnyRegion = canceled.values().stream().anyMatch(ids -> ids.contains(id));
        if (canceledInAnyRegion && !configuring) return Optional.empty();
        // Original take_for_play applies Configuration's repeat postponement before take_due
        // tests cancellations. With configuring=true this single player's row cannot fire.
        var prepared = CalciteV1PlayerTaskReadiness.takeForPlay(schedule, tick, id, awaiting(configuring));
        schedule = prepared.next();
        var firing = prepared.firing();
        if (firing.isEmpty()) return Optional.empty();
        byte[] input = captures.get(id);
        if (!schedule.tasks().containsKey(id)) captures.remove(id);
        var d = new Delivery(CALL_KIND_TASK, Integer.toUnsignedLong(firing.get().callbackBits()), input.length,
                binding.region(), binding.handle());
        var ctx = context();
        busy = true;
        // Rehearsal deliveries have no task binding and no mutation capabilities.
        try (var core = new CalciteV1Core(invocation(ctx), plugin, input)) {
            return Optional.of(code.call(d, ctx, core));
        } finally {
            busy = false;
        }
    }

    private int stageCancel(Batch batch, Binding at, CalciteV1.Handle handle) {
        long id = (Integer.toUnsignedLong(handle.generation() - 1) << 32) | handle.index();
        if (batch.pending.removeIf(task -> task.id() == id)) return CalciteV1.OK;
        if (batch.cancellations.containsKey(id)) return STALE_HANDLE;
        if (schedule.tasks().containsKey(id)) {
            var local = canceled.get(at.region());
            if (local != null && local.contains(id)) return STALE_HANDLE;
            batch.cancellations.put(id, at.region());
            return CalciteV1.OK;
        }

        // The low word is the issuing region. Across regions, the same guarded player session
        // must still own the pending task. This rehearsal has only one plugin and one full UUID.
        int origin = (int) id;
        var rows = queued.get(origin);
        if (rows != null) {
            for (var draft : rows) {
                if (draft.id() == id && (at.region() == origin || draft.session() == at.handle())) {
                    batch.cancellations.put(id, origin);
                    return CalciteV1.OK;
                }
            }
        }
        return STALE_HANDLE;
    }

    private void accept(Batch batch, int region) {
        for (var entry : batch.cancellations.entrySet()) {
            long id = entry.getKey();
            int source = entry.getValue();
            var rows = queued.get(source);
            if (rows != null && rows.removeIf(task -> task.id() == id)) continue;
            if (schedule.tasks().containsKey(id))
                canceled.computeIfAbsent(source, ignored -> new HashSet<>()).add(id);
        }
        if (!batch.pending.isEmpty())
            queued.computeIfAbsent(region, ignored -> new ArrayList<>()).addAll(batch.pending);
    }

    private ScheduledTask reserve(Batch batch, Binding at, long tick, int kind, long key,
                                  int delay, int period, int callback, byte[] memory, long ptr, long length) {
        if (kind != PLAYER) return new ScheduledTask(CalciteV1.UNSUPPORTED, 0);
        if (!new CalciteV1.Handle(key).isKind(PLAYER_KIND)) return new ScheduledTask(BAD_HANDLE, 0);
        if (key != at.handle()) return new ScheduledTask(STALE_HANDLE, 0);
        var pending = queued.get(at.region());
        int serial = serials.getOrDefault(at.region(), 0);
        int occupied = schedule.tasks().size() + batch.pending.size();
        for (long id : batch.cancellations.keySet())
            if (schedule.tasks().containsKey(id)) occupied--;
        if (pending != null)
            for (var row : pending)
                if (!batch.cancellations.containsKey(row.id())) occupied++;
        if (length > CalciteV1GlobalTasks.MAX_CAPTURE_BYTES || serial == LAST_REGION_SERIAL || occupied >= limit)
            return new ScheduledTask(BAD_ARGUMENT, 0);
        serials.put(at.region(), ++serial);
        long id = ((long) serial << 32) | Integer.toUnsignedLong(at.region());
        byte[] copy = length == 0 ? new byte[0] : Arrays.copyOfRange(memory, (int) ptr, (int) (ptr + length));
        batch.pending.add(new Draft(id, tick + Math.max(1, Integer.toUnsignedLong(delay)), period, callback, copy,
                at.handle()));
        return new ScheduledTask(CalciteV1.OK, CalciteV1.Handle.make(TASK_KIND, id, serial + 1).raw());
    }

    private Set<UUID> awaiting(boolean configuring) { return configuring ? Set.of(player) : Set.of(); }

    private CalciteV1.ContextToken context() {
        if (tokenSerial == 0xff_ffff) throw new IllegalStateException("fixture token quota");
        return CalciteV1.ContextToken.make(CalciteV1.Scope.REGION, false, ++tokenSerial, 1);
    }

    private static CalciteV1.Invocation invocation(CalciteV1.ContextToken ctx) {
        return new CalciteV1.Invocation(ctx, 0, 1);
    }

    private void discardTasks() {
        // Every row belongs to both the single plugin and the single player.
        queued.clear();
        canceled.clear();
        captures.clear();
        schedule = new Snapshot(Map.of());
    }

    private void requireEnabled() {
        if (revoked) throw new IllegalStateException("fixture plugin has been revoked");
    }

    private void requireIdle() {
        if (owner != Thread.currentThread() || busy)
            throw new IllegalStateException("fixture task owner not idle on this thread");
    }
}
