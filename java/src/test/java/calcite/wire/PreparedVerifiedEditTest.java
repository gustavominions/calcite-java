package calcite.wire;

import calcite.runtime.PlayerSaveFiles;
import calcite.runtime.PreparedWorldPlay;
import calcite.runtime.SavedPlayerPosition.Position;
import calcite.runtime.SavedPlayerPosition.Rotation;
import calcite.runtime.SavedOrdinaryPlacement;
import calcite.runtime.StockPlayerSlots;
import calcite.wire.LoginConfigurationSession.PreparedScope;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.world.AnvilCompression;
import calcite.world.AnvilRegionFile;
import calcite.world.BlockPos;
import calcite.world.ChunkNbtDocument;
import calcite.world.ChunkPacket;
import calcite.world.PreparedWorldLifecycleTest;
import calcite.world.RuntimePalette;
import calcite.world.SavedWorldStart;
import calcite.world.SavedWorldStartTest;
import calcite.world.StockItemData;
import calcite.world.VanillaWorldRegistries;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.InvocationTargetException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static calcite.wire.NbtCodec.*;

/** Clean edit/reopen through the post-verifier fixture scope, not a transport or cross-file atomicity test. */
public final class PreparedVerifiedEditTest {
    private static final UUID ID = new UUID(501, 832);
    private static final Result ADMITTED = new Result(new LoginPackets.Profile(ID, "VerifiedEditor", List.of()),
            ConfigurationPackets.ClientInformation.defaults(), Optional.empty(), true);
    private static final Result FINISHED = new Result(ADMITTED.profile(), ADMITTED.clientInformation(),
            Optional.of("verified-edit-fixture"), true);
    private static final BlockPos SUPPORT = new BlockPos(10, 63, 8), TARGET = new BlockPos(10, 64, 8);
    private static final int SLOT = 2, INVENTORY_SLOT = 36 + SLOT;
    private static final VanillaWorldRegistries REGISTRIES = VanillaWorldRegistries.v26_4_1();
    private static final ScalarItemStacks.Stack TWO = new ScalarItemStacks.Stack(
            StockItemData.id("minecraft:glowstone"), 2, List.of());
    private static final int PLACED = REGISTRIES.blockStates().decode(new StringTag("minecraft:glowstone"));
    private enum Route { STAGED, PEER, REJECT_HELD }

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("calcite-verified-edit");
        try {
            var staged = replay(Files.createDirectory(root.resolve("staged")), Route.STAGED);
            var peer = replay(Files.createDirectory(root.resolve("peer")), Route.PEER);
            equal(staged.size(), peer.size());
            for (int i = 0; i < staged.size(); i++) bytes(staged.get(i), peer.get(i));
            equal(List.of(), replay(Files.createDirectory(root.resolve("rejected")), Route.REJECT_HELD));
            System.out.println("Prepared verified edit: peer and staged placement match, including light, stock, ACK and reopen");
        } finally {
            try (var paths = Files.walk(root)) {
                for (var path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static List<byte[]> replay(Path root, Route route) throws Exception {
        var regions = root.resolve("dimensions/minecraft/overworld/region");
        var player = root.resolve("players/data/" + ID + ".dat");
        var region = regions.resolve("r.0.0.mca");
        seed(root, regions);
        byte[] initialPlayer = Files.readAllBytes(player), initialRegion = Files.readAllBytes(region);
        var frames = exercise(root, player, region, initialPlayer, initialRegion, route);
        if (route == Route.REJECT_HELD) {
            equal(false, Files.exists(player.resolveSibling(ID + ".dat_old")));
            return frames;
        }
        bytes(initialPlayer, Files.readAllBytes(player.resolveSibling(ID + ".dat_old")));
        try (var world = SavedWorldStart.open(root)) {
            var prepared = world.prepare(ADMITTED);
            var plan = prepared.begin(ADMITTED, () -> 17);
            equal(calcite.runtime.PlayerPlacement.State.READY, plan.tick());
            var reopened = plan.commit(() -> 702);
            equal(ID, reopened.player());
            equal(1, StockPlayerSlots.restore(reopened.savedData()).selected(SLOT).count());
            var light = prepared.packet(TARGET.chunk()).orElseThrow().light();
            var update = ChunkPacket.LightUpdate.decode(frames.stream()
                    .filter(body -> FixturePipe.nameOf(body).equals("light_update")).findFirst().orElseThrow()).light();
            var savedBlockMask = BitSet.valueOf(light.blockMask());
            var updatedBlockMask = BitSet.valueOf(update.blockMask());
            var emittedBlock = update.block();
            equal(true, !emittedBlock.isEmpty());
            equal(updatedBlockMask.cardinality(), emittedBlock.size());
            int index = 0;
            for (int y = updatedBlockMask.nextSetBit(0); y >= 0; y = updatedBlockMask.nextSetBit(y + 1)) {
                equal(true, savedBlockMask.get(y));
                bytes(light.block().get(savedBlockMask.get(0, y).cardinality()), emittedBlock.get(index++));
            }
        }
        try (var file = AnvilRegionFile.openReadOnly(regions, 0, 0)) {
            var doc = ChunkNbtDocument.readFrom(file, TARGET.chunk()).orElseThrow();
            equal(PLACED, palette(doc, TARGET).get(TARGET.x() & 15, TARGET.y() & 15, TARGET.z() & 15));
        }
        return frames;
    }

    private static List<byte[]> exercise(Path root, Path player, Path region, byte[] initialPlayer,
                                         byte[] initialRegion, Route route)
            throws Exception {
        boolean peer = route != Route.STAGED;
        var active = new AtomicReference<PreparedWorldPlay>();
        var pipe = new FixturePipe();
        try (var world = SavedWorldStart.openWithEditablePlayerContinuity(root);
             var storage = Executors.newSingleThreadExecutor();
             var reader = Executors.newSingleThreadExecutor()) {
            var setup = PreparedWorldPlay.verifiedPreparation(receipt -> {
                try {
                    return storage.submit(() -> {
                        PreparedWorldPlay.JoinPackets packets = (result, saved, joined, position) -> {
                            if (result != FINISHED) throw new AssertionError("editable presentation used the prepare snapshot");
                            return PreparedWorldLifecycleTest.presentation(world, result, saved, joined, position, null, true);
                        };
                        SavedOrdinaryPlacement.Site site = (click, to, box) ->
                                click.hit().pos().pack() == SUPPORT.pack() && to.equals(TARGET);
                        return peer
                                ? PreparedWorldPlay.prepareEditableWithPeerPlacement(world, receipt.result(), () -> 17,
                                        () -> 701, packets, site)
                                : PreparedWorldPlay.prepareEditable(world, receipt.result(), () -> 17, () -> 701, packets, site);
                    }).get(5, TimeUnit.SECONDS);
                } catch (Exception failure) {
                    if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
                    throw new IOException("fixture editable preparation failed", failure);
                }
            }, active::set);
            var running = reader.submit(() -> {
                try (var scope = new PreparedScope(setup,false)) {
                    scope.prepare(ADMITTED);
                    completePlay(scope, pipe);
                }
                return null;
            });
            try {
                long timeout = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (!pipe.reading.tryAcquire()) {
                    if (running.isDone()) {
                        running.get();
                        throw new AssertionError("prepared Play ended before read");
                    }
                    if (System.nanoTime() >= timeout) throw new AssertionError("prepared edit did not enter Play");
                    var owner = active.get();
                    if (owner != null) owner.tick(0);
                    Thread.sleep(1);
                }
                var owner = Objects.requireNonNull(active.get());
                var stock = pipe.await("container_set_content");
                bytes(pinned("prepared-interaction-cancel-native.tsv", "inventory"), stock);
                var content = PlayContainerPackets.readContent(stock, ScalarItemStacks.builtin().stockLiteralCodec());
                equal(TWO, content.slots().get(INVENTORY_SLOT));
                var warp = PlayJoinBootstrap.readPosition(pipe.await("player_position"));
                if (peer) {
                    pipe.send(PlayBlockUsePackets.write(click(22)));
                    owner.tick(25);
                    equal(0L, pipe.count("block_update"));
                    equal(0L, pipe.count("container_set_slot"));
                    equal(0L, pipe.count("block_changed_ack"));
                }
                pipe.send(new PlayMovementPackets.TeleportAccepted(warp.teleportId(), warp.x(), warp.y(), warp.z(),
                        warp.yaw(), warp.pitch()));
                pipe.send(new PlayMovementPackets.PlayerLoaded());
                owner.tick(50);
                var state = owner.snapshot().orElseThrow();
                equal(true, state.loaded() && !state.awaitingTeleport());
                pipe.await("chunk_batch_finished");

                if (route == Route.REJECT_HELD) {
                    pipe.send(PlayHeldInputPackets.write(new PlayHeldInputPackets.Carried((short) 3)));
                    owner.tick(100);
                    try {
                        running.get(5, TimeUnit.SECONDS);
                        throw new AssertionError("prepared placement enabled a different packet");
                    } catch (ExecutionException failure) {
                        Throwable cause = failure;
                        while (cause != null && !(cause instanceof ProtocolException)) cause = cause.getCause();
                        if (cause == null || !cause.getMessage().startsWith("unsupported Play transcript packet"))
                            throw failure;
                    }
                    equal(0L, pipe.count("block_update"));
                    equal(0L, pipe.count("container_set_slot"));
                    bytes(initialPlayer, Files.readAllBytes(player));
                    bytes(initialRegion, Files.readAllBytes(region));
                    return List.of();
                }
                if (peer) pipe.send(PlayBlockUsePackets.write(click(23)));
                else owner.placeOnNextTick(click(23));
                owner.tick(100);
                equal(new PlayBlockActionPackets.Update(TARGET.pack(), PLACED),
                        PlayBlockActionPackets.readResponse(pipe.await("block_update")));
                equal(TARGET.chunk(), ChunkPacket.LightUpdate.decode(pipe.await("light_update")).position());
                bytes(pinned("stock-held-placement-calcite-26.4.1.tsv", "consumed-slot"), pipe.await("container_set_slot"));
                equal(0L, pipe.count("block_changed_ack"));
                owner.tick(150);
                bytes(pinned("stock-held-placement-calcite-26.4.1.tsv", "ack-23"), pipe.await("block_changed_ack"));
                bytes(initialPlayer, Files.readAllBytes(player));
                bytes(initialRegion, Files.readAllBytes(region));
            } finally {
                if (active.get() != null) active.get().close();
                else pipe.stop();
            }
            running.get(5, TimeUnit.SECONDS);
            equal(1L, pipe.count("container_set_slot"));
            equal(1L, pipe.count("block_changed_ack"));
            bytes(initialPlayer, Files.readAllBytes(player));
            bytes(initialRegion, Files.readAllBytes(region));
            storage.submit(() -> { active.get().flush(); return null; }).get(5, TimeUnit.SECONDS);
        }
        return pipe.sent.stream().filter(body -> List.of("block_update", "light_update",
                "container_set_slot", "block_changed_ack").contains(FixturePipe.nameOf(body))).toList();
    }

    private static PlayBlockUsePackets.UseItemOn click(int sequence) {
        return new PlayBlockUsePackets.UseItemOn(0, SUPPORT.pack(), 1, .5f, 1f, .5f, false, false, sequence);
    }

    private static void seed(Path root, Path regions) throws Exception {
        SavedWorldStartTest.setUp(root);
        try (var file = AnvilRegionFile.open(regions, 0, 0, false)) {
            var doc = ChunkNbtDocument.readFrom(file, SUPPORT.chunk()).orElseThrow();
            var palette = palette(doc, SUPPORT);
            palette.set(SUPPORT.x() & 15, SUPPORT.y() & 15, SUPPORT.z() & 15,
                    REGISTRIES.blockStates().decode(new StringTag("minecraft:stone")));
            var section = doc.section(SUPPORT.y() >> 4).orElseThrow();
            doc.withSection(section.withPalette(RuntimePalette.Kind.BLOCK_STATES, REGISTRIES.blockStates(), palette))
                    .writeTo(file, AnvilCompression.DEFLATE, 81);
        }
        var row = new java.util.LinkedHashMap<>(StockItemData.toSaved(TWO).children());
        row.put("Slot", new ByteTag((byte)SLOT));
        var data = new CompoundTag(Map.of("Inventory", new ListTag(10, List.of(new CompoundTag(row))),
                "SelectedItemSlot", new IntTag(SLOT)));
        var files = new PlayerSaveFiles(root.resolve("players/data"), Clock.systemUTC());
        files.save(ID, PlayerSaveFiles.withPose(data, "minecraft:overworld", new Position(8.5, 64, 8.5),
                new Rotation(90, 0)));
    }

    private static RuntimePalette palette(ChunkNbtDocument doc, BlockPos pos) throws IOException {
        return doc.section(pos.y() >> 4).orElseThrow()
                .palette(RuntimePalette.Kind.BLOCK_STATES, REGISTRIES.blockStates()).orElseThrow();
    }

    private static void completePlay(PreparedScope scope, FixturePipe pipe) throws Exception {
        // This is the same private post-verifier boundary exercised by PreparedVerifiedSpawnTest.
        var channel = Class.forName(LoginConfigurationSession.class.getName() + "$Channel");
        var ctor = channel.getDeclaredConstructor(InputStream.class, OutputStream.class);
        var method = PreparedScope.class.getDeclaredMethod("completePlay", channel, Result.class,
                LoginConfigurationSession.PlayPrefixSource.class, LoginConfigurationSession.PlayConversation.class,
                LoginConfigurationSession.StopPlayRead.class, boolean.class, boolean.class, boolean.class, LoginConfigurationSession.PlayIds.class);
        ctor.setAccessible(true);
        method.setAccessible(true);
        try {
            method.invoke(scope, ctor.newInstance(pipe.input, pipe.output), FINISHED, null, null,
                    (LoginConfigurationSession.StopPlayRead)pipe::stop, true, false, false, null);
        } catch (InvocationTargetException failed) {
            throw new IOException("verified fixture handoff failed", failed.getCause());
        }
    }

    private static final class FixturePipe {
        private static final byte[] EOF = {};
        private final TcpFrameCodec frames = TcpFrameCodec.uncompressed();
        private final LinkedBlockingQueue<byte[]> pending = new LinkedBlockingQueue<>();
        private final CopyOnWriteArrayList<byte[]> sent = new CopyOnWriteArrayList<>();
        private final Semaphore reading = new Semaphore(0);
        private final InputStream input = new InputStream() {
            private ByteArrayInputStream current = new ByteArrayInputStream(EOF);
            private boolean ended;
            @Override public int read() throws IOException {
                if (ended) return -1;
                if (current.available() == 0) {
                    reading.release();
                    try {
                        var next = pending.take();
                        if (next == EOF) { ended = true; return -1; }
                        current = new ByteArrayInputStream(next);
                    } catch (InterruptedException stop) {
                        Thread.currentThread().interrupt();
                        throw new IOException("fixture read interrupted", stop);
                    }
                }
                return current.read();
            }
        };
        private final OutputStream output = new ByteArrayOutputStream() {
            @Override public void flush() throws IOException {
                if (size() == 0) return;
                sent.add(frames.read(new ByteArrayInputStream(toByteArray())));
                reset();
            }
        };
        void send(PlayMovementPackets.Inbound body) throws IOException, InterruptedException {
            send(PlayMovementPackets.write(body));
        }
        void send(byte[] body) throws IOException, InterruptedException {
            var wire = new ByteArrayOutputStream();
            frames.write(wire, body);
            pending.add(wire.toByteArray());
            equal(true, reading.tryAcquire(5, TimeUnit.SECONDS));
        }
        void stop() { pending.add(EOF); }

        long count(String name) { return sent.stream().filter(body -> name.equals(nameOf(body))).count(); }
        byte[] await(String name) throws InterruptedException {
            long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            do {
                for (var body : sent) if (name.equals(nameOf(body))) return body;
                Thread.sleep(1);
            } while (System.nanoTime() < until);
            throw new AssertionError("missing " + name + " from " + sent.stream().map(FixturePipe::nameOf).toList());
        }
        private static String nameOf(byte[] body) {
            try {
                return PacketRegistry.name(MinecraftProtocol.State.PLAY, PacketRegistry.Direction.CLIENTBOUND,
                        new PacketReader(body).varInt());
            } catch (IOException malformed) {
                throw new AssertionError(malformed);
            }
        }
    }

    private static byte[] pinned(String resource, String label) throws IOException {
        try (var in = Objects.requireNonNull(PreparedVerifiedEditTest.class.getResourceAsStream("/calcite/world/" + resource))) {
            String prefix = label + "\t";
            return new String(in.readAllBytes(), StandardCharsets.US_ASCII).lines()
                    .filter(row -> row.startsWith(prefix)).map(row -> HexFormat.of().parseHex(row.substring(prefix.length())))
                    .findFirst().orElseThrow();
        }
    }

    private static void bytes(byte[] expected, byte[] actual) {
        if (!Arrays.equals(expected, actual)) throw new AssertionError("different bytes");
    }
    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }
}
