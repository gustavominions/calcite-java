package calcite.plugin;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.UUID;

/**
 * Detached cancel preview for player-following tasks already accepted by a regional outbox
 * but not yet settled by its barrier. It does not cancel a task or resolve a player/region.
 */
public final class CalciteV1PendingPlayerTasks {
    private static final int NOT_FOUND = -9;
    private static final long LAST_REGIONAL_SERIAL = 0xff_fffeL;

    private CalciteV1PendingPlayerTasks() {}

    /** The raw scheduler ID is not an ABI handle. Its low u32 identifies its issuing region. */
    public record Pending(long id, String plugin, UUID player, OptionalLong submittedSessionBits) {
        public Pending {
            long serial = id >>> 32;
            if (serial == 0 || serial > LAST_REGIONAL_SERIAL)
                throw new IllegalArgumentException("not a provisional regional task ID");
            Objects.requireNonNull(plugin);
            Objects.requireNonNull(player);
            Objects.requireNonNull(submittedSessionBits);
        }
        public int originRegionBits() { return (int) id; }
    }

    public record PlayerSession(UUID player, long rawHandleBits) {
        public PlayerSession { Objects.requireNonNull(player); }
    }

    /** Authoritative caller identity/current region, plus the guarded player if present. */
    public record Caller(String plugin, OptionalInt currentRegionBits, Optional<PlayerSession> guardedPlayer) {
        public Caller {
            Objects.requireNonNull(plugin);
            Objects.requireNonNull(currentRegionBits);
            Objects.requireNonNull(guardedPlayer);
        }
    }

    public record Proposal(String plugin, long id, int issuingRegionBits) {}

    public static Batch begin(Caller caller, List<Pending> acceptedProvisional) {
        Objects.requireNonNull(caller);
        var snapshot = new LinkedHashMap<Long, Pending>();
        for (Pending task : List.copyOf(acceptedProvisional))
            if (snapshot.putIfAbsent(task.id(), task) != null)
                throw new IllegalArgumentException("duplicate provisional task ID");
        return new Batch(caller, Map.copyOf(snapshot));
    }

    public static final class Batch {
        private final Thread owner = Thread.currentThread();
        private final Caller caller;
        private final Map<Long, Pending> tasks;
        private final Map<Long, Proposal> staged = new LinkedHashMap<>();
        private boolean finished;

        private Batch(Caller caller, Map<Long, Pending> tasks) {
            this.caller = caller;
            this.tasks = tasks;
        }

        /**
         * Raw Scheduler status for an already accepted provisional player task: success stages a
         * proposal, and a miss returns not_found. No token, entity, or committed-task path is used.
         */
        public int stageCancel(long id) {
            requireOpen();
            var task = tasks.get(id);
            if (staged.containsKey(id) || task == null || !task.plugin().equals(caller.plugin())
                    || caller.currentRegionBits().isEmpty())
                return NOT_FOUND;
            int origin = task.originRegionBits();
            if (caller.currentRegionBits().getAsInt() != origin) {
                var session = caller.guardedPlayer();
                if (session.isEmpty() || task.submittedSessionBits().isEmpty()
                        || task.submittedSessionBits().getAsLong() != session.get().rawHandleBits()
                        || !task.player().equals(session.get().player()))
                    return NOT_FOUND;
            }
            staged.put(id, new Proposal(task.plugin(), id, origin));
            return CalciteV1.OK;
        }

        /** Cancel proposals are not applied here. A failed call reports no proposals. */
        public List<Proposal> finish(int callbackStatus) {
            requireOpen();
            finished = true;
            var out = callbackStatus < 0 ? List.<Proposal>of() : List.copyOf(staged.values());
            staged.clear();
            return out;
        }

        private void requireOpen() {
            if (owner != Thread.currentThread() || finished)
                throw new IllegalStateException("provisional cancellation preview is not live on this owner");
        }
    }
}
