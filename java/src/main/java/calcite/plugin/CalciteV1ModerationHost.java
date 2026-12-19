package calcite.plugin;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;

/** Owner-thread moderation state for explicitly bound global command and task callbacks. */
public final class CalciteV1ModerationHost {
    /** Persist the change and disconnect a newly banned player through the server's normal path. */
    @FunctionalInterface public interface Publisher {
        void publish(UUID id, CalciteV1Moderation.Ban before, CalciteV1Moderation.Ban after) throws IOException;
    }

    private final Thread owner = Thread.currentThread();
    private final String epoch;
    private final LongSupplier clock;
    private final Map<UUID, CalciteV1Moderation.Ban> bans = new LinkedHashMap<>();
    private final Map<UUID, CalciteV1Moderation.Change> pending = new LinkedHashMap<>();
    private long revision;
    private boolean inCall, fenced;

    public CalciteV1ModerationHost(String epoch, LongSupplier clock, Map<UUID, CalciteV1Moderation.Ban> initial) {
        this.epoch = Objects.requireNonNull(epoch);
        this.clock = Objects.requireNonNull(clock);
        var checked = new CalciteV1Moderation.Snapshot(epoch, clock.getAsLong(), initial, Set.of());
        bans.putAll(checked.bans());
        for (var ban : bans.values()) {
            if (ban.revision() < 0) throw new IllegalArgumentException("negative ban revision");
            revision = Math.max(revision, ban.revision());
        }
    }

    private void check() {
        if (Thread.currentThread() != owner || fenced) throw new IllegalStateException("moderation host unavailable");
    }

    private CalciteV1Moderation.Ban active(UUID id, long now) {
        var ban = bans.get(id);
        return ban != null && (ban.expires() == null || ban.expires() >= now) ? ban : null;
    }

    public boolean banned(UUID id) { check(); return active(Objects.requireNonNull(id), clock.getAsLong()) != null; }

    /** Wrap only command/task hooks authorized to use moderation. Other hooks remain unbound. */
    public CalciteV1EndpointSession.Hook wrap(String plugin, CalciteV1EndpointSession.Hook hook) {
        Objects.requireNonNull(plugin); Objects.requireNonNull(hook);
        return (call, core) -> {
            check();
            if (call.phase() != CalciteV1EndpointSession.Phase.CALL) return hook.invoke(call, core);
            if (inCall) throw new IllegalStateException("moderation callback re-entry");
            var snapshot = new CalciteV1Moderation.Snapshot(epoch, clock.getAsLong(), bans, pending.keySet());
            try (var transaction = CalciteV1Moderation.begin(snapshot, call.token(), plugin)) {
                core.bindModeration(transaction);
                inCall = true;
                int status;
                try { status = hook.invoke(call, core); }
                finally { inCall = false; }
                for (var change : transaction.finish(status >= 0)) pending.put(change.id(), change);
                return status;
            }
        };
    }

    /** Apply accepted calls at the server barrier. A failed publication fences further operations. */
    public void barrier(Publisher publisher) throws IOException {
        check(); Objects.requireNonNull(publisher);
        if (inCall) throw new IllegalStateException("cannot publish during a moderation callback");
        long now = clock.getAsLong();
        var changes = java.util.List.copyOf(pending.values());
        for (var change : changes) {
            var before = active(change.id(), now);
            CalciteV1Moderation.Ban after;
            if (change instanceof CalciteV1Moderation.Create create) {
                if (before != null) { pending.remove(change.id()); continue; }
                if (revision == Long.MAX_VALUE) { fenced = true; throw new IOException("ban revision exhausted"); }
                after = new CalciteV1Moderation.Ban(create.name(), create.source(), create.created(), create.expires(),
                        create.reason(), ++revision);
            } else {
                var pardon = (CalciteV1Moderation.Pardon) change;
                if (before == null || before.revision() != pardon.revision()) { pending.remove(change.id()); continue; }
                after = null;
            }
            try { publisher.publish(change.id(), before, after); }
            catch (IOException | RuntimeException failure) { fenced = true; throw failure; }
            if (after == null) bans.remove(change.id()); else bans.put(change.id(), after);
            pending.remove(change.id());
        }
    }
}
