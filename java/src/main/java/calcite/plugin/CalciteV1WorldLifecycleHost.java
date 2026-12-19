package calcite.plugin;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import static calcite.plugin.CalciteV1WorldLifecycle.*;

/**
 * In-memory host-side registry and barrier for the world lifecycle adapter. A server owns this
 * object and supplies world entries from its authoritative registry. Storage workers consume
 * requests, perform the server's flush and safety checks, and report completion explicitly.
 * This class does not open, copy, delete or restore files.
 */
public final class CalciteV1WorldLifecycleHost {
    private static final int MAX_WORLDS = 65_536;
    private final String identity = UUID.randomUUID().toString();
    private final Map<Long, World> worlds = new HashMap<>();
    private final Map<Long, Request> active = new HashMap<>();
    private final ArrayDeque<Request> requests = new ArrayDeque<>();
    private long revision, sequence;

    public record Request(long handle, Operation operation, long sequence) {}

    public CalciteV1WorldLifecycleHost(Map<Long, World> initial) {
        var checked = new Snapshot(identity, false, false, initial, Set.of());
        if (checked.worlds().values().stream().anyMatch(w -> w.job() != null && w.job().outcome() == Outcome.PENDING))
            throw new IllegalArgumentException("pending jobs require an active host dispatcher");
        worlds.putAll(checked.worlds());
    }

    private String epoch() { return identity + ":" + Long.toUnsignedString(revision); }

    /** Capture the server's phase flags and any unloads already staged in this callback. */
    public synchronized Snapshot snapshot(boolean anvilWorlds, boolean globalAuthority, Set<Long> stagedUnloads) {
        return new Snapshot(epoch(), anvilWorlds, globalAuthority, worlds, stagedUnloads);
    }

    /** Publish a new or changed world entry. An outstanding job cannot be overwritten. */
    public synchronized void publish(long handle, String namespace, OpenState state, boolean unloading) {
        var old = worlds.get(handle);
        if (old != null && old.job() != null) throw new IllegalStateException("world has an outstanding job");
        if (old == null && worlds.size() >= MAX_WORLDS) throw new IllegalStateException("world registry full");
        var world = new World(namespace, state, unloading, null);
        new Snapshot(epoch(), false, false, Map.of(handle, world), Set.of());
        worlds.put(handle, world); revision++;
    }

    /**
     * Validate against the current phase and unloads as well as the registry. The caller supplies
     * authoritative flags at the same server barrier as this call. False means retry from a fresh snapshot.
     */
    public synchronized boolean accept(Batch batch, boolean anvilWorlds, boolean globalAuthority, Set<Long> stagedUnloads) {
        Objects.requireNonNull(batch);
        Objects.requireNonNull(stagedUnloads);
        if (!epoch().equals(batch.epoch())) return false;
        if (!batch.proposals().isEmpty() && (!anvilWorlds || !globalAuthority)) return false;
        var seen = new HashSet<Long>();
        int starts = 0;
        for (var proposal : batch.proposals()) {
            var world = worlds.get(proposal.handle());
            if (stagedUnloads.contains(proposal.handle()) || !seen.add(proposal.handle()) || world == null || !world.equals(proposal.expected())
                    || !world.namespace().equals(batch.plugin())) return false;
            if (proposal.poll()) {
                if (world.job() == null || world.job().operation() != proposal.operation()
                        || world.job().outcome() == Outcome.PENDING) return false;
            } else {
                if (world.job() != null || world.state() != OpenState.READY || world.unloading()) return false;
                starts++;
            }
        }
        if (starts > MAX_WORLDS - requests.size()) return false;
        for (var proposal : batch.proposals()) {
            var world = proposal.expected();
            Job job = proposal.poll() ? null : new Job(proposal.operation(), Outcome.PENDING);
            worlds.put(proposal.handle(), new World(world.namespace(), world.state(), world.unloading(), job));
            if (!proposal.poll()) {
                var request = new Request(proposal.handle(), proposal.operation(), ++sequence);
                active.put(proposal.handle(), request); requests.addLast(request);
            }
        }
        if (!seen.isEmpty()) revision++;
        return true;
    }

    /** Transfer queued work to the server's storage dispatcher. The server owns delivery after this call. */
    public synchronized List<Request> takeRequests() {
        var result = new ArrayList<>(requests); requests.clear(); return List.copyOf(result);
    }

    /** Call after the server has successfully flushed and closed the live world, before storage work. */
    public synchronized void closing(Request request) {
        var world = pending(request);
        if (world.state() != OpenState.READY) throw new IllegalStateException("world is not ready");
        worlds.put(request.handle(), new World(world.namespace(), OpenState.CLOSED, world.unloading(), world.job()));
        revision++;
    }

    /** Publish the preflight or storage result. A later guest call can acknowledge it. */
    public synchronized void complete(Request request, Outcome outcome) {
        Objects.requireNonNull(outcome);
        if (outcome == Outcome.PENDING) throw new IllegalArgumentException("completion must be terminal");
        var world = pending(request);
        if (outcome == Outcome.OK && world.state() != OpenState.CLOSED)
            throw new IllegalStateException("successful operation must close the world first");
        worlds.put(request.handle(), new World(world.namespace(), world.state(), world.unloading(),
                new Job(request.operation(), outcome)));
        active.remove(request.handle());
        revision++;
    }

    private World pending(Request request) {
        Objects.requireNonNull(request);
        var world = worlds.get(request.handle());
        if (!request.equals(active.get(request.handle())) || world == null || world.job() == null || world.job().operation() != request.operation()
                || world.job().outcome() != Outcome.PENDING) throw new IllegalStateException("no matching pending world job");
        return world;
    }
}
