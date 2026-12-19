package calcite.plugin;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Transactional host binding for synced ABI 199–201. The host supplies the dynamic world
 * registry and lifecycle results at callback entry. Successful callbacks return proposals;
 * the host must revalidate the epoch and expected world state before accepting them, then
 * perform the actual flush, close and asynchronous storage operation. This class performs no I/O.
 *
 * <p>Only dynamic world handles (generation 2) are represented. A retired entry retains its
 * namespace and result so a plugin can poll a completed operation. The host must preserve
 * upstream's ownership and phase information and publish completed results in later snapshots.
 * The adapter bounds each invocation to 1,024 distinct worlds and 8 MiB of effect charges.
 */
public final class CalciteV1WorldLifecycle {
    private static final int BAD_HANDLE = -2, STALE_HANDLE = -3, UNSUPPORTED = -4,
            WRONG_PHASE = -6, DENIED = -10, CONFLICT = -12, BUDGET = -15,
            IO_ERROR = -17, PENDING = -18;
    private static final int MAX_WORLDS = 65_536, MAX_CHANGES = 1024;
    private static final int EFFECT_BYTES = 8 * 1_048_576, EFFECT_OVERHEAD = 256;

    private CalciteV1WorldLifecycle() {}

    public enum Operation { SNAPSHOT, ROLLBACK, DELETE }

    /** The status returned by world_open_status for this registry entry. */
    public enum OpenState {
        READY(0), PENDING(CalciteV1WorldLifecycle.PENDING), FAILED(IO_ERROR), CLOSED(STALE_HANDLE);
        final int status;
        OpenState(int status) { this.status = status; }
    }

    /** Status published by the host for an earlier request. */
    public enum Outcome {
        OK(0), PENDING(CalciteV1WorldLifecycle.PENDING), CONFLICT(CalciteV1WorldLifecycle.CONFLICT),
        UNSUPPORTED(CalciteV1WorldLifecycle.UNSUPPORTED), IO_ERROR(CalciteV1WorldLifecycle.IO_ERROR);
        final int status;
        Outcome(int status) { this.status = status; }
    }

    public record Job(Operation operation, Outcome outcome) {
        public Job { Objects.requireNonNull(operation); Objects.requireNonNull(outcome); }
    }

    /** Namespace is retained even for closed entries. A null job means no lifecycle request. */
    public record World(String namespace, OpenState state, boolean unloading, Job job) {
        public World {
            Objects.requireNonNull(namespace); Objects.requireNonNull(state);
            if (namespace.isEmpty() || namespace.getBytes(StandardCharsets.UTF_8).length > 64)
                throw new IllegalArgumentException("invalid world namespace");
        }
    }

    /** globalAuthority means bindings exist, the host is not serving and no subject is active. */
    public record Snapshot(String epoch, boolean anvilWorlds, boolean globalAuthority,
                           Map<Long, World> worlds, Set<Long> stagedUnloads) {
        public Snapshot {
            Objects.requireNonNull(epoch);
            if (epoch.isEmpty() || epoch.getBytes(StandardCharsets.UTF_8).length > 128
                    || worlds.size() > MAX_WORLDS || stagedUnloads.size() > MAX_CHANGES)
                throw new IllegalArgumentException("invalid world lifecycle snapshot");
            worlds = Map.copyOf(worlds); stagedUnloads = Set.copyOf(stagedUnloads);
            for (long raw : worlds.keySet()) {
                var handle = new CalciteV1.Handle(raw);
                if (!handle.isKind(3) || handle.generation() != 2 || handle.index() == 0)
                    throw new IllegalArgumentException("invalid dynamic world handle");
            }
        }
    }

    /**
     * Expected is the entry to compare at the host barrier. A poll acknowledges and removes
     * the completed result; it must never start a new job.
     */
    public record Proposal(long handle, Operation operation, boolean poll, World expected) {}

    public record Batch(String epoch, String plugin, List<Proposal> proposals) {
        public Batch { proposals = List.copyOf(proposals); }
    }

    /** Bind exactly one global invocation. The core checks ABI scope, feature and capability. */
    public static Transaction begin(Snapshot snapshot, CalciteV1.Invocation invocation, String plugin) {
        Objects.requireNonNull(snapshot); Objects.requireNonNull(invocation); Objects.requireNonNull(plugin);
        var token = invocation.token();
        if (token.raw() == 0 || token.scope() != CalciteV1.Scope.GLOBAL.code()
                || !plugin.matches("[a-z][a-z0-9_-]{0,63}") || plugin.equals("minecraft") || plugin.equals("calcite"))
            throw new IllegalArgumentException("invalid world lifecycle binding");
        return new Transaction(snapshot, token, plugin);
    }

    public static final class Transaction implements AutoCloseable {
        private final Thread owner = Thread.currentThread();
        private final Snapshot snapshot;
        private final CalciteV1.ContextToken token;
        private final String plugin;
        private final Map<Long, Proposal> proposals = new LinkedHashMap<>();
        private int remaining = EFFECT_BYTES;
        private boolean live = true, attached;

        private Transaction(Snapshot snapshot, CalciteV1.ContextToken token, String plugin) {
            this.snapshot = snapshot; this.token = token; this.plugin = plugin;
        }

        private void live() {
            if (Thread.currentThread() != owner || !live)
                throw new IllegalStateException("world lifecycle transaction expired");
        }

        void attach(CalciteV1.ContextToken offered, byte[] pluginId) {
            live();
            if (attached || !token.equals(offered) || !Arrays.equals(plugin.getBytes(StandardCharsets.UTF_8), pluginId))
                throw new IllegalArgumentException("world lifecycle transaction does not match this invocation");
            attached = true;
        }

        /** Called only after the core's ABI gate succeeds. */
        int request(Operation operation, long raw) {
            live(); Objects.requireNonNull(operation);
            if (!new CalciteV1.Handle(raw).isKind(3)) return BAD_HANDLE;
            if (!snapshot.anvilWorlds()) return UNSUPPORTED;
            if (token.inLoad() || !snapshot.globalAuthority()) return WRONG_PHASE;
            World world = snapshot.worlds().get(raw);
            if (world == null) return STALE_HANDLE;
            if (!world.namespace().equals(plugin)) return DENIED;
            Job job = world.job();
            int answer = PENDING;
            if (job != null) {
                if (job.operation() != operation) return CONFLICT;
                if (job.outcome() == Outcome.PENDING) return PENDING;
                answer = job.outcome().status;
            } else if (world.state() != OpenState.READY || world.unloading()) {
                return world.unloading() ? CONFLICT : world.state().status;
            }
            // The original charges even duplicate requests and conflicts in this invocation.
            if (remaining < EFFECT_OVERHEAD) return BUDGET;
            remaining -= EFFECT_OVERHEAD;
            if (snapshot.stagedUnloads().contains(raw)) return CONFLICT;
            Proposal previous = proposals.get(raw);
            if (previous != null) return previous.operation() == operation ? answer : CONFLICT;
            if (proposals.size() >= MAX_CHANGES) return BUDGET;
            proposals.put(raw, new Proposal(raw, operation, job != null, world));
            return answer;
        }

        /** Discard on callback failure. Successful proposals still require host revalidation. */
        public Batch finish(boolean success) {
            live();
            var batch = new Batch(snapshot.epoch(), plugin, success ? List.copyOf(proposals.values()) : List.of());
            proposals.clear(); live = false;
            return batch;
        }

        @Override public void close() {
            if (Thread.currentThread() != owner) throw new IllegalStateException("world lifecycle transaction owner mismatch");
            if (live) finish(false);
        }
    }
}
