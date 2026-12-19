package calcite.runtime;

import calcite.game.Vec3;
import calcite.plugin.PreparedPresenceAbiFixture;
import calcite.wire.ConfigurationPackets;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.LoginPackets;
import calcite.wire.PlayJoinBootstrap;
import calcite.wire.PlayMovementPackets;
import calcite.world.PreparedWorldEditTest;
import calcite.world.PreparedWorldLifecycleTest;
import calcite.world.SavedWorldStart;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

public final class PreparedLocalPresenceTest {
    private static final UUID PLAYER = new UUID(501, 819);
    private static final Result ADMITTED = new Result(new LoginPackets.Profile(PLAYER, "PreparedPlayer", List.of()),
            ConfigurationPackets.ClientInformation.defaults(), Optional.empty(), true);
    private static final Vec3 MOVED = new Vec3(8.375, 64, 8.625);

    public static void main(String[] args) throws Exception {
        Path parent = Files.createTempDirectory("prepared-presence");
        try {
            for (String scenario : List.of("clean", "configuration-eof", "observer-fault")) {
                Path root = Files.createDirectory(parent.resolve(scenario));
                PreparedWorldEditTest.seed(root, PLAYER);
                run(root, scenario);
            }
        } finally {
            try (var paths = Files.walk(parent)) {
                for (var p : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
        System.out.println("Prepared presence: bound join and quit ABI, connection retirement, and independent pose save");
    }

    private static void run(Path root, String scenario) throws Exception {
        var abi = new PreparedPresenceAbiFixture(PLAYER);
        var notices = new ArrayList<PreparedLocalPresence.Event>();
        var channel = new Peer(scenario.equals("configuration-eof"));
        try (var world = SavedWorldStart.openWithPlayerPoseContinuity(root);
             var scheduler = new RegionScheduler<Void>(1);
             var storage = Executors.newSingleThreadExecutor();
             var peers = Executors.newSingleThreadExecutor()) {
            var loop = new Driver(scheduler);
            var prepared = new PreparedWorldPlay[1];
            try (var owner = storage.submit(() -> PreparedWorldPlay.prepareWithLocalPresence(world, ADMITTED, () -> 17, () -> 8,
                    (result, saved, joined, position) -> PreparedWorldLifecycleTest.presentation(world, result,
                            saved, joined, position, null, false), event -> {
                        abi.observe(loop.turn, event.player(), event.name(), event.entity(), event.dimension(),
                                event.snapshot(), event.departure().isPresent());
                        notices.add(event);
                        if (scenario.equals("observer-fault")) prepared[0].close(); // Must retire observer, not the owner.
                    })).get(10, TimeUnit.SECONDS)) {
                prepared[0] = owner;
                var running = peers.submit(() -> { owner.runLocal(channel); return null; });
                if (channel.failAdmission) {
                    loop.until(owner, running::isDone);
                    try {
                        running.get(5, TimeUnit.SECONDS);
                        throw new AssertionError("failed configuration entered Play");
                    } catch (ExecutionException refused) {
                        equal("fixture configuration ended", refused.getCause().getMessage());
                    }
                    equal(List.of(), notices);
                    return;
                }
                loop.until(owner, () -> !notices.isEmpty());
                equal("PreparedPlayer", notices.getFirst().name());
                equal(Optional.empty(), notices.getFirst().departure());
                channel.reading();
                var warp = channel.bootstrap.position();
                channel.offer(PlayMovementPackets.write(new PlayMovementPackets.TeleportAccepted(warp.teleportId(),
                        warp.x(), warp.y(), warp.z(), warp.yaw(), warp.pitch())));
                channel.offer(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
                channel.offer(PlayMovementPackets.write(new PlayMovementPackets.PositionRotation(
                        MOVED.x(), MOVED.y(), MOVED.z(), 31, -9, 1)));
                loop.until(owner, () -> owner.snapshot().orElseThrow().position().equals(MOVED));
                channel.stopReading(); // Real peer EOF, not synthetic owner close.
                loop.until(owner, running::isDone);
                running.get(5, TimeUnit.SECONDS);
                if (scenario.equals("observer-fault")) {
                    equal(1, notices.size());
                    equal("cannot drive the prepared owner inside its presence callback",
                            owner.localPresenceFault().orElseThrow().getMessage());
                } else {
                    equal(2, notices.size());
                    equal(Optional.of(BoundedPlayTranscript.CloseReason.PEER_EOF), notices.getLast().departure());
                    equal(MOVED, notices.getLast().snapshot().position());
                    equal(Optional.empty(), owner.localPresenceFault());
                }
                owner.close(); // Cannot emit a second quit.
                storage.submit(() -> { owner.flush(); return null; }).get(5, TimeUnit.SECONDS);
            }
        }
        try (var reopened = SavedWorldStart.open(root)) {
            var placement = reopened.prepare(ADMITTED).begin(ADMITTED, () -> 17);
            equal(PlayerPlacement.State.READY, placement.tick());
            var saved = placement.commit(() -> 8).position();
            equal(MOVED, new Vec3(saved.x(), saved.y(), saved.z()));
        }
    }

    private static final class Driver {
        private final RegionScheduler<Void> scheduler;
        private long now;
        private RegionScheduler.Turn<Void> turn;

        Driver(RegionScheduler<Void> scheduler) { this.scheduler = scheduler; }

        void until(PreparedWorldPlay owner, BooleanSupplier condition) throws InterruptedException {
            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!condition.getAsBoolean() && System.nanoTime() < end) {
                scheduler.tick(new RegionScheduler.Work<Void>() {
                    @Override public void packets(RegionScheduler.Turn<Void> current) {
                        if (current.actor() == 0) return;
                        turn = current;
                        try { owner.tick(now++); }
                        finally { turn = null; }
                    }
                    @Override public void world(RegionScheduler.Turn<Void> current) {}
                    @Override public void global(List<RegionScheduler.Escalation<Void>> work, RegionLayout.Snapshot layout) {}
                    @Override public RegionScheduler.Placement barrier() {
                        return new RegionScheduler.Placement(List.of(new RegionLayout.Player(8, 0, 0, 0, 2, 0)), List.of());
                    }
                });
                if (!condition.getAsBoolean()) Thread.sleep(2);
            }
            equal(true, condition.getAsBoolean());
        }
    }

    private static final class Peer implements PreparedWorldPlay.LocalPeer {
        private static final byte[] END = new byte[0];
        private final Semaphore waiting = new Semaphore(0);
        private final ArrayBlockingQueue<byte[]> in = new ArrayBlockingQueue<>(8);
        private final boolean failAdmission;
        private volatile PlayJoinBootstrap.Bootstrap bootstrap;

        Peer(boolean failAdmission) { this.failAdmission = failAdmission; }
        @Override public void acknowledgePreparedSpawn() throws IOException {
            if (failAdmission) throw new IOException("fixture configuration ended");
        }
        @Override public void joined(PlayJoinBootstrap.Bootstrap packets, List<byte[]> beforeChunks) { bootstrap = packets; }
        @Override public byte[] receive() throws IOException {
            waiting.release();
            try {
                byte[] packet = in.take();
                return packet == END ? null : packet;
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IOException(interrupted);
            }
        }
        @Override public void stopReading() { in.offer(END); }
        @Override public void send(byte[] body) {}
        void reading() throws InterruptedException { equal(true, waiting.tryAcquire(5, TimeUnit.SECONDS)); }
        void offer(byte[] packet) throws InterruptedException { equal(true, in.offer(packet)); reading(); }
    }

    private static void equal(Object expected, Object actual) {
        if (!java.util.Objects.equals(expected, actual)) throw new AssertionError(expected + " != " + actual);
    }
}
