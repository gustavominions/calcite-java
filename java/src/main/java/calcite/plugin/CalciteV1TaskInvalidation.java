package calcite.plugin;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Detached scheduler lifetime facts for global and player tasks. The caller supplies trusted
 * session snapshots; no player is found, bound, disconnected or written by this reducer.
 */
public final class CalciteV1TaskInvalidation {
    private CalciteV1TaskInvalidation() {}

    public record Session(UUID player, long handleBits) {
        public Session { Objects.requireNonNull(player); }
    }

    /**
     * Lifecycle membership, not the currently routable player view. A matching closing session
     * can remain here until its quit processing finishes.
     */
    public record Owners(Map<UUID, Long> present, Map<UUID, Long> awaitingPlay) {
        public Owners {
            present = Map.copyOf(present);
            awaitingPlay = Map.copyOf(awaitingPlay);
        }
    }

    /** Ended/began are sets because repeated invalidation is idempotent for scheduler entries. */
    public record Transition(Owners next, Set<UUID> ended, Set<UUID> began) {
        public Transition {
            Objects.requireNonNull(next);
            ended = Set.copyOf(ended);
            began = Set.copyOf(began);
        }
    }

    /**
     * Project only the membership decisions in publish_services. Identity includes both UUID
     * and full raw session handle, not the current region or just the index portion of a handle.
     */
    public static Transition publish(Owners previous, Map<UUID, Long> playing,
                                     Set<Long> configuringHandles, Set<Session> quitting) {
        Objects.requireNonNull(previous);
        var active = Map.copyOf(playing);
        var configuring = Set.copyOf(configuringHandles);
        var closing = Set.copyOf(quitting);
        var now = new HashMap<>(active);
        for (var s : closing)
            if (!now.containsKey(s.player()) && Objects.equals(previous.present().get(s.player()), s.handleBits()))
                now.put(s.player(), s.handleBits());

        var ended = new HashSet<UUID>();
        previous.present().forEach((player, handle) -> {
            if (!Objects.equals(now.get(player), handle)) ended.add(player);
        });
        var waiting = new HashMap<UUID, Long>();
        previous.awaitingPlay().forEach((player, handle) -> {
            if (Objects.equals(now.get(player), handle)) return;
            if (!now.containsKey(player) && (configuring.contains(handle) || closing.contains(new Session(player, handle))))
                waiting.put(player, handle);
            else ended.add(player);
        });

        var began = new HashSet<UUID>();
        active.forEach((player, handle) -> {
            if (!Objects.equals(previous.present().get(player), handle)) began.add(player);
        });
        return new Transition(new Owners(now, waiting), ended, began);
    }

    /** Project the identity gate in finish_quit, ignoring its separate write handling. */
    public static Transition finishQuit(Owners previous, Session closing) {
        Objects.requireNonNull(closing);
        if (!Objects.equals(previous.present().get(closing.player()), closing.handleBits()))
            return new Transition(previous, Set.of(), Set.of());
        var remaining = new HashMap<>(previous.present());
        remaining.remove(closing.player());
        return new Transition(new Owners(remaining, previous.awaitingPlay()), Set.of(closing.player()), Set.of());
    }

    public enum Phase { COMMITTED, PROVISIONAL }

    /** Already accepted task row. The ID is the raw scheduler ID, not an ABI handle. */
    public record Task(long id, String plugin, Optional<UUID> player, Phase phase) {
        public Task {
            if (id <= 0) throw new IllegalArgumentException("unallocated task");
            Objects.requireNonNull(plugin);
            Objects.requireNonNull(player);
            Objects.requireNonNull(phase);
        }
    }

    /**
     * After a proven owner end, its player-following tasks are removed regardless of phase or
     * plugin. Stopping a plugin removes its tasks regardless of player. There is no allocator
     * reset, task execution, region matching or barrier settlement in this projection.
     */
    public static List<Task> survivingTasks(List<Task> before, Set<UUID> ended, Set<String> stoppedPlugins) {
        var owners = Set.copyOf(ended);
        var stopped = Set.copyOf(stoppedPlugins);
        return List.copyOf(before).stream().filter(t -> !stopped.contains(t.plugin())
                && (t.player().isEmpty() || !owners.contains(t.player().get()))).toList();
    }
}
