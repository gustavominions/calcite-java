package calcite.runtime;

import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkDistanceManager.Demand;
import calcite.world.ChunkPacket;
import calcite.world.ChunkPos;
import calcite.world.VoidChunkFrontier;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Explicit, owner-driven composition for one stock Void target. The reader and packet sender
 * never request terrain, and no playback/listener opens this composition by default.
 */
public final class TicketedVoidFrontier implements PlayerChunkView.Chunks, AutoCloseable {
    private static final class Work {
        final Demand demand;
        final VoidChunkFrontier.Request request;
        boolean committed, issued;

        Work(Demand demand, VoidChunkFrontier.Request request) {
            this.demand = demand;
            this.request = request;
        }
    }

    /** A saved-frame readback, not a fresh light step or a claim of view readiness. */
    public static final class Reopened {
        private final Work work;
        private final ChunkPacket packet;

        private Reopened(Work work, ChunkPacket packet) {
            this.work = work;
            this.packet = packet;
        }
    }

    private record Visibility(Demand ticking, Map<ChunkPos, Demand> neighborhood) {}

    private final Thread owner = Thread.currentThread();
    private final ChunkDistanceManager tickets;
    private final VoidChunkFrontier storage;
    private final ChunkPos target;
    private final Map<ChunkPos, Demand> adjacent = new LinkedHashMap<>();
    private Work work;
    private Reopened full;
    private Visibility owed, sendable;
    private long lastBoundary = -1;
    private boolean closed;

    public TicketedVoidFrontier(ChunkDistanceManager tickets, VoidChunkFrontier storage, ChunkPos target) {
        this.tickets = Objects.requireNonNull(tickets);
        this.storage = Objects.requireNonNull(storage);
        this.target = Objects.requireNonNull(target);
    }

    /** After the graph processes ticket updates, stage one column for a current FULL demand. */
    public boolean stageWanted() throws IOException {
        check();
        if (!retainLease()) return false;
        retireStaleWork();
        var demand = tickets.fullDemand(target.pack()).orElse(null);
        if (work != null || full != null || demand == null) return false;
        var request = storage.request(target);
        try {
            if (!storage.stage(request)) return false;
            work = new Work(demand, request);
            return true;
        } finally {
            if (work == null) storage.cancel(request);
        }
    }

    /** After another graph pass, publish storage only if the very same FULL demand is active. */
    public Optional<VoidChunkFrontier.Completion> commitWanted(int timestamp) throws IOException {
        check();
        if (!retainLease()) return Optional.empty();
        retireStaleWork();
        if (work == null || work.committed) return Optional.empty();
        try {
            var completion = storage.commit(work.request, timestamp);
            if (completion.isPresent()) work.committed = true;
            else discardWork();
            return completion;
        } catch (IOException | RuntimeException failed) {
            discardWork();
            throw failed;
        }
    }

    /** Read the stored 26.4.1 packet. The coordinator can hold the receipt until its next pass. */
    public Optional<Reopened> reopenCommitted() throws IOException {
        check();
        if (!retainLease()) return Optional.empty();
        retireStaleWork();
        if (work == null || !work.committed || work.issued) return Optional.empty();
        try {
            var packet = storage.reopenSaved(target).orElseThrow(() -> new IOException("committed Void column is missing"));
            work.issued = true;
            return Optional.of(new Reopened(work, packet));
        } catch (IOException | RuntimeException failed) {
            discardWork();
            throw failed;
        }
    }

    /** A late readback from an old demand cannot make the fresh holder FULL. */
    public boolean acceptReopened(Reopened completion) {
        check();
        if (!retainLease()) return false;
        retireStaleWork();
        if (completion == null || work == null || completion.work != work || !work.issued) return false;
        full = completion;
        discardWork();
        return true;
    }

    /** The owner attaches a separately loaded, already saved FULL neighbor for its current demand. */
    public boolean attachSavedNeighbor(ChunkPos chunk) throws IOException {
        check();
        if (!retainLease()) return false;
        if (chunk.equals(target) || Math.abs((long) chunk.x() - target.x()) > 1
                || Math.abs((long) chunk.z() - target.z()) > 1)
            throw new IllegalArgumentException("expected a neighbor in the target's 3x3");
        var demand = tickets.fullDemand(chunk.pack()).orElse(null);
        adjacent.remove(chunk);
        if (demand == null || storage.reopenSaved(chunk).isEmpty()) return false;
        adjacent.put(chunk, demand);
        return true;
    }

    /**
     * One explicit pass outside the tick. A new 3x3 ticking admission only queues a light answer.
     * The next pass accepts it if the same level-32 demand and all nine FULL bodies still apply.
     */
    public void betweenTicks(long boundary, PlayerChunkView view) {
        check();
        Objects.requireNonNull(view);
        if (boundary <= lastBoundary) throw new IllegalArgumentException("Void frontier requires a distinct owner boundary");
        lastBoundary = boundary;
        if (!retainLease()) return;
        retireStaleWork();
        if (sendable != null && !current(sendable)) sendable = null;
        if (owed != null && !current(owed)) owed = null;
        var previous = owed;
        owed = null;
        if (previous != null && sendable == null) {
            sendable = previous;
            if (!view.sent(target)) view.readyAgain(target);
        }
        if (sendable == null && full != null && adjacent.size() == 8) {
            var ticking = tickets.tickingDemand(target.pack()).orElse(null);
            if (ticking != null) {
                var candidate = new Visibility(ticking, Map.copyOf(adjacent));
                if (current(candidate)) owed = candidate;
            }
        }
    }

    /** Nonblocking lookup only; never falls back to stage, disk I/O or fresh light. */
    @Override public Optional<ChunkPacket> ready(ChunkPos chunk) {
        check();
        if (!target.equals(chunk) || sendable == null || !current(sendable) || !storage.leaseActive()) return Optional.empty();
        return Optional.of(full.packet);
    }

    private boolean current(Visibility candidate) {
        if (full == null || !currentFull(target, full.work.demand) || !candidate.neighborhood().equals(adjacent)
                || tickets.tickingDemand(target.pack()).filter(candidate.ticking()::equals).isEmpty()) return false;
        for (var neighbor : candidate.neighborhood().entrySet())
            if (!currentFull(neighbor.getKey(), neighbor.getValue())) return false;
        return true;
    }

    private boolean currentFull(ChunkPos at, Demand demand) {
        return tickets.fullDemand(at.pack()).filter(demand::equals).isPresent();
    }

    private void retireStaleWork() {
        if (work != null && !currentFull(target, work.demand)) discardWork();
        if (full != null && !currentFull(target, full.work.demand)) {
            full = null;
            owed = null;
            sendable = null;
        }
    }

    private void discardWork() {
        if (work != null) {
            storage.cancel(work.request);
            work = null;
        }
    }

    private boolean retainLease() {
        if (storage.leaseActive()) return true;
        clear();
        return false;
    }

    private void clear() {
        discardWork();
        full = null;
        owed = null;
        sendable = null;
        adjacent.clear();
    }

    private void check() {
        if (Thread.currentThread() != owner || closed) throw new IllegalStateException("Void ticket coordinator is not active on this owner");
    }

    @Override public void close() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("Void ticket coordinator is not on its owner");
        if (closed) return;
        clear();
        closed = true;
    }
}
