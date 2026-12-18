package calcite.world;

import calcite.game.AuthoritativeMovement;
import calcite.game.Vec3;
import calcite.runtime.JoinWirePrefix;
import calcite.runtime.PlayerPlacement;
import calcite.runtime.PreparedWorldPlay;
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
import calcite.wire.PlayJoinBootstrap;
import calcite.wire.PlayJoinPackets;
import calcite.wire.PlayLevelInfoPackets;
import calcite.wire.PlayMovementPackets;
import calcite.wire.PlayPlayerListPacket;
import calcite.wire.PlayPreChunkJoin;
import calcite.wire.PlayRecipePackets;
import calcite.wire.PinnedVanillaRegistrySnapshot;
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
    private static final Result ADMITTED = new Result(new LoginPackets.Profile(PLAYER, "PreparedPlayer", List.of()),
            ConfigurationPackets.ClientInformation.defaults(), Optional.empty(), true);

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("calcite-prepared-lifecycle");
        try {
            SavedWorldStartTest.setUp(root);
            var players = root.resolve("players/data");
            var player = players.resolve(PLAYER + ".dat");
            var level = root.resolve("level.dat");
            var region = root.resolve("dimensions/minecraft/overworld/region/r.0.0.mca");
            var marker = new StringTag("retained");
            var data = new CompoundTag(Map.of("FixtureExtra", marker, "SelectedItemSlot", new IntTag(3)));
            var files = new PlayerSaveFiles(players, Clock.fixed(Instant.ofEpochSecond(26041), ZoneOffset.UTC));
            files.save(PLAYER, PlayerSaveFiles.withPose(data, OVERWORLD, ORIGINAL, new Rotation(90, 0)));
            byte[] original = Files.readAllBytes(player), levelBefore = Files.readAllBytes(level), regionBefore = Files.readAllBytes(region);

            cancelBeforeAcknowledgement(root);
            bytes(original, Files.readAllBytes(player));
            byte[] column = playAndSave(root, player, original);
            equal(false, Arrays.equals(original, Files.readAllBytes(player)));
            bytes(original, Files.readAllBytes(players.resolve(PLAYER + ".dat_old")));
            try (var world = SavedWorldStart.open(root)) {
                var prepared = world.prepare(ADMITTED);
                var joined = join(prepared, 607);
                equal(607, joined.entityId());
                equal(MOVED, joined.position());
                equal(LOOK, joined.rotation());
                equal(marker, joined.savedData().children().get("FixtureExtra"));
                equal(3, joined.selectedSlot());
                bytes(column, prepared.packet(COLUMN).orElseThrow().encode());
            }
            bytes(levelBefore, Files.readAllBytes(level));
            bytes(regionBefore, Files.readAllBytes(region));
            System.out.println("Prepared world lifecycle: 22 join bodies, native level info, four Play ticks and durable pose");
        } finally {
            try (var paths = Files.walk(root)) {
                for (var p : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
    }

    private static void cancelBeforeAcknowledgement(Path root) throws Exception {
        try (var world = SavedWorldStart.openWithPlayerPoseContinuity(root);
             var storage = Executors.newSingleThreadExecutor();
             var peer = Executors.newSingleThreadExecutor();
             var play = storage.submit(() -> PreparedWorldPlay.prepare(world, ADMITTED, () -> 17,
                     () -> { throw new AssertionError("cancelled placement allocated an entity"); },
                     (saved, joined, position) -> { throw new AssertionError("cancelled placement built a bootstrap"); }))
                     .get(10, TimeUnit.SECONDS)) {
            var channel = new Channel();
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

    private static byte[] playAndSave(Path root, Path player, byte[] original) throws Exception {
        var allocations = new AtomicInteger();
        var column = new AtomicReference<byte[]>();
        String asset = System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        var registry = asset == null ? null : PinnedVanillaRegistrySnapshot.load(Path.of(asset));
        try (var world = SavedWorldStart.openWithPlayerPoseContinuity(root);
             var storage = Executors.newSingleThreadExecutor();
             var peer = Executors.newSingleThreadExecutor();
             var play = storage.submit(() -> PreparedWorldPlay.prepare(world, ADMITTED, () -> 17,
                     () -> 605 + allocations.incrementAndGet(), (saved, joined, position) -> {
                         equal(ORIGINAL, joined.position());
                         equal(PlayJoinPackets.GameMode.SURVIVAL, joined.mode());
                         column.set(saved.packet(COLUMN).orElseThrow().encode());
                         var prefix = registry != null ? saved.prefix(registry, ADMITTED, joined, 1, 2, 2, false)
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
                         var profile = ADMITTED.profile();
                         var self = new PlayPlayerListPacket.Entry(profile.id(), profile.name(), profile.properties(),
                                 Optional.empty(), joined.mode(), true, 0, Optional.empty(), 0, true);
                         var time = registry != null ? world.time(registry) : initialTime();
                         var emptyStack = PlayLevelInfoPackets.Stack.empty();
                         var tail = new PlayPreChunkJoin(List.of(), self, saved.border(ADMITTED, joined), time,
                                 world.worldSpawn(), List.of(), new PlayLevelInfoPackets.TickingState(20, false), 0,
                                 new PlayWorldPackets.ChunkCenter(COLUMN.x(), COLUMN.z()), List.of(),
                                 new PlayLevelInfoPackets.Content(0, 0, Collections.nCopies(46, emptyStack), emptyStack));
                         return new PreparedWorldPlay.Presentation(bootstrap, tail);
                     })).get(10, TimeUnit.SECONDS)) {
            var channel = new Channel();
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
                play.tick(0);
                equal(true, play.snapshot().orElseThrow().awaitingTeleport());
                channel.offer(new PlayMovementPackets.TeleportAccepted(warp.teleportId(), warp.x(), warp.y(), warp.z(), warp.yaw(), warp.pitch()),
                        new PlayMovementPackets.PlayerLoaded());
                play.tick(50);
                var loaded = play.snapshot().orElseThrow();
                equal(true, loaded.loaded());
                equal(false, loaded.awaitingTeleport());
                equal(new Vec3(ORIGINAL.x(), ORIGINAL.y(), ORIGINAL.z()), loaded.position());
                channel.offer(new PlayMovementPackets.PositionRotation(MOVED.x(), MOVED.y(), MOVED.z(), LOOK.yaw(), LOOK.pitch(), 1),
                        new PlayMovementPackets.TickEnd());
                play.tick(100);
                play.tick(150);
                var last = play.snapshot().orElseThrow();
                equal(4, last.tick());
                equal(new Vec3(MOVED.x(), MOVED.y(), MOVED.z()), last.position());
                equal(new AuthoritativeMovement.Angles(LOOK.yaw(), LOOK.pitch()), last.facing());
            } finally {
                channel.ack.countDown();
                channel.beginPlay.countDown();
                play.close();
            }
            running.get(10, TimeUnit.SECONDS);
            checkPresentation(List.copyOf(channel.out), column.get());
            bytes(original, Files.readAllBytes(player)); // owner drain is not a disk write
            storage.submit(() -> { play.flush(); return null; }).get(10, TimeUnit.SECONDS);
            return column.get();
        }
    }

    private static PlayLevelInfoPackets.Time initialTime() {
        return new PlayLevelInfoPackets.Time(12345, List.of(
                new PlayLevelInfoPackets.Clock(0, 6000, .25f, 2.5f),
                new PlayLevelInfoPackets.Clock(1, 120, .75f, 0f)));
    }

    private static void checkPresentation(List<byte[]> packets, byte[] column) throws Exception {
        var names = new ArrayList<String>();
        for (var packet : packets) names.add(PacketRegistry.name(MinecraftProtocol.State.PLAY, PacketRegistry.Direction.CLIENTBOUND,
                new PacketReader(packet).varInt()));
        equal(List.of("login", "change_difficulty", "player_abilities", "set_held_slot", "update_recipes",
                "entity_event", "commands", "recipe_book_settings", "recipe_book_add", "player_position",
                "server_data", "player_info_update", "player_info_update", "initialize_border", "set_time",
                "set_default_spawn_position", "game_event", "ticking_state", "ticking_step", "set_chunk_cache_center",
                "post_effects", "container_set_content", "chunk_batch_start", "level_chunk_with_light", "chunk_batch_finished"), names);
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
        private final AtomicReference<PlayJoinBootstrap.Bootstrap> bootstrap = new AtomicReference<>();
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
        @Override public void send(byte[] body) { out.add(body); }
        @Override public void stopReading() { script.add(EOF); }
        void reading() throws InterruptedException { equal(true, waiting.tryAcquire(5, TimeUnit.SECONDS)); }
        void offer(PlayMovementPackets.Inbound... packets) throws InterruptedException {
            for (var body : packets) {
                script.add(PlayMovementPackets.write(body));
                reading();
            }
        }
    }

    private static void bytes(byte[] expected, byte[] actual) {
        if (!Arrays.equals(expected, actual)) throw new AssertionError("different bytes");
    }
    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }
}
