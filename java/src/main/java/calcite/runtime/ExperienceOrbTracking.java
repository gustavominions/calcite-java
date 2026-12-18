package calcite.runtime;

import calcite.wire.PackedVelocity.Vec;
import calcite.wire.PlayEntityPackets;
import calcite.wire.PlayEntityMetadata;
import calcite.world.ChunkPos;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import static calcite.wire.PlayEntityPackets.*;

/**
 * Owner-thread pairing and sendChanges for one unmounted, unnamed experience orb and one viewer.
 * The world owner supplies chunk readiness, sight refresh events and authoritative orb snapshots.
 */
public final class ExperienceOrbTracking {
    public static final int RANGE_CHUNKS = 6, UPDATE_INTERVAL = 20;
    private static final int NEAR = 33;
    private static final double MOVE_EPSILON_SQUARED = 7.6293945e-6f;

    /** Immutable authoritative values; no physics or new position is inferred here. */
    public record Pose(Vec position, Vec velocity, float yaw, float pitch, boolean onGround) {
        public Pose {
            Objects.requireNonNull(position); Objects.requireNonNull(velocity);
            positionCoordinate(position.x()); positionCoordinate(position.y()); positionCoordinate(position.z());
            if (!finite(velocity) || !Float.isFinite(yaw) || !Float.isFinite(pitch))
                throw new IllegalArgumentException("non-finite orb pose");
        }
    }
    public record Values(byte flags, boolean floating, int frozenTicks, int value) {}
    /** Keep explicit dirty bits: original pending changes can end at the value last transmitted. */
    public record Tick(Pose pose, Values values, boolean flagsDirty, boolean frozenDirty, boolean valueDirty,
                       boolean needsSync, boolean syncPosition, boolean syncVelocity, boolean precise) {
        public Tick { Objects.requireNonNull(pose); Objects.requireNonNull(values); }
        public static Tick unchanged(Pose pose, Values values) {
            return new Tick(pose, values, false, false, false, false, false, false, false);
        }
    }
    /** Same-level, active Play facts supplied in the original owner's visibility phase. */
    public record Viewer(boolean inWorld, double x, double z, PlayerChunkView.View view, int rangePercentage) {
        public Viewer {
            Objects.requireNonNull(view);
            positionCoordinate(x); positionCoordinate(z);
            if (rangePercentage < 10 || rangePercentage > 1000)
                throw new IllegalArgumentException("entity broadcast range outside 10..1000%");
        }
    }
    /** Chunk accessibility and opening facts come from the level, sent state from the viewer. */
    public record ChunkState(ChunkPos chunk, boolean accessible, boolean opening, boolean comingFull,
                             boolean sent, boolean readyToSend) {
        public ChunkState { Objects.requireNonNull(chunk); }
    }
    private record Section(ChunkPos column, int y) {
        static Section of(Vec pos) {
            return new Section(ChunkPos.containing(pos.x(), pos.z()), (int)Math.floor(pos.y()) >> 4);
        }
    }

    private final Thread owner = Thread.currentThread();
    private final int entity, entityType;
    private final UUID uuid;
    private Vec base, sentVelocity;
    private byte sentYaw, sentPitch, flags;
    private boolean wasOnGround, lastGravity, floating, known, removed, sectionChanged;
    private int frozenTicks, value, tickCount, teleportDelay;
    private Section section;

    public ExperienceOrbTracking(int entity, UUID uuid, int experienceOrbType, Pose initial, Values values) {
        if (entity < 0 || experienceOrbType < 0) throw new IllegalArgumentException("negative entity or type ID");
        this.entity = entity; this.uuid = Objects.requireNonNull(uuid); entityType = experienceOrbType;
        base = initial.position(); sentVelocity = initial.velocity();
        sentYaw = packDegrees(initial.yaw()); sentPitch = packDegrees(initial.pitch());
        wasOnGround = initial.onGround(); section = Section.of(base);
        flags = values.flags(); floating = values.floating(); frozenTicks = values.frozenTicks(); value = values.value();
        // Tracker.make sets pairing's floating value, while lastGravity stays at its default false.
    }

    public boolean known() { owned(); return known; }
    public int trackerRuns() { owned(); return tickCount; }

    /**
     * Call when the source tracker would refresh visibility (movement of a viewer, a chunk
     * readiness transition, initial addition, or section movement). Pair before an ensuing tick.
     * The chunk must describe the orb's current authoritative column, not the cached spawn base.
     */
    public List<byte[]> refresh(Pose pose, Viewer viewer, ChunkState chunk) throws IOException {
        owned();
        if (removed) throw new IllegalStateException("orb already removed");
        Section now = Section.of(pose.position());
        if (!chunk.chunk().equals(now.column())) throw new IllegalArgumentException("not the orb's current chunk");
        if (!now.equals(section)) { section = now; sectionChanged = true; }
        if (!viewer.inWorld()) return List.of();
        boolean visible = visible(pose.position(), viewer, chunk);
        if (visible == known) return List.of();
        if (!visible) {
            var remove = encode(new Remove(List.of(entity)));
            known = false;
            return List.of(remove);
        }
        var frames = new ArrayList<byte[]>(4);
        frames.add(encode(new Bundle()));
        frames.add(encode(new Spawn(entity, uuid, entityType, base, sentVelocity,
                sentPitch, sentYaw, (byte)0, 0)));
        var fields = fields(flags != 0 ? flags : null, floating ? Boolean.TRUE : null,
                frozenTicks != 0 ? frozenTicks : null, value != 0 ? value : null);
        if (!fields.isEmpty()) frames.add(metadata(fields));
        frames.add(encode(new Bundle()));
        known = true;
        return List.copyOf(frames);
    }

    private static boolean visible(Vec position, Viewer viewer, ChunkState chunk) {
        int range = Math.min(viewer.rangePercentage() * (RANGE_CHUNKS * 16) / 100, viewer.view().radius() * 16);
        double dx = viewer.x() - position.x(), dz = viewer.z() - position.z();
        if (dx*dx + dz*dz > range*range || !chunk.accessible() || (chunk.opening() && !chunk.comingFull()))
            return false;
        if (chunk.sent()) return true;
        if (!viewer.view().sees(chunk.chunk())) return false;
        ChunkPos center = viewer.view().center();
        if (Math.abs((long)center.x() - chunk.chunk().x()) > NEAR
                || Math.abs((long)center.z() - chunk.chunk().z()) > NEAR) return false;
        return chunk.comingFull() || !chunk.readyToSend();
    }

    /** Apply the source tracker's send phase even with no viewers, to advance its pairing base. */
    public List<byte[]> tick(Tick sample, boolean entityTicking) throws IOException {
        owned();
        if (removed) throw new IllegalStateException("orb already removed");
        Pose p = sample.pose();
        if (!section.equals(Section.of(p.position())))
            throw new IllegalArgumentException("section movement needs a visibility refresh before ticking");
        if (!sectionChanged && !sample.needsSync() && !entityTicking) return List.of();
        sectionChanged = false;
        if (sample.syncPosition()) tickCount = tickCount / UPDATE_INTERVAL * UPDATE_INTERVAL + UPDATE_INTERVAL;
        Values values = sample.values();
        Boolean gravity = values.floating() != lastGravity ? values.floating() : null;
        var changes = fields(sample.flagsDirty() ? values.flags() : null, gravity,
                sample.frozenDirty() ? values.frozenTicks() : null, sample.valueDirty() ? values.value() : null);
        var out = new ArrayList<byte[]>(4);
        if (sample.needsSync() || tickCount % UPDATE_INTERVAL == 0 || !changes.isEmpty()) {
            byte yaw = packDegrees(p.yaw()), pitch = packDegrees(p.pitch());
            boolean turned = yaw != sentYaw || pitch != sentPitch;
            boolean sendPosition = differenceSquared(p.position(), base) >= MOVE_EPSILON_SQUARED || tickCount % 60 == 0;
            Packet move = null;
            boolean sentPosition = false, sentRotation = false;
            teleportDelay++;
            if (sample.precise() || teleportDelay > 400 || p.onGround() != wasOnGround) {
                wasOnGround = p.onGround(); teleportDelay = 0;
                move = absolute(p);
                sentPosition = sentRotation = true;
            } else if (sendPosition) {
                long x = relative(p.position().x(), base.x()), y = relative(p.position().y(), base.y());
                long z = relative(p.position().z(), base.z());
                if (big(x) || big(y) || big(z)) {
                    move = absolute(p); sentRotation = true;
                } else {
                    move = new Delta(entity, p.onGround(), new LinearDelta(new Offset((short)x, (short)y, (short)z)),
                            turned ? Optional.of(new PackedAngles(yaw, pitch)) : Optional.empty());
                    sentRotation = turned;
                }
                sentPosition = true;
            } else if (turned) {
                move = new Rotation(entity, p.onGround(), new PackedAngles(yaw, pitch));
                sentRotation = true;
            }
            Vec velocity = p.velocity();
            double diff = differenceSquared(velocity, sentVelocity);
            if (diff > 1.0e-7 || (diff > 0 && squared(velocity) == 0)) {
                sentVelocity = velocity;
                if (known) out.add(encode(new Velocity(entity, false, velocity)));
            }
            if (known && move != null) out.add(encode(move));
            if (!changes.isEmpty()) {
                if (sample.flagsDirty()) flags = values.flags();
                if (sample.frozenDirty()) frozenTicks = values.frozenTicks();
                if (sample.valueDirty()) value = values.value();
                if (gravity != null) floating = lastGravity = gravity;
                if (known) out.add(metadata(changes));
            }
            if (sentPosition) base = p.position();
            if (sentRotation) { sentYaw = yaw; sentPitch = pitch; }
        }
        tickCount++;
        if (known && sample.syncVelocity()) out.add(encode(new Velocity(entity, false, p.velocity())));
        return List.copyOf(out);
    }

    /** The replacement client listener has no known entities; preserve the still-live tracker. */
    void forgetViewerForRegistryResume() {
        owned();
        if (removed) throw new IllegalStateException("orb already removed");
        known = false; // Upstream removes the seenBy entry, not the entity or a Play packet.
    }

    /** The tracker ends permanently when the represented orb is removed or untracked by the level. */
    public List<byte[]> remove() throws IOException {
        owned();
        if (removed) return List.of();
        var out = known ? List.of(encode(new Remove(List.of(entity)))) : List.<byte[]>of();
        removed = true; known = false;
        return out;
    }

    private Packet absolute(Pose p) {
        return new Sync(entity, new LinearPosition(p.position()), new Angles(p.yaw(), p.pitch(), 0), p.onGround());
    }
    private byte[] metadata(List<PlayEntityMetadata.Field> fields) throws IOException {
        return PlayEntityMetadata.write(new PlayEntityMetadata.Update(entity, fields));
    }
    private static List<PlayEntityMetadata.Field> fields(Byte flags, Boolean gravity, Integer frozen, Integer value) {
        var out = new ArrayList<PlayEntityMetadata.Field>(4);
        if (flags != null) out.add(new PlayEntityMetadata.Field(0, new PlayEntityMetadata.Tiny(flags)));
        if (gravity != null) out.add(new PlayEntityMetadata.Field(5, new PlayEntityMetadata.Flag(gravity)));
        if (frozen != null) out.add(new PlayEntityMetadata.Field(7, new PlayEntityMetadata.IntegerField(1, frozen)));
        if (value != null) out.add(new PlayEntityMetadata.Field(8, new PlayEntityMetadata.IntegerField(1, value)));
        return out;
    }
    private static byte[] encode(Packet p) throws IOException { return PlayEntityPackets.write(p); }
    private static boolean finite(Vec v) {
        return Double.isFinite(v.x()) && Double.isFinite(v.y()) && Double.isFinite(v.z());
    }
    private static void positionCoordinate(double x) {
        if (!Double.isFinite(x) || x <= Integer.MIN_VALUE || x >= Integer.MAX_VALUE)
            throw new IllegalArgumentException("orb or viewer coordinate outside finite block range");
    }
    private static long relative(double a, double b) { return Math.round(a * 4096) - Math.round(b * 4096); }
    private static boolean big(long n) { return n < Short.MIN_VALUE || n > Short.MAX_VALUE; }
    private static double squared(Vec v) { return v.x()*v.x() + v.y()*v.y() + v.z()*v.z(); }
    private static double differenceSquared(Vec a, Vec b) {
        double x=a.x()-b.x(), y=a.y()-b.y(), z=a.z()-b.z();
        return x*x + y*y + z*z;
    }
    private void owned() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("orb tracker is world-owner-thread state");
    }
}
