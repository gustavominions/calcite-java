package calcite.world;

import calcite.game.AuthoritativeMovement;
import calcite.game.PlayerPose;
import calcite.game.Vec3;
import calcite.runtime.JoinWirePrefix;
import calcite.runtime.PlayerPlacement;
import calcite.runtime.PreparedWorldPlay;
import calcite.runtime.StockPlayerSlots;
import calcite.runtime.PlayerSaveFiles;
import calcite.runtime.SavedPlayerPosition.Position;
import calcite.runtime.SavedPlayerPosition.Rotation;
import calcite.wire.CommandTreePacket;
import calcite.wire.ConfigurationPackets;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.LoginPackets;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.PacketReader;
import calcite.wire.PacketRegistry;
import calcite.wire.PlayBlockUsePackets;
import calcite.wire.PlayContainerPackets;
import calcite.wire.PlayHeldInputPackets;
import calcite.wire.PlayJoinBootstrap;
import calcite.wire.PlayJoinPackets;
import calcite.wire.PlayLevelInfoPackets;
import calcite.wire.PlayMovementPackets;
import calcite.wire.PlayPlayerListPacket;
import calcite.wire.PlayPreChunkJoin;
import calcite.wire.PlayRecipePackets;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.ScalarItemStacks;
import calcite.wire.PlayWorldPackets;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

public final class PreparedWorldLifecycleTest {
    private static final String OVERWORLD = "minecraft:overworld";
    private static final ChunkPos COLUMN = new ChunkPos(0, 0);
    private static final Position ORIGINAL = new Position(8.5, 64, 8.5);
    private static final Position MOVED = new Position(8.375, 64, 8.625);
    private static final Rotation LOOK = new Rotation(31, -9);
    private static final UUID PLAYER = new UUID(501, 819);
    private static final String WRITER_FAILURE = "fixture writer failed after owner stop";
    private static final Result ADMITTED = new Result(new LoginPackets.Profile(PLAYER, "PreparedPlayer", List.of()),
            ConfigurationPackets.ClientInformation.defaults(), Optional.empty(), true);

    public static void main(String[] args) throws Exception {
        Path parent = Files.createTempDirectory("calcite-prepared-lifecycle");
        try {
            cycle(Files.createDirectory(parent.resolve("pose")), false, false);
            cycle(Files.createDirectory(parent.resolve("edit")), true, false);
            cycle(Files.createDirectory(parent.resolve("pose-failed")), false, true);
            cycle(Files.createDirectory(parent.resolve("edit-failed")), true, true);
            System.out.println("Prepared world lifecycle: move, place, debit and reopen only after writer drain; pending and failed writers cannot save");
        } finally {
            try (var paths = Files.walk(parent)) {
                for (var p : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
    }

    private static void cycle(Path root, boolean editable, boolean failWriter) throws Exception {
        var marker = new StringTag("retained");
        if (editable) PreparedWorldEditTest.seed(root, PLAYER);
        else {
            SavedWorldStartTest.setUp(root);
            var data = new CompoundTag(Map.of("FixtureExtra", marker, "SelectedItemSlot", new IntTag(3)));
            var files = new PlayerSaveFiles(root.resolve("players/data"), Clock.fixed(Instant.ofEpochSecond(26041), ZoneOffset.UTC));
            files.save(PLAYER, PlayerSaveFiles.withPose(data, OVERWORLD, ORIGINAL, new Rotation(90, 0)));
        }
        var players = root.resolve("players/data");
        var player = players.resolve(PLAYER + ".dat");
        var level = root.resolve("level.dat");
        var regions = root.resolve("dimensions/minecraft/overworld/region");
        var region = regions.resolve("r.0.0.mca");
        byte[] original = Files.readAllBytes(player), levelBefore = Files.readAllBytes(level), regionBefore = Files.readAllBytes(region);
        if (!editable) cancelBeforeAcknowledgement(root);
        bytes(original, Files.readAllBytes(player));
        byte[] column = playAndSave(root, player, original, editable, failWriter);
        if (failWriter) {
            bytes(original, Files.readAllBytes(player));
            bytes(levelBefore, Files.readAllBytes(level));
            bytes(regionBefore, Files.readAllBytes(region));
            equal(false, Files.exists(players.resolve(PLAYER + ".dat_old")));
            return;
        }
        equal(false, Arrays.equals(original, Files.readAllBytes(player)));
        bytes(original, Files.readAllBytes(players.resolve(PLAYER + ".dat_old")));
        try (var world = SavedWorldStart.open(root)) {
            var prepared = world.prepare(ADMITTED);
            var joined = join(prepared, 607);
            equal(607, joined.entityId());
            equal(MOVED, joined.position());
            equal(LOOK, joined.rotation());
            equal(marker, joined.savedData().children().get("FixtureExtra"));
            equal(editable ? PreparedWorldEditTest.SLOT : 3, joined.selectedSlot());
            byte[] reopened = prepared.packet(COLUMN).orElseThrow().encode();
            if (editable) {
                var feed = SavedChunkFeed.vanilla(regions, PreparedWorldEditTest.BOUNDS, (p, e) -> Optional.empty());
                var terrain = feed.readLoaded(COLUMN).orElseThrow();
                var target = PreparedWorldEditTest.TARGET;
                var light = PreparedWorldEditTest.LIGHT;
                equal(PreparedWorldEditTest.STATE, terrain.world().block(target.x(), target.y(), target.z()));
                var layer = terrain.block().get((light.y() >> 4) - (PreparedWorldEditTest.BOUNDS.minSection() - 1));
                equal(14, layer.get(light.x() & 15, light.y() & 15, light.z() & 15));
                equal(1, StockPlayerSlots.restore(joined.savedData()).selected(joined.selectedSlot()).count());
                bytes(feed.read(COLUMN).orElseThrow().encode(), reopened);
                equal(false, Arrays.equals(column, reopened));
            } else bytes(column, reopened);
        }
        bytes(levelBefore, Files.readAllBytes(level));
        equal(!editable, Arrays.equals(regionBefore, Files.readAllBytes(region)));
    }

    private static void cancelBeforeAcknowledgement(Path root) throws Exception {
        try (var world = SavedWorldStart.openWithPlayerPoseContinuity(root);
             var storage = Executors.newSingleThreadExecutor();
             var peer = Executors.newSingleThreadExecutor();
             var play = storage.submit(() -> PreparedWorldPlay.prepare(world, ADMITTED, () -> 17,
                     () -> { throw new AssertionError("cancelled placement allocated an entity"); },
                     (connection, saved, joined, position) -> { throw new AssertionError("cancelled placement built a bootstrap"); }))
                     .get(10, TimeUnit.SECONDS)) {
            var channel = new Channel();
            rejects(storage.submit(() -> { play.flush(); return null; }), "");
            var running = peer.submit(() -> { play.runLocal(channel); return null; });
            try {
                configurationTicks(play, () -> channel.prepared.getCount() == 0);
                equal(Optional.empty(), play.snapshot());
            } finally {
                play.close();
                channel.ack.countDown();
                channel.beginPlay.countDown();
            }
            try {
                running.get(10, TimeUnit.SECONDS);
                throw new AssertionError("cancelled admission entered Play");
            } catch (ExecutionException e) {
                if (!(e.getCause() instanceof IOException)) throw e;
            }
            equal(0, channel.out.size());
            equal(null, channel.bootstrap.get());
            try (var unused = world.reservePlayer(ADMITTED)) { /* the claim is available again */ }
        }
    }

    private static byte[] playAndSave(Path root, Path player, byte[] original, boolean editable, boolean failWriter)
            throws Exception {
        var allocations = new AtomicInteger();
        var column = new AtomicReference<byte[]>();
        String asset = System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        var registry = asset == null ? null : PinnedVanillaRegistrySnapshot.load(Path.of(asset));
        try (var world = editable ? SavedWorldStart.openWithEditablePlayerContinuity(root)
                                  : SavedWorldStart.openWithPlayerPoseContinuity(root);
             var storage = Executors.newSingleThreadExecutor();
             var peer = Executors.newSingleThreadExecutor()) {
            PreparedWorldPlay.JoinPackets presentation = (connection, saved, joined, position) -> {
                equal(ORIGINAL, joined.position());
                equal(PlayJoinPackets.GameMode.SURVIVAL, joined.mode());
                column.set(saved.packet(COLUMN).orElseThrow().encode());
                return presentation(world, connection, saved, joined, position, registry, editable);
            };
            var entities = (java.util.function.IntSupplier) () -> 605 + allocations.incrementAndGet();
            try (var play = storage.submit(() -> editable
                    ? PreparedWorldPlay.prepareEditable(world, ADMITTED, () -> 17, entities, presentation, (hit, to, box) ->
                            hit.hit().pos().pack() == PreparedWorldEditTest.SUPPORT.pack() && to.equals(PreparedWorldEditTest.TARGET))
                    : PreparedWorldPlay.prepareDryWalking(world, ADMITTED, () -> 17, entities, presentation)).get(10, TimeUnit.SECONDS)) {
                if (editable) {
                    try (var duplicate = world.reserveEditablePlayer(ADMITTED)) {
                        throw new AssertionError("prepared join did not hold the editable reservation");
                    } catch (IOException expected) {
                        if (!expected.getMessage().contains("still in progress")) throw expected;
                    }
                }
                var region = root.resolve("dimensions/minecraft/overworld/region/r.0.0.mca");
                var savedRegion = Files.readAllBytes(region);
                var channel = new Channel(editable ? "block_changed_ack" : "chunk_batch_finished", failWriter);
                var running = peer.submit(() -> { play.runLocal(channel); return null; });
                try {
                    configurationTicks(play, () -> channel.prepared.getCount() == 0);
                    equal(0, allocations.get());
                    equal(Optional.empty(), play.snapshot());
                    equal(false, play.playing());
                    equal(0, channel.out.size());
                    channel.ack.countDown();
                    configurationTicks(play, () -> channel.bootstrap.get() != null);
                    equal(1, allocations.get());
                    var bootstrap = channel.bootstrap.get();
                    equal(22, channel.out.size());
                    equal(false, play.playing());
                    equal(606, PlayJoinPackets.readLogin(channel.out.element()).entityId());
                    var warp = bootstrap.position();
                    equal(ORIGINAL, new Position(warp.x(), warp.y(), warp.z()));
                    channel.beginPlay.countDown();
                    channel.reading();
                    if (!editable) channel.keys(33);
                    play.tick(0);
                    equal(true, play.snapshot().orElseThrow().awaitingTeleport());
                    channel.offer(new PlayMovementPackets.TeleportAccepted(warp.teleportId(), warp.x(), warp.y(), warp.z(), warp.yaw(), warp.pitch()),
                            new PlayMovementPackets.PlayerLoaded());
                    play.tick(50);
                    var loaded = play.snapshot().orElseThrow();
                    equal(true, loaded.loaded());
                    equal(false, loaded.awaitingTeleport());
                    equal(new Vec3(ORIGINAL.x(), ORIGINAL.y(), ORIGINAL.z()), loaded.position());
                    equal(PlayerPose.STANDING, loaded.profile().body().pose());
                    if (!editable) channel.keys(33);
                    channel.offer(new PlayMovementPackets.PositionRotation(MOVED.x(), MOVED.y(), MOVED.z(), LOOK.yaw(), LOOK.pitch(), 1),
                            new PlayMovementPackets.TickEnd());
                    if (editable) play.placeOnNextTick(new PlayBlockUsePackets.UseItemOn(0,
                            PreparedWorldEditTest.SUPPORT.pack(), 1, .5f, 1, .5f, false, false, 23));
                    play.tick(100);
                    if (!editable) {
                        equal(PlayerPose.CROUCHING, play.snapshot().orElseThrow().profile().body().pose());
                        channel.keys(0);
                    }
                    play.tick(150);
                    var last = play.snapshot().orElseThrow();
                    equal(4, last.tick());
                    equal(PlayerPose.STANDING, last.profile().body().pose());
                    equal(new Vec3(MOVED.x(), MOVED.y(), MOVED.z()), last.position());
                    equal(new AuthoritativeMovement.Angles(LOOK.yaw(), LOOK.pitch()), last.facing());
                    Channel.await(channel.writerBlocked);
                    if (editable) {
                        byte[] debit = PreparedWorldEditTest.nativeBody("consumed-slot");
                        equal(true, channel.out.stream().anyMatch(body -> Arrays.equals(debit, body)));
                    }
                    play.close();
                    rejects(storage.submit(() -> { play.flush(); return null; }), "did not finish draining");
                    bytes(original, Files.readAllBytes(player));
                    bytes(savedRegion, Files.readAllBytes(region));
                } finally {
                    channel.ack.countDown();
                    channel.beginPlay.countDown();
                    channel.writerRelease.countDown();
                    play.close();
                }
                if (failWriter) {
                    rejects(running, WRITER_FAILURE);
                    rejects(storage.submit(() -> { play.flush(); return null; }), "did not finish draining");
                    return column.get();
                }
                running.get(10, TimeUnit.SECONDS);
                checkPresentation(List.copyOf(channel.out), column.get(), editable);
                bytes(original, Files.readAllBytes(player));
                bytes(savedRegion, Files.readAllBytes(region)); // owner drain is not a disk write
                storage.submit(() -> { play.flush(); return null; }).get(10, TimeUnit.SECONDS);
                return column.get();
            }
        }
    }

    public static PreparedWorldPlay.Presentation presentation(SavedWorldStart world, Result admitted,
            SavedWorldStart.Prepared saved, PlayerPlacement.Join joined, PlayJoinBootstrap.PlayerPosition position,
            PinnedVanillaRegistrySnapshot registry, boolean editable) throws IOException {
        var prefix = registry != null ? saved.prefix(registry, admitted, joined, 1, 2, 2, false)
                : JoinWirePrefix.of(joined, List.of(new JoinWirePrefix.Dimension(
                        OVERWORLD, 0, 63, PlayJoinPackets.Difficulty.HARD, true, false)),
                        new JoinWirePrefix.Settings(true, 1, 2, 2, true, false, true, false, true));
        var tab = new PlayRecipePackets.BookTab(false, false);
        var cmd = new CommandTreePacket.Node(new CommandTreePacket.Root(), false, false, List.of(), OptionalInt.empty());
        var empty = PlayRecipePackets.RegistryEntries.empty();
        var bootstrap = new PlayJoinBootstrap.Bootstrap(prefix, new PlayRecipePackets.Update(List.of(), empty),
                new PlayJoinBootstrap.EntityEvent(joined.entityId(), (byte) 24),
                new CommandTreePacket.Tree(List.of(cmd), 0), new PlayRecipePackets.BookSettings(tab, tab, tab, tab),
                new PlayRecipePackets.BookAdd(empty, true), position,
                new PlayJoinBootstrap.ServerData(new StringTag(world.metadata().name()), Optional.empty()));
        var profile = admitted.profile();
        var self = new PlayPlayerListPacket.Entry(profile.id(), profile.name(), profile.properties(),
                Optional.empty(), joined.mode(), true, 0, Optional.empty(), 0, true);
        var time = registry != null ? world.time(registry) : initialTime();
        var emptyStack = PlayLevelInfoPackets.Stack.empty();
        var tail = new PlayPreChunkJoin(List.of(), self, saved.border(admitted, joined), time,
                world.worldSpawn(), List.of(), new PlayLevelInfoPackets.TickingState(20, false), 0,
                new PlayWorldPackets.ChunkCenter(COLUMN.x(), COLUMN.z()), List.of(),
                new PlayLevelInfoPackets.Content(0, editable ? 1 : 0, Collections.nCopies(46, emptyStack), emptyStack));
        return new PreparedWorldPlay.Presentation(bootstrap, tail);
    }

    private static PlayLevelInfoPackets.Time initialTime() {
        return new PlayLevelInfoPackets.Time(12345, List.of(
                new PlayLevelInfoPackets.Clock(0, 6000, .25f, 2.5f),
                new PlayLevelInfoPackets.Clock(1, 120, .75f, 0f)));
    }

    private static void checkPresentation(List<byte[]> packets, byte[] column, boolean editable) throws Exception {
        var names = new ArrayList<String>();
        for (var packet : packets) names.add(PacketRegistry.name(MinecraftProtocol.State.PLAY, PacketRegistry.Direction.CLIENTBOUND,
                new PacketReader(packet).varInt()));
        equal(List.of("login", "change_difficulty", "player_abilities", "set_held_slot", "update_recipes",
                "entity_event", "commands", "recipe_book_settings", "recipe_book_add", "player_position",
                "server_data", "player_info_update", "player_info_update", "initialize_border", "set_time",
                "set_default_spawn_position", "game_event", "ticking_state", "ticking_step", "set_chunk_cache_center",
                "post_effects", "container_set_content", "chunk_batch_start", "level_chunk_with_light", "chunk_batch_finished"),
                names.subList(0, 25));
        if (editable) {
            equal(List.of("block_update", "light_update", "block_update", "block_update", "container_set_slot", "block_changed_ack"),
                    names.subList(25, names.size()));
            var stock = PlayContainerPackets.readContent(packets.get(21), ScalarItemStacks.builtin().stockLiteralCodec());
            equal(1, stock.state());
            equal(2, stock.slots().get(36 + PreparedWorldEditTest.SLOT).count());
            bytes(PreparedWorldEditTest.nativeBody("consumed-slot"), packets.get(29));
            bytes(PreparedWorldEditTest.nativeBody("ack-23"), packets.get(30));
        } else equal(25, names.size());
        equal(initialTime(), PlayLevelInfoPackets.readTime(packets.get(14)));
        equal(new PlayWorldPackets.ChunkCenter(0, 0), PlayWorldPackets.readChunkCenter(packets.get(19)));
        try (var fixture = Objects.requireNonNull(PreparedWorldLifecycleTest.class
                .getResourceAsStream("/wire/prepared-join-level-info-779.hex"))) {
            var expected = new String(fixture.readAllBytes(), StandardCharsets.US_ASCII).lines().toList();
            equal(expected, List.of(14, 15, 19).stream().map(i -> HexFormat.of().formatHex(packets.get(i))).toList());
        }
        PlayWorldPackets.readBatchStart(packets.get(22));
        bytes(column, packets.get(23));
        equal(1, PlayWorldPackets.readBatchFinish(packets.get(24)));
    }

    private static void configurationTicks(PreparedWorldPlay play, BooleanSupplier reached) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!reached.getAsBoolean() && System.nanoTime() < deadline) {
            play.tick(0);
            if (!reached.getAsBoolean()) Thread.sleep(1);
        }
        equal(true, reached.getAsBoolean());
    }

    private static PlayerPlacement.Join join(SavedWorldStart.Prepared prepared, int entity) throws IOException {
        var placement = prepared.begin(ADMITTED, () -> 17);
        equal(PlayerPlacement.State.READY, placement.tick());
        var joined = placement.commit(() -> entity);
        equal(PLAYER, joined.player());
        equal(OVERWORLD, joined.dimension());
        equal(COLUMN, joined.chunk());
        return joined;
    }

    private static final class Channel implements PreparedWorldPlay.LocalPeer {
        private static final byte[] EOF = new byte[0];
        private final ArrayBlockingQueue<byte[]> script = new ArrayBlockingQueue<>(8);
        private final Semaphore waiting = new Semaphore(0);
        private final ConcurrentLinkedQueue<byte[]> out = new ConcurrentLinkedQueue<>();
        private final CountDownLatch prepared = new CountDownLatch(1);
        private final CountDownLatch ack = new CountDownLatch(1);
        private final CountDownLatch beginPlay = new CountDownLatch(1);
        private final CountDownLatch writerBlocked = new CountDownLatch(1), writerRelease = new CountDownLatch(1);
        private final AtomicReference<PlayJoinBootstrap.Bootstrap> bootstrap = new AtomicReference<>();
        private final String blockOn;
        private final boolean failWriter;
        Channel() { this(null, false); }
        Channel(String blockOn, boolean failWriter) {
            this.blockOn = blockOn;
            this.failWriter = failWriter;
        }
        @Override public void acknowledgePreparedSpawn() throws IOException {
            prepared.countDown();
            await(ack);
        }
        @Override public void joined(PlayJoinBootstrap.Bootstrap packets, List<byte[]> beforeChunks) throws IOException {
            out.addAll(beforeChunks);
            bootstrap.set(packets);
            await(beginPlay);
        }
        private static void await(CountDownLatch gate) throws IOException {
            try {
                if (!gate.await(5, TimeUnit.SECONDS)) throw new IOException("fixture gate timed out");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("fixture interrupted", e);
            }
        }
        @Override public byte[] receive() throws IOException {
            waiting.release(); // previous body is already in the transcript's input queue
            try {
                byte[] next = script.take();
                return next == EOF ? null : next;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("fixture interrupted", e);
            }
        }
        @Override public void send(byte[] body) throws IOException {
            if (blockOn != null && blockOn.equals(PacketRegistry.name(MinecraftProtocol.State.PLAY,
                    PacketRegistry.Direction.CLIENTBOUND, new PacketReader(body).varInt()))) {
                writerBlocked.countDown();
                await(writerRelease);
                if (failWriter) throw new IOException(WRITER_FAILURE);
            }
            out.add(body);
        }
        @Override public void stopReading() { script.add(EOF); }
        void reading() throws InterruptedException { equal(true, waiting.tryAcquire(5, TimeUnit.SECONDS)); }
        void offer(PlayMovementPackets.Inbound... packets) throws InterruptedException {
            for (var body : packets) {
                script.add(PlayMovementPackets.write(body));
                reading();
            }
        }
        void keys(int flags) throws InterruptedException {
            script.add(PlayHeldInputPackets.write(new PlayHeldInputPackets.Input(flags)));
            reading();
        }
    }

    private static void rejects(java.util.concurrent.Future<?> task, String message) throws Exception {
        try {
            task.get(10, TimeUnit.SECONDS);
            throw new AssertionError("expected refusal: " + message);
        } catch (ExecutionException failure) {
            if (!(failure.getCause() instanceof IOException io) || !io.getMessage().contains(message)) throw failure;
        }
    }

    private static void bytes(byte[] expected, byte[] actual) {
        if (!Arrays.equals(expected, actual)) throw new AssertionError("different bytes");
    }
    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }
}
