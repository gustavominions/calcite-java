package calcite.plugin;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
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
    private static final int LAST_REGION_SERIAL = 0xff_fffe, MAX_FIXTURE_TASKS = 64;
    private final Thread owner = Thread.currentThread();
    private final String plugin;
    private final UUID player;
    private final int limit;
    private final Map<Integer, Integer> serials = new HashMap<>();
    private final Map<Integer, List<Draft>> queued = new TreeMap<>(Integer::compareUnsigned);
    private final Map<Long, byte[]> captures = new HashMap<>();
    private Snapshot schedule = new Snapshot(Map.of());
    private Owners lifetime = new Owners(Map.of(), Map.of());
    private Binding binding;
    private int tokenSerial;
    private long order;
    private boolean busy;

    record Binding(long handle, int region) {
        Binding {
            if (!new CalciteV1.Handle(handle).isKind(PLAYER_KIND))
                throw new IllegalArgumentException("not a player handle");
        }
    }
    record Delivery(int kind, long target, int inputLength, int region, long sessionHandle) {}
    private record Draft(long id, long due, int period, int callback, byte[] captures) {}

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
        var next = CalciteV1TaskInvalidation.publish(lifetime, Map.of(player, current.handle()), Set.of(), Set.of());
        lifetime = next.next();
        if (next.ended().contains(player)) discardPlayerTasks();
        binding = current;
    }

    void finishQuit(long handle) {
        requireIdle();
        var next = CalciteV1TaskInvalidation.finishQuit(lifetime, new Session(player, handle));
        lifetime = next.next();
        if (next.ended().contains(player)) {
            discardPlayerTasks();
            binding = null;
        }
    }

    int lend(long tick, FixtureCode code) {
        requireIdle();
        Objects.requireNonNull(code);
        if (binding == null) throw new IllegalStateException("no synthetic owner");
        var at = binding;
        var draft = new ArrayList<Draft>();
        var ctx = context();
        busy = true;
        try (var core = CalciteV1Core.taskLoan(invocation(ctx), plugin,
                (kind, key, delay, period, callback, memory, ptr, length) ->
                        reserve(draft, at, tick, kind, key, delay, period, callback, memory, ptr, length))) {
            int status = code.call(ctx, core);
            if (status >= 0 && !draft.isEmpty())
                queued.computeIfAbsent(at.region(), ignored -> new ArrayList<>()).addAll(draft);
            return status;
        } finally {
            busy = false;
        }
    }

    /** Commits inert regional proposals in unsigned region and submission order. */
    List<Long> barrier() {
        requireIdle();
        var next = new HashMap<>(schedule.tasks());
        var dropped = new ArrayList<Long>();
        for (var rows : queued.values()) {
            for (var task : rows) {
                if (next.size() >= limit) {
                    dropped.add(task.id());
                    continue;
                }
                next.put(task.id(), new Task(task.id(), ++order, task.due(), task.period(), task.callback(), Optional.of(player)));
                captures.put(task.id(), task.captures());
            }
        }
        queued.clear();
        schedule = new Snapshot(next);
        return List.copyOf(dropped);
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

    private ScheduledTask reserve(List<Draft> drafts, Binding at, long tick, int kind, long key,
                                  int delay, int period, int callback, byte[] memory, long ptr, long length) {
        if (kind != PLAYER) return new ScheduledTask(CalciteV1.UNSUPPORTED, 0);
        if (!new CalciteV1.Handle(key).isKind(PLAYER_KIND)) return new ScheduledTask(BAD_HANDLE, 0);
        if (key != at.handle()) return new ScheduledTask(STALE_HANDLE, 0);
        var pending = queued.get(at.region());
        int serial = serials.getOrDefault(at.region(), 0);
        if (length > CalciteV1GlobalTasks.MAX_CAPTURE_BYTES || serial == LAST_REGION_SERIAL
                || schedule.tasks().size() + (pending == null ? 0 : pending.size()) + drafts.size() >= limit)
            return new ScheduledTask(BAD_ARGUMENT, 0);
        serials.put(at.region(), ++serial);
        long id = ((long) serial << 32) | Integer.toUnsignedLong(at.region());
        byte[] copy = length == 0 ? new byte[0] : Arrays.copyOfRange(memory, (int) ptr, (int) (ptr + length));
        drafts.add(new Draft(id, tick + Math.max(1, Integer.toUnsignedLong(delay)), period, callback, copy));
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

    private void discardPlayerTasks() {
        // All rows of this deliberately single-player rehearsal follow that player.
        queued.clear();
        captures.clear();
        schedule = new Snapshot(Map.of());
    }

    private void requireIdle() {
        if (owner != Thread.currentThread() || busy)
            throw new IllegalStateException("fixture task owner not idle on this thread");
    }
}
