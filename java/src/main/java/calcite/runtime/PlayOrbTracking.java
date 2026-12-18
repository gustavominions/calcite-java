package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.wire.PackedVelocity.Vec;
import calcite.world.ChunkPos;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * One explicitly installed, same-level orb on the bounded authenticated Play owner.
 * Produces only bounded typed orb packets and never holds a transport or accepts network input.
 */
public final class PlayOrbTracking {
    public sealed interface Sample permits Present, Removed {}
    public record Present(ExperienceOrbTracking.Tick orb, boolean entityTicking, boolean accessible,
                          boolean opening, boolean comingFull, boolean readyToSend) implements Sample {
        public Present { Objects.requireNonNull(orb); }
    }
    public record Removed() implements Sample {}
    @FunctionalInterface public interface Source {
        /** Authoritative observation on the installed world owner; empty leaves this sample unchanged. */
        Optional<Sample> observe(AuthoritativeMovement.Snapshot viewer) throws IOException;
    }

    private final ExperienceOrbTracking tracker;
    private final Source source;
    private final int rangePercentage;
    private final Thread owner = Thread.currentThread();
    private boolean attached, retired;
    private Present latest, firstResumedTurn;

    public PlayOrbTracking(ExperienceOrbTracking tracker, Source source, int rangePercentage) {
        this.tracker = Objects.requireNonNull(tracker);
        this.source = Objects.requireNonNull(source);
        if (rangePercentage < 10 || rangePercentage > 1000)
            throw new IllegalArgumentException("entity broadcast range outside 10..1000%");
        this.rangePercentage = rangePercentage;
    }

    void attach() {
        own();
        if (attached || retired) throw new IllegalStateException("orb observer lease already used");
        attached = true;
    }
    void close() {
        own(); retired = true; latest = firstResumedTurn = null; // Never queue new traffic on disconnect.
    }

    List<byte[]> observe(AuthoritativeMovement.Snapshot viewer, PlayerChunkView view) throws IOException {
        installed();
        if (retired) return List.of();
        Optional<Sample> sample;
        if (firstResumedTurn != null) {
            sample = Optional.of(firstResumedTurn);
            firstResumedTurn = null;
        } else sample = source.observe(viewer);
        if (sample.isEmpty()) return List.of();
        switch (sample.orElseThrow()) {
            case Removed ignored -> {
                retired = true; latest = null;
                return tracker.remove();
            }
            case Present frame -> {
                latest = frame;
                var pairing = pair(viewer, view, frame);
                var changes = tracker.tick(frame.orb(), frame.entityTicking());
                if (pairing.isEmpty()) return changes;
                if (changes.isEmpty()) return pairing;
                var both = new ArrayList<byte[]>(pairing.size() + changes.size());
                both.addAll(pairing); both.addAll(changes);
                return List.copyOf(both);
            }
        }
    }

    /** The world tracker may advance during configuration, but the closed Play listener gets nothing. */
    void whileConfiguring(AuthoritativeMovement.Snapshot viewer, PlayerChunkView oldView) throws IOException {
        observe(viewer, oldView);
    }

    /** Reset only the viewer's membership and recompute pairing against the fresh view, before post effects. */
    List<byte[]> resume(AuthoritativeMovement.Snapshot viewer, PlayerChunkView freshView) throws IOException {
        installed();
        if (retired) return List.of();
        tracker.forgetViewerForRegistryResume();
        var sample = source.observe(viewer);
        if (sample.isPresent()) {
            switch (sample.orElseThrow()) {
                case Removed ignored -> {
                    retired = true; latest = null;
                    tracker.remove(); // viewer membership already empty; no stale remove packet
                    return List.of();
                }
                case Present frame -> latest = firstResumedTurn = frame;
            }
        }
        // Resume only pairs (items_see), it doesn't run sendEntityChanges. The next real owner turn
        // is responsible for new movement/dirty flags, never replay the previous listener's deltas.
        return latest == null ? List.of() : pair(viewer, freshView, latest);
    }

    private List<byte[]> pair(AuthoritativeMovement.Snapshot viewer, PlayerChunkView view, Present frame) throws IOException {
        var pose = frame.orb().pose();
        Vec p = pose.position();
        var chunk = ChunkPos.containing(p.x(),p.z());
        var state = new ExperienceOrbTracking.ChunkState(chunk, frame.accessible(), frame.opening(),
                frame.comingFull(), view.sent(chunk), frame.readyToSend() || view.pending(chunk));
        var at = viewer.position();
        var perspective = new ExperienceOrbTracking.Viewer(true, at.x(), at.z(),
                view.layout().orElseThrow(), rangePercentage);
        return tracker.refresh(pose, perspective, state);
    }

    private void installed() {
        own();
        if (!attached) throw new IllegalStateException("orb observer not attached");
    }
    private void own() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("orb observer is world-owner-thread state");
    }
}
