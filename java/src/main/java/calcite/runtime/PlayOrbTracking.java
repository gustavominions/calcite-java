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
        own(); retired = true; // On disconnect, never queue new traffic to the departed peer.
    }

    List<byte[]> observe(AuthoritativeMovement.Snapshot viewer, PlayerChunkView view) throws IOException {
        own();
        if (!attached) throw new IllegalStateException("orb observer not attached");
        if (retired) return List.of();
        var sample = source.observe(viewer);
        if (sample.isEmpty()) return List.of();
        switch (sample.orElseThrow()) {
            case Removed ignored -> {
                retired = true;
                return tracker.remove();
            }
            case Present frame -> {
                var pose = frame.orb().pose();
                Vec p = pose.position();
                var chunk = ChunkPos.containing(p.x(),p.z());
                var state = new ExperienceOrbTracking.ChunkState(chunk, frame.accessible(), frame.opening(),
                        frame.comingFull(), view.sent(chunk), frame.readyToSend() || view.pending(chunk));
                var at = viewer.position();
                // This host is owner-bound only after VERIFIED Play admission. As in Calcite,
                // waiting on initial position/player_loaded or a dead player is not a second
                // independent "in world" gate for the entity's tracking check.
                var perspective = new ExperienceOrbTracking.Viewer(true, at.x(), at.z(),
                        view.layout().orElseThrow(), rangePercentage);
                var pairing = tracker.refresh(pose, perspective, state);
                var changes = tracker.tick(frame.orb(), frame.entityTicking());
                if (pairing.isEmpty()) return changes;
                if (changes.isEmpty()) return pairing;
                var both = new ArrayList<byte[]>(pairing.size() + changes.size());
                both.addAll(pairing); both.addAll(changes);
                return List.copyOf(both);
            }
        }
    }
    private void own() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("orb observer is world-owner-thread state");
    }
}
