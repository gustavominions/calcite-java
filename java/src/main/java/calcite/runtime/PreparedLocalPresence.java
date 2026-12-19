package calcite.runtime;

import calcite.game.AuthoritativeMovement.Snapshot;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.ProtocolException;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/** One trusted, read-only lifecycle observer for one explicitly prepared local Play exchange. */
final class PreparedLocalPresence {
    record Event(UUID player, String name, int entity, String dimension, Snapshot snapshot,
                 Optional<BoundedPlayTranscript.CloseReason> departure) {}

    private final Result admitted;
    private final Consumer<Event> observer;
    private PlaySavedRealmTransfer.Anchor anchor;
    private Thread owner;
    private boolean notified, retired, dispatching;
    private RuntimeException fault;

    PreparedLocalPresence(Result admitted, Consumer<Event> observer) {
        this.admitted = Objects.requireNonNull(admitted);
        this.observer = Objects.requireNonNull(observer);
    }

    void arm(Result source, PlayerPlacement.Join join, PlaySavedRealmTransfer.Anchor held) throws ProtocolException {
        if (owner != null || source != admitted || !source.profile().id().equals(join.player())
                || held.entity() != join.entityId() || !held.dimension().equals(join.dimension()))
            throw new ProtocolException("prepared presence requires its original local admission and realm");
        owner = Thread.currentThread();
        anchor = held;
    }

    void joined(Snapshot snapshot) {
        checkOwner();
        if (anchor == null || notified || retired) return;
        notified = true;
        emit(snapshot, Optional.empty());
    }

    void closed(Result source, BoundedPlayTranscript.CloseInfo close) {
        checkOwner();
        if (anchor == null || retired) return;
        retired = true;
        try {
            if (notified && source == admitted && close.savedRealm().orElse(null) == anchor)
                emit(close.snapshot(), Optional.of(close.reason()));
        } finally { anchor = null; }
    }

    Optional<RuntimeException> fault() { checkOwner(); return Optional.ofNullable(fault); }

    void rejectReentry() {
        if (dispatching) throw new IllegalStateException("cannot drive the prepared owner inside its presence callback");
    }

    private void emit(Snapshot snapshot, Optional<BoundedPlayTranscript.CloseReason> departure) {
        dispatching = true;
        try {
            observer.accept(new Event(admitted.profile().id(), admitted.profile().name(), anchor.entity(),
                    anchor.dimension(), snapshot, departure));
        } catch (RuntimeException failed) {
            // Faults retire this observation lane, not the connection or its saved state.
            fault = failed;
            retired = true;
            anchor = null;
        } finally { dispatching = false; }
    }

    private void checkOwner() {
        if (owner != Thread.currentThread()) throw new IllegalStateException("prepared presence belongs to its Play owner");
    }
}
