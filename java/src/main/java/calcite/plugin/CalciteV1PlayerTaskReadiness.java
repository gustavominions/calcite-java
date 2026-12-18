package calcite.plugin;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Detached global/player readiness projections; neither owner binding nor callbacks run here. */
public final class CalciteV1PlayerTaskReadiness {
    private static final Comparator<Task> DUE_ORDER = Comparator.comparingLong(Task::due)
            .thenComparing((a, b) -> Long.compareUnsigned(a.order(), b.order()))
            .thenComparing((a, b) -> Long.compareUnsigned(a.id(), b.id()));

    private CalciteV1PlayerTaskReadiness() {}

    /**
     * Already committed scheduling facts. Empty player denotes the global phase; period and
     * callback use unsigned i32 carriers. IDs are raw scheduler IDs, not ABI handles.
     */
    public record Task(long id, long order, long due, int periodBits, int callbackBits, Optional<UUID> player) {
        public Task {
            if (id <= 0 || order == 0) throw new IllegalArgumentException("unallocated task");
            Objects.requireNonNull(player);
        }

        private Task later(long tick) {
            return new Task(id, order, tick + Integer.toUnsignedLong(periodBits), periodBits, callbackBits, player);
        }
    }

    public record Snapshot(Map<Long, Task> tasks) {
        public Snapshot {
            tasks = Map.copyOf(tasks);
            for (var pair : tasks.entrySet())
                if (pair.getKey() != pair.getValue().id())
                    throw new IllegalArgumentException("task key differs from its ID");
        }
    }

    public record Ready(long id, boolean global) {}
    public record Readiness(Snapshot next, List<Ready> ready) {
        public Readiness { ready = List.copyOf(ready); }
    }

    /** Firing is descriptive. It contains no captured guest payload or executable reference. */
    public record Take(Snapshot next, Optional<Task> firing) {}

    /**
     * Order due tasks by their original due tick and submission order. A configuring player
     * contributes no readiness: retain a one-shot, or advance a repeat from this observed tick.
     */
    public static Readiness readyForPlay(Snapshot current, long tick, Set<UUID> awaitingPlay) {
        var awaiting = Set.copyOf(awaitingPlay);
        var due = current.tasks().values().stream().filter(t -> t.due() <= tick).sorted(DUE_ORDER).toList();
        var ready = new ArrayList<Ready>();
        var next = new HashMap<>(current.tasks());
        for (Task t : due) {
            if (configuring(t, awaiting)) {
                if (t.periodBits() != 0) next.put(t.id(), t.later(tick));
            } else {
                ready.add(new Ready(t.id(), t.player().isEmpty()));
            }
        }
        return new Readiness(new Snapshot(next), ready);
    }

    /** Recheck the newest owner facts, since Configuration may change after readiness. */
    public static Take takeForPlay(Snapshot current, long tick, long id, Set<UUID> awaitingPlay) {
        var awaiting = Set.copyOf(awaitingPlay);
        Task t = current.tasks().get(id);
        if (t == null || t.due() > tick) return new Take(current, Optional.empty());
        if (configuring(t, awaiting)) {
            if (t.periodBits() == 0) return new Take(current, Optional.empty());
            var next = new HashMap<>(current.tasks());
            next.put(id, t.later(tick));
            return new Take(new Snapshot(next), Optional.empty());
        }
        var next = new HashMap<>(current.tasks());
        if (t.periodBits() == 0) next.remove(id);
        else next.put(id, t.later(tick));
        return new Take(new Snapshot(next), Optional.of(t));
    }

    private static boolean configuring(Task task, Set<UUID> awaiting) {
        return task.player().isPresent() && awaiting.contains(task.player().get());
    }
}
