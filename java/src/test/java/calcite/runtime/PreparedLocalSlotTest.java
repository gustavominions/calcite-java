package calcite.runtime;

import calcite.plugin.PreparedSlotAbiFixture;
import calcite.wire.ConfigurationPackets;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.LoginPackets;
import calcite.wire.MinecraftProtocol;
import calcite.wire.PacketReader;
import calcite.wire.PacketRegistry;
import calcite.wire.PlayHeldInputPackets;
import calcite.wire.PlayJoinBootstrap;
import calcite.wire.PlayJoinPackets;
import calcite.wire.PlayMovementPackets;
import calcite.world.PreparedWorldEditTest;
import calcite.world.PreparedWorldLifecycleTest;
import calcite.world.SavedWorldStart;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

public final class PreparedLocalSlotTest {
    private static final UUID PLAYER = new UUID(501, 819);
    private static final int ENTITY = 606;
    private static final Result ADMITTED = new Result(new LoginPackets.Profile(PLAYER, "PreparedPlayer", List.of()),
            ConfigurationPackets.ClientInformation.defaults(), Optional.empty(), true);

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("prepared-local-held");
        try {
            var optedIn = Files.createDirectory(root.resolve("opted-in"));
            PreparedWorldEditTest.seed(optedIn, PLAYER);
            run(optedIn);
            var ordinary = Files.createDirectory(root.resolve("ordinary"));
            PreparedWorldEditTest.seed(ordinary, PLAYER);
            defaultRefuses(ordinary);
        } finally {
            try (var paths = Files.walk(root)) {
                for (var path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static void defaultRefuses(Path root) throws Exception {
        var channel = new Peer();
        try (var world = SavedWorldStart.openWithEditablePlayerContinuity(root);
             var scheduler = new RegionScheduler<Void>(1);
             var peers = Executors.newSingleThreadExecutor();
             var owner = PreparedWorldPlay.prepareEditable(world, ADMITTED, () -> 17, () -> ENTITY,
                     (result, saved, joined, position) -> PreparedWorldLifecycleTest.presentation(world, result,
                             saved, joined, position, null, true), (click, to, box) -> false)) {
            var loop = new Driver(scheduler);
            var running = peers.submit(() -> { owner.runLocal(channel); return null; });
            loop.until(owner, () -> channel.bootstrap != null);
            channel.reading();
            channel.select(8);
            loop.until(owner, running::isDone);
            try {
                running.get(5, TimeUnit.SECONDS);
                throw new AssertionError("ordinary prepared owner accepted a carried slot");
            } catch (ExecutionException rejected) {
                equal("unsupported Play transcript packet " + PlayHeldInputPackets.CARRIED, rejected.getCause().getMessage());
            }
            equal(List.of(), channel.corrections);
        }
    }

    private static void run(Path root) throws Exception {
        var abi = new PreparedSlotAbiFixture(PLAYER);
        Path playerFile = root.resolve("players/data").resolve(PLAYER + ".dat");
        Path region = root.resolve("dimensions/minecraft/overworld/region/r.0.0.mca");
        byte[] untouched = Files.readAllBytes(playerFile), chunk = Files.readAllBytes(region);
        var channel = new Peer();
        try (var world = SavedWorldStart.openWithEditablePlayerContinuity(root);
             var scheduler = new RegionScheduler<Void>(1);
             var storage = Executors.newSingleThreadExecutor();
             var peers = Executors.newSingleThreadExecutor()) {
            var loop = new Driver(scheduler);
            try (var owner = storage.submit(() -> PreparedWorldPlay.prepareEditableWithLocalSlot(
                    world, ADMITTED, () -> 17, () -> ENTITY,
                    (result, saved, joined, position) -> PreparedWorldLifecycleTest.presentation(world, result,
                            saved, joined, position, null, true),
                    (profile, entity, snapshot, oldSlot, next) -> abi.veto(loop.active, profile, entity,
                            snapshot, oldSlot, next))).get(10, TimeUnit.SECONDS)) {
                var running = peers.submit(() -> { owner.runLocal(channel); return null; });
                try {
                    loop.until(owner, () -> channel.bootstrap != null);
                    equal(2, channel.bootstrap.prefix().heldSlot());
                    channel.reading();
                    channel.select(8); // Before teleport acknowledgement / ready Play.
                    loop.tick(owner);
                    equal(List.of(), abi.observed());
                    equal(List.of(), channel.corrections);

                    var warp = channel.bootstrap.position();
                    channel.offer(PlayMovementPackets.write(new PlayMovementPackets.TeleportAccepted(warp.teleportId(),
                            warp.x(), warp.y(), warp.z(), warp.yaw(), warp.pitch())));
                    channel.offer(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
                    loop.until(owner, () -> channel.chunkSent && owner.snapshot().orElseThrow().loaded());
                    for (int slot : new int[]{9, 2, 8, 7, 8, 5}) channel.select(slot);
                    loop.until(owner, () -> channel.corrections.size() >= 2);
                    equal(List.of("2:8", "2:7", "7:8", "7:5"), abi.observed());
                    equal(List.of(2, 7), channel.corrections);
                    equal(0, channel.extraStockUpdates);
                    equal(true, java.util.Arrays.equals(untouched, Files.readAllBytes(playerFile)));
                } finally {
                    owner.close();
                }
                running.get(10, TimeUnit.SECONDS);
                storage.submit(() -> { owner.flush(); return null; }).get(10, TimeUnit.SECONDS);
            }
        }
        equal(true, java.util.Arrays.equals(chunk, Files.readAllBytes(region)));
        try (var reopened = SavedWorldStart.open(root)) {
            var placement = reopened.prepare(ADMITTED).begin(ADMITTED, () -> 17);
            equal(PlayerPlacement.State.READY, placement.tick());
            var saved = placement.commit(() -> ENTITY);
            equal(5, saved.selectedSlot());
            equal(2, StockPlayerSlots.restore(saved.savedData()).selected(2).count());
        }
        System.out.println("Prepared local slot: verified ABI decisions, owner corrections and durable accepted slot");
    }

    private static final class Driver {
        private final RegionScheduler<Void> scheduler;
        private RegionScheduler.Turn<Void> active;
        private long now;

        Driver(RegionScheduler<Void> scheduler) { this.scheduler = scheduler; }

        void tick(PreparedWorldPlay owner) {
            scheduler.tick(new RegionScheduler.Work<Void>() {
                @Override public void packets(RegionScheduler.Turn<Void> turn) {
                    if (turn.actor() == 0) return;
                    active = turn;
                    try { owner.tick(now++); }
                    finally { active = null; }
                }
                @Override public void world(RegionScheduler.Turn<Void> turn) {}
                @Override public void global(List<RegionScheduler.Escalation<Void>> work, RegionLayout.Snapshot layout) {}
                @Override public RegionScheduler.Placement barrier() {
                    return new RegionScheduler.Placement(List.of(new RegionLayout.Player(ENTITY, 0, 0, 0, 2, 0)), List.of());
                }
            });
        }

        void until(PreparedWorldPlay owner, BooleanSupplier condition) throws InterruptedException {
            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!condition.getAsBoolean() && System.nanoTime() < end) {
                tick(owner);
                if (!condition.getAsBoolean()) Thread.sleep(2);
            }
            equal(true, condition.getAsBoolean());
        }
    }

    private static final class Peer implements PreparedWorldPlay.LocalPeer {
        private static final byte[] END = new byte[0];
        private final Semaphore waiting = new Semaphore(0);
        private final ArrayBlockingQueue<byte[]> in = new ArrayBlockingQueue<>(8);
        private final CopyOnWriteArrayList<Integer> corrections = new CopyOnWriteArrayList<>();
        private volatile boolean chunkSent;
        private volatile int extraStockUpdates;
        private volatile PlayJoinBootstrap.Bootstrap bootstrap;

        @Override public void acknowledgePreparedSpawn() {}
        @Override public void joined(PlayJoinBootstrap.Bootstrap packets, List<byte[]> beforeChunks) {
            bootstrap = packets;
        }
        @Override public byte[] receive() throws IOException {
            waiting.release();
            try {
                byte[] next = in.take();
                return next == END ? null : next;
            } catch (InterruptedException cancelled) {
                Thread.currentThread().interrupt();
                throw new IOException(cancelled);
            }
        }
        @Override public void stopReading() { in.offer(END); }
        @Override public void send(byte[] body) throws IOException {
            String name = PacketRegistry.name(MinecraftProtocol.State.PLAY, PacketRegistry.Direction.CLIENTBOUND,
                    new PacketReader(body).varInt());
            if ("set_held_slot".equals(name)) corrections.add(PlayJoinPackets.readHeldSlot(body));
            else if ("chunk_batch_finished".equals(name)) chunkSent = true;
            else if ("container_set_slot".equals(name)) extraStockUpdates++;
        }
        void reading() throws InterruptedException { equal(true, waiting.tryAcquire(5, TimeUnit.SECONDS)); }
        void offer(byte[] packet) throws InterruptedException { equal(true, in.offer(packet)); reading(); }
        void select(int slot) throws InterruptedException {
            offer(PlayHeldInputPackets.write(new PlayHeldInputPackets.Carried((short) slot)));
        }
    }

    private static void equal(Object want, Object actual) {
        if (!java.util.Objects.equals(want, actual)) throw new AssertionError(want + " != " + actual);
    }
}
