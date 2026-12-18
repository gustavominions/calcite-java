package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.PlayMotionBinding;
import calcite.game.Vec3;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.PlayJoinBootstrap;
import calcite.wire.PlayJoinPackets;
import calcite.world.SavedWorldStart;
import java.io.IOException;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;

/** One explicit headless admission to a prepared saved Overworld. It never opens a listener. */
public final class PreparedWorldPlay implements AutoCloseable {
    public static final int VIEW_RADIUS = 2;
    private static final Duration WAIT = Duration.ofSeconds(5);

    @FunctionalInterface public interface JoinPackets {
        /** The caller supplies the bootstrap data from its local registry and prepared world. */
        PlayJoinBootstrap.Bootstrap snapshot(SavedWorldStart.Prepared saved, PlayerPlacement.Join joined,
                                             PlayJoinBootstrap.PlayerPosition position) throws IOException;
    }

    public interface LocalPeer extends BoundedPlayTranscript.PacketChannel {
        void acknowledgePreparedSpawn() throws IOException;
        void joined(PlayJoinBootstrap.Bootstrap bootstrap) throws IOException;
    }

    private record Entry(PlayerPlacement.Join join, AuthoritativeMovement motion) {}
    private final Result admitted;
    private final SavedWorldStart.PlayerSession lease;
    private final SavedWorldStart.Prepared prepared;
    private final ConfigSpawnBridge spawn;
    private final BoundedPlayTranscript play;
    private final AtomicBoolean peerUsed = new AtomicBoolean();
    private volatile boolean stopped;
    private final AtomicReference<Thread> owner = new AtomicReference<>();
    private Entry entry;

    /** Reserve and decode on the caller's storage lane, before starting any owner or peer work. */
    public static PreparedWorldPlay prepare(SavedWorldStart world, Result admitted, LongSupplier random,
                                            IntSupplier entityIds, JoinPackets packets) throws IOException {
        Objects.requireNonNull(random); Objects.requireNonNull(entityIds); Objects.requireNonNull(packets);
        var lease = world.reservePlayer(admitted);
        try { return new PreparedWorldPlay(admitted, lease, lease.prepare(), random, entityIds, packets); }
        catch (IOException | RuntimeException e) { lease.close(); throw e; }
    }

    private PreparedWorldPlay(Result admitted, SavedWorldStart.PlayerSession lease, SavedWorldStart.Prepared prepared,
                              LongSupplier random, IntSupplier entityIds, JoinPackets packets) {
        this.admitted = admitted;
        this.lease = lease;
        this.prepared = prepared;
        spawn = new ConfigSpawnBridge(new ConfigSpawnBridge.Host() {
            @Override public PlayerPlacement begin(Result source) throws IOException { return prepared.begin(source, random); }
            @Override public void recheckAdmission(Result source) throws IOException {
                if (source != admitted) throw new IOException("local placement changed admission");
            }
            @Override public int nextEntityId() { return entityIds.getAsInt(); }
            @Override public PlayJoinBootstrap.Bootstrap bootstrap(Result source, PlayerPlacement.Join joined) throws IOException {
                return bindPlacement(source, joined, packets);
            }
        }, 1, WAIT);
        play = new BoundedPlayTranscript(new BoundedPlayTranscript.Host() {
            @Override public BoundedPlayTranscript.Session open(Result source) throws IOException { return openPlay(source); }
            @Override public void closed(Result source, BoundedPlayTranscript.CloseInfo close) throws IOException {
                lease.drained(source, close);
            }
        }, 8, 8, WAIT);
    }

    private PlayJoinBootstrap.Bootstrap bindPlacement(Result source, PlayerPlacement.Join joined, JoinPackets packets) throws IOException {
        var walking = PlayJoinPackets.Abilities.of(PlayJoinPackets.GameMode.SURVIVAL);
        if (entry != null || !joined.dimension().equals("minecraft:overworld") ||
                joined.mode() != PlayJoinPackets.GameMode.SURVIVAL || !joined.abilities().equals(walking))
            throw new IOException("headless placement requires ordinary Overworld survival");
        var p = joined.position();
        var pos = new Vec3(p.x(), p.y(), p.z());
        var rotation = new AuthoritativeMovement.Angles(joined.rotation().yaw(), joined.rotation().pitch());
        var motion = new AuthoritativeMovement(prepared.collision(source, joined), pos, rotation);
        var teleport = motion.teleport(pos, rotation);
        var position = PlayJoinBootstrap.readPosition(PlayMotionBinding.encodeTeleport(teleport));
        var bootstrap = Objects.requireNonNull(packets.snapshot(prepared, joined, position));
        if (!position.equals(bootstrap.position()) || bootstrap.prefix().login().chunkRadius() != VIEW_RADIUS ||
                bootstrap.prefix().login().spawn().mode() != joined.mode() ||
                !bootstrap.prefix().abilities().equals(joined.abilities()) || bootstrap.prefix().heldSlot() != joined.selectedSlot())
            throw new IOException("headless bootstrap differs from the committed placement");
        entry = new Entry(joined, motion);
        return bootstrap;
    }

    private BoundedPlayTranscript.Session openPlay(Result source) throws IOException {
        var joined = entry.join();
        var motion = entry.motion();
        var columns = prepared.distanceCohort(joined);
        var center = columns.get(joined.chunk());
        if (center == null) throw new IOException("prepared view has no admitted center");
        var chunks = new SavedChunkViewSource(p -> Optional.ofNullable(columns.get(p)), 1, center);
        try {
            var view = new PlayerChunkView(chunks, PlayerChunkView.Rate.vanilla(), PlayerChunkView.DEFAULT_BYTES_PER_TICK);
            var anchor = prepared.realmAnchor(source, joined);
            return new BoundedPlayTranscript.Session(
                    new PlayMotionBinding(motion, () -> AuthoritativeMovement.Rules.DEFAULT, () -> true),
                    view, chunks, VIEW_RADIUS, 1, motion.snapshot(), (ignored, reply) -> {},
                    null, null, null, null, anchor);
        } catch (IOException | RuntimeException e) { chunks.close(); throw e; }
    }

    /** The single local peer runs off the owner lane. No login, credentials or registry exchange. */
    public void runLocal(LocalPeer peer) throws IOException {
        Objects.requireNonNull(peer);
        if (Thread.currentThread() == owner.get()) throw new IllegalStateException("headless peer cannot wait on its owner");
        if (stopped || !peerUsed.compareAndSet(false, true)) throw new IOException("headless peer unavailable");
        try (var pending = spawn.prepare(admitted)) {
            peer.acknowledgePreparedSpawn();
            peer.joined(pending.admit(admitted));
            play.run(admitted, peer);
        }
    }

    /** Drive at the caller's recorded owner time in milliseconds. */
    public void tick(long now) {
        bindOwner();
        if (stopped) throw new IllegalStateException("headless owner stopped");
        spawn.tick();
        play.tick(now);
    }

    public boolean playing() { return play.connected(); }

    public Optional<AuthoritativeMovement.Snapshot> snapshot() {
        if (Thread.currentThread() != owner.get()) throw new IllegalStateException("headless snapshot is owner only");
        return Optional.ofNullable(entry).map(e -> e.motion().snapshot());
    }

    /** Stop and capture the owner snapshot without waiting for or writing on the storage lane. */
    @Override public void close() {
        bindOwner();
        if (stopped) return;
        stopped = true;
        try { spawn.shutdownOnCoordinator(); }
        finally {
            try { play.shutdownOnCoordinator(); }
            finally { lease.close(); }
        }
    }

    /** Commit a drained pose on the caller's storage lane under the original world lease. */
    public void flush() throws IOException { lease.flush(); }

    private void bindOwner() {
        var here = Thread.currentThread();
        if (!owner.compareAndSet(null, here) && owner.get() != here)
            throw new IllegalStateException("headless owner thread changed");
    }
}
