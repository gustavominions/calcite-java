package calcite.plugin;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * Detached, single-owner Follows.Global task queue. It returns callback descriptions, not calls.
 * Scheduler IDs are not ABI handles. No server tick, guest, region or ownership route is attached.
 */
public final class CalciteV1GlobalTasks {
    public static final int MAX_TASKS_PER_PLUGIN = 65_536;
    public static final int MAX_CAPTURE_BYTES = 65_536; // original ServiceHost caller boundary
    private static final int BAD_ARGUMENT = -1, NOT_FOUND = -9;
    private static final long LAST_GLOBAL_ID = 0xffff_ffffL;
    private static final Comparator<Task> READY_ORDER = Comparator.comparingLong(Task::due)
            .thenComparingLong(Task::order).thenComparingLong(Task::id);

    private final Thread owner = Thread.currentThread();
    private final int limit;
    private final Map<Long, Task> committed = new TreeMap<>();
    private long nextId = 1;
    private long order;
    private Batch lent;

    private record Task(long id, long order, long due, String plugin, int periodBits, int callbackBits, byte[] captures) {}
    public record Reservation(int status, long id) {}
    public record SavedTask(long id, long order, long due, String plugin, int periodBits, int callbackBits,
                            byte[] captures) {
        public SavedTask {
            Objects.requireNonNull(plugin);
            captures = captures.clone();
        }
        @Override public byte[] captures() { return captures.clone(); }
    }

    public record Snapshot(int perPluginLimit, long nextId, long order, List<SavedTask> tasks) {
        public Snapshot { tasks = List.copyOf(tasks); }
    }

    public record Firing(String plugin, long id, int callbackBits, byte[] captures) {
        public Firing { captures = captures.clone(); }
        @Override public byte[] captures() { return captures.clone(); }
    }

    public CalciteV1GlobalTasks(int perPluginLimit) {
        if (perPluginLimit < 0) throw new IllegalArgumentException("negative task limit");
        limit = Math.min(perPluginLimit, MAX_TASKS_PER_PLUGIN);
    }

    /** Only settled tasks are captured. A lent batch has already spent its reserved IDs. */
    public Snapshot snapshot() {
        requireOwner();
        var rows = new ArrayList<SavedTask>(committed.size());
        for (var task : committed.values()) {
            rows.add(new SavedTask(task.id(), task.order(), task.due(), task.plugin(),
                    task.periodBits(), task.callbackBits(), task.captures()));
        }
        return new Snapshot(limit, nextId, order, rows);
    }

    /** Restore the global-only subset of the original scheduler's allocator and task state. */
    public static Optional<CalciteV1GlobalTasks> restore(Snapshot saved) {
        if (saved.perPluginLimit() < 0 || saved.perPluginLimit() > MAX_TASKS_PER_PLUGIN
                || saved.nextId() < 1 || saved.nextId() > LAST_GLOBAL_ID + 1
                || saved.order() != saved.nextId() - 1
                || (saved.perPluginLimit() == 0 && saved.order() != 0)) return Optional.empty();

        var restored = new CalciteV1GlobalTasks(saved.perPluginLimit());
        var counts = new HashMap<String, Integer>();
        for (var task : saved.tasks()) {
            // With no regional submissions, each issued global ID consumes exactly its own order.
            if (task.id() < 1 || task.id() >= saved.nextId() || task.order() != task.id()
                    || restored.committed.containsKey(task.id())
                    || counts.merge(task.plugin(), 1, Integer::sum) > saved.perPluginLimit()) return Optional.empty();
            restored.committed.put(task.id(), new Task(task.id(), task.order(), task.due(), task.plugin(),
                    task.periodBits(), task.callbackBits(), task.captures()));
        }
        restored.nextId = saved.nextId();
        restored.order = saved.order();
        return Optional.of(restored);
    }

    /** Begin a detached global owner turn. Closing without acceptance drops its effects, not its IDs. */
    public Batch begin(String plugin, long tick) {
        requireIdle();
        lent = new Batch(Objects.requireNonNull(plugin), tick);
        return lent;
    }

    /** Snapshot of the due IDs; reading it neither removes nor advances a task. */
    public List<Long> ready(long tick) {
        requireIdle();
        var due = new ArrayList<Task>();
        for (Task task : committed.values())
            if (task.due() <= tick) due.add(task);
        due.sort(READY_ORDER);
        return due.stream().map(Task::id).toList();
    }

    /** Drop a stopped plugin's tasks before its callback targets are released. */
    public void forgetPlugin(String plugin) {
        requireIdle();
        Objects.requireNonNull(plugin);
        committed.values().removeIf(task -> task.plugin().equals(plugin));
    }

    /** Takes one description. An overdue repeat is scheduled from this tick, without catch-up. */
    public Optional<Firing> takeDue(long tick, long id) {
        return takeDue(tick,id,plugin->true);
    }

    /** Native take_due/put_back at the actual no-entry budget cut. Retain a one-shot
     * unchanged if its recipient has no tick time; repeat's next due still advances.
     * The predicate must only examine the current owner, never run a callback. */
    Optional<Firing> takeDue(long tick,long id,java.util.function.Predicate<String> canEnter){
        requireIdle();
        var task = committed.get(id);
        if (task == null || task.due() > tick) return Optional.empty();
        long period = Integer.toUnsignedLong(task.periodBits());
        boolean entering=canEnter.test(task.plugin());
        if(!entering&&period==0)return Optional.empty(); // native put_back preserves due, ID and order
        var firing = entering?new Firing(task.plugin(), task.id(), task.callbackBits(), task.captures()):null;
        if (period == 0) committed.remove(id);
        else committed.put(id, new Task(id, task.order(), tick + period, task.plugin(),
                task.periodBits(), task.callbackBits(), task.captures()));
        return Optional.ofNullable(firing);
    }

    public final class Batch implements AutoCloseable {
        private final String plugin;
        private final long tick;
        private final Map<Long, Task> pending = new LinkedHashMap<>();
        private final Set<Long> canceled = new HashSet<>();

        private Batch(String plugin, long tick) {
            this.plugin = plugin;
            this.tick = tick;
        }

        /** Delay, period and callback are unsigned i32 carriers. Delay zero means one tick. */
        public Reservation schedule(int delayBits, int periodBits, int callbackBits, byte[] captures) {
            requireLoan(this);
            Objects.requireNonNull(captures);
            if (captures.length > MAX_CAPTURE_BYTES) return new Reservation(BAD_ARGUMENT, 0);
            long active = pending.size() - (long) canceled.size();
            for (var task : committed.values())
                if (task.plugin().equals(plugin)) active++;
            if (active >= limit || nextId > LAST_GLOBAL_ID) return new Reservation(BAD_ARGUMENT, 0);
            long id = nextId++;
            long due = tick + Math.max(1, Integer.toUnsignedLong(delayBits));
            pending.put(id, new Task(id, ++order, due, plugin, periodBits, callbackBits, captures.clone()));
            return new Reservation(CalciteV1.OK, id);
        }

        /** Pure scheduler status: an already canceled, absent or foreign ID is not_found. */
        public int cancel(long id) {
            requireLoan(this);
            if (pending.remove(id) != null) return CalciteV1.OK;
            var task = committed.get(id);
            if (task == null || !task.plugin().equals(plugin) || !canceled.add(id)) return NOT_FOUND;
            return CalciteV1.OK;
        }

        /** Equivalent to accepting a successful call's global TaskBatch. */
        public void accept() {
            requireLoan(this);
            for (long id : canceled) committed.remove(id);
            committed.putAll(pending);
            close();
        }

        /** Roll back any unaccepted batch effects. Reserved IDs and order remain consumed. */
        @Override public void close() {
            requireOwner();
            if (lent != this) return;
            pending.clear();
            canceled.clear();
            lent = null;
        }
    }

    private void requireOwner() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("wrong task queue owner");
    }

    private void requireIdle() {
        requireOwner();
        if (lent != null) throw new IllegalStateException("task batch still lent");
    }

    private void requireLoan(Batch batch) {
        requireOwner();
        if (lent != batch) throw new IllegalStateException("task batch not live");
    }
}
