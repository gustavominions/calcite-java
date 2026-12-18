package calcite.world;

import calcite.game.InventoryMenu;
import calcite.game.PlayerInventory;
import calcite.game.Vec3;
import calcite.runtime.BoundedPlayTranscript;
import calcite.runtime.ConfigSpawnBridge;
import calcite.runtime.PlayerPlacement;
import calcite.runtime.PlayerSaveFiles;
import calcite.runtime.PlayInventoryIngress;
import calcite.runtime.SavedPlayerPosition;
import calcite.runtime.StockPlayerSlots;
import calcite.runtime.StockCursorReturn;
import calcite.runtime.StockCursorDrops;
import calcite.wire.LoginConfigurationSession;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.LoginPackets;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PacketReader;
import calcite.wire.PacketRegistry;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayContainerPackets;
import calcite.wire.PlayJoinBootstrap;
import calcite.wire.PlayJoinPackets;
import calcite.wire.PlayLevelInfoPackets;
import calcite.wire.PlayMovementPackets;
import calcite.wire.PlayPreChunkJoin;
import calcite.wire.PlayStockInventoryReturns;
import calcite.wire.PlayWorldPackets;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.TcpFrameCodec;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.InterruptedIOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.BooleanSupplier;

import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.MinecraftProtocol.State.PLAY;
import static calcite.world.SavedWorldTcpAdmissionTest.ack;
import static calcite.world.SavedWorldTcpAdmissionTest.equal;
import static calcite.world.SavedWorldTcpAdmissionTest.require;
import static calcite.world.SavedWorldTcpAdmissionTest.until;

public final class StockInventoryTcpTest {
    private static final String DIM = "fixture:deep";
    private static final UUID SERVER = new UUID(33, 44);
    private static final LoginPackets.Profile A = new LoginPackets.Profile(new UUID(501, 1), "StockPlayer", List.of());
    private static final LoginPackets.Profile B = new LoginPackets.Profile(new UUID(501, 6), "OtherStockPlayer", List.of());
    private static final Vec3 ORIGIN = new Vec3(-.5, 64, -.5);
    private static final ScalarItemStacks STACKS = ScalarItemStacks.builtin();
    private static final PlayContainerPackets.StackCodec<Stack> CODEC = STACKS.stockLiteralCodec();
    private static final PlayContainerPackets.Bounds BOUNDS = new PlayContainerPackets.Bounds(STACKS.itemCount(), STACKS.componentCount());

    public static void main(String[] args) throws Exception {
        String export = System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if (export == null) {
            System.out.println("Stock inventory TCP fixture skipped: official registry export not supplied.");
            return;
        }
        var registry = PinnedVanillaRegistrySnapshot.load(Path.of(export));
        Path root = Files.createTempDirectory("calcite-stock-owner-inventory");
        try {
            prepare(root, registry);
            System.out.println("Stock inventory TCP: real registry and Anvil, native join/click/repair bytes, peer denial, persisted slot and reconnect.");
        } finally {
            try (var all = Files.walk(root)) {
                for (var file : all.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
            }
        }
    }

    private static void prepare(Path root, PinnedVanillaRegistrySnapshot registry) throws Exception {
        var vectors = fixture();
        SavedWorldStartTest.setUp(root);
        SavedWorldTcpAdmissionTest.addTerrain(root);
        var files = new PlayerSaveFiles(root.resolve("players/data"), Clock.systemUTC());
        var nativeJoinSave = (CompoundTag) NbtCodec.readNetwork(vectors.get("saved-join"));
        var nativeExitSave = (CompoundTag) NbtCodec.readNetwork(vectors.get("saved-exit"));
        rejectsUnknownSavedRow(nativeJoinSave);
        files.save(A.id(), player(nativeJoinSave, "first"));
        files.save(B.id(), player(new CompoundTag(Map.of()), "second"));
        Path otherPath = root.resolve("players/data/" + B.id() + ".dat");
        byte[] otherBefore = Files.readAllBytes(otherPath);
        var expectedChunk = SavedWorldTcpAdmissionTest.feed(root).read(SavedWorldTcpAdmissionTest.CENTER).orElseThrow().encode();
        try (var world = SavedWorldStart.open(root); var listener = new ServerSocket();
             var sockets = Executors.newVirtualThreadPerTaskExecutor(); var storage = Executors.newSingleThreadExecutor();
             var ticks = Executors.newSingleThreadExecutor()) {
            var peers = new CopyOnWriteArrayList<Peer>();
            var stop = new AtomicBoolean();
            listener.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
            listener.setSoTimeout(9000);
            require(listener.getInetAddress().isLoopbackAddress(), "fixture must not expose a live listener");
            var owner = ticks.submit(() -> {
                try {
                    while (!stop.get()) {
                        long now = System.nanoTime() / 1_000_000;
                        for (var peer : peers) { peer.spawn.tick(); peer.play.tick(now); }
                        Thread.sleep(2);
                    }
                } finally {
                    for (var peer : peers) { peer.play.shutdownOnCoordinator(); peer.spawn.shutdownOnCoordinator(); }
                }
                return null;
            });
            try {
                var first = new Peer(root, world, registry, files, storage, A, 601);
                var other = new Peer(root, world, registry, files, storage, B, 602);
                peers.add(first);
                peers.add(other);
                try (var a = new Client(listener, sockets, first, B.id(), expectedChunk, vectors.get("join"));
                     var b = new Client(listener, sockets, other, A.id(), expectedChunk, null)) {
                    equal(b.content.slots().get(41), null);
                    equal(a.content.state(), 1);
                    equal(a.content.slots().get(41).count(), 5);
                    equal(StockItemData.name(a.content.slots().get(42).item()), "minecraft:diamond_sword");
                    // The authenticated first player owns the native named stack, not the claimed UUID.
                    equal(first.verified.get(), 1);
                    equal(other.verified.get(), 1);

                    a.wire.send(vectors.get("correct"));
                    a.wire.send(vectors.get("invalid-slot"));
                    a.wire.send(vectors.get("wrong"));
                    bytes(a.wire.read(), vectors.get("repair-slot"), "native stock slot repair after honest and invalid slot silence");
                    bytes(a.wire.read(), vectors.get("repair-cursor"), "native stock cursor repair");
                    a.wire.send(vectors.get("stale"));
                    bytes(a.wire.read(), vectors.get("stale-full"), "stale prediction did not override stock menu state");
                    equal(first.stock.actions.get(), 4); // valid, invalid index, wrong prediction, stale menu state
                    equal(other.stock.actions.get(), 0);

                    // Authenticated second peer sends an incomplete ordinary prediction; only its lease closes.
                    other.expected = BoundedPlayTranscript.CloseReason.REJECTED_PACKET;
                    byte[] wrong = vectors.get("wrong");
                    b.wire.send(Arrays.copyOf(wrong, wrong.length - 1));
                    try { b.result.get(8, TimeUnit.SECONDS); throw new AssertionError("invalid prediction stayed connected"); }
                    catch (ExecutionException rejection) { require(rejection.getCause() instanceof ProtocolException, "inventory protocol rejection"); }
                    equal(other.base.closed.get().reason(), BoundedPlayTranscript.CloseReason.REJECTED_PACKET);
                    require(first.play.connected(), "other peer failure closed the stock owner's lease");
                    bytes(Files.readAllBytes(otherPath), otherBefore, "invalid peer never rewrote its file");

                    a.socket.shutdownOutput();
                    equal(a.result.get(8, TimeUnit.SECONDS).profile(), A);
                    first.saved.get(8, TimeUnit.SECONDS);
                    var written = files.load(A.id()).orElseThrow().data();
                    equal(written.children().get("Inventory"), nativeExitSave.children().get("Inventory"));
                    bytes(NbtCodec.writeNetwork(new CompoundTag(Map.of("Inventory", written.children().get("Inventory")))),
                            vectors.get("saved-exit"), "persisted ordinary Inventory bytes match the official item-slot codec");
                    equal(written.children().get("FixtureOwner"), new StringTag("first"));
                    equal(written.children().get("playerGameType"), new IntTag(0));
                    var restored = StockPlayerSlots.restore(written);
                    equal(restored.menuSlot(41).count(), 2);
                    equal(restored.menuSlot(43).count(), 1);
                    equal(restored.menuSlot(44).count(), 2);

                    var reopened = new Peer(root, world, registry, files, storage, A, 603);
                    peers.add(reopened);
                    try (var next = new Client(listener, sockets, reopened, B.id(), expectedChunk, vectors.get("reconnect"))) {
                        equal(next.content.cursor(), null);
                        equal(next.content.slots().get(44), restored.menuSlot(44));
                        next.socket.shutdownOutput();
                        equal(next.result.get(8, TimeUnit.SECONDS).profile(), A);
                        reopened.saved.get(8, TimeUnit.SECONDS);
                    }
                }
                until(() -> peers.stream().noneMatch(p -> p.play.connected() || p.spawn.pending() != 0));
            } finally {
                stop.set(true);
                owner.get(8, TimeUnit.SECONDS);
            }
        }
        bytes(Files.readAllBytes(otherPath), otherBefore, "unmodified other peer file after world lock release");
    }

    private static void rejectsUnknownSavedRow(CompoundTag nativeSave) throws Exception {
        var list = (ListTag) nativeSave.children().get("Inventory");
        var row = new LinkedHashMap<>(((CompoundTag) list.elements().getFirst()).children());
        row.put("future_field", new StringTag("retain instead of dropping"));
        var bad = new CompoundTag(Map.of("Inventory", new ListTag(10, List.of(new CompoundTag(row)))));
        try { StockPlayerSlots.restore(bad); }
        catch (ProtocolException expected) { return; }
        throw new AssertionError("unsupported persisted row was silently accepted");
    }

    static void cursorClose(Path root, PinnedVanillaRegistrySnapshot registry, Map<String, byte[]> nativeClose) throws Exception {
        SavedWorldStartTest.setUp(root);
        SavedWorldTcpAdmissionTest.addTerrain(root);
        var before = (CompoundTag) NbtCodec.readNetwork(fixture().get("saved-exit"));
        var after = (CompoundTag) NbtCodec.readNetwork(nativeClose.get("saved"));
        var files = new PlayerSaveFiles(root.resolve("players/data"), Clock.systemUTC());
        files.save(A.id(), player(before, "first"));
        var expectedChunk = SavedWorldTcpAdmissionTest.feed(root).read(SavedWorldTcpAdmissionTest.CENTER).orElseThrow().encode();
        try (var world = SavedWorldStart.open(root); var listener = new ServerSocket();
             var sockets = Executors.newVirtualThreadPerTaskExecutor(); var storage = Executors.newSingleThreadExecutor();
             var ticks = Executors.newSingleThreadExecutor()) {
            var stop = new AtomicBoolean();
            var session = new Peer(root, world, registry, files, storage, A, 604, true);
            listener.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
            listener.setSoTimeout(9000);
            var owner = ticks.submit(() -> {
                try {
                    while (!stop.get()) {
                        session.spawn.tick();
                        session.play.tick(System.nanoTime() / 1_000_000);
                        Thread.sleep(2);
                    }
                } finally {
                    session.play.shutdownOnCoordinator();
                    session.spawn.shutdownOnCoordinator();
                }
                return null;
            });
            try (var client = new Client(listener, sockets, session, B.id(), expectedChunk, nativeClose.get("join"))) {
                require(client.content.cursor() == null, "fresh stock cursor starts empty");
                client.wire.send(nativeClose.get("pickup"));
                client.wire.send(nativeClose.get("close"));
                byte[] placed = client.wire.read();
                bytes(placed, nativeClose.get("placed"), "official close first returns the physical selected slot");
                equal(PlayStockInventoryReturns.read(placed).physicalSlot(), 5);
                bytes(client.wire.read(), nativeClose.get("slot"), "official subsequent menu slot observation");
                bytes(client.wire.read(), nativeClose.get("cursor"), "official subsequent empty cursor observation");
                equal(session.stock.actions.get(), 1);
                client.socket.shutdownOutput();
                equal(client.result.get(8, TimeUnit.SECONDS).profile(), A);
                session.saved.get(8, TimeUnit.SECONDS);
                var reloaded = files.load(A.id()).orElseThrow().data();
                equal(reloaded.children().get("Inventory"), after.children().get("Inventory"));
                bytes(NbtCodec.writeNetwork(new CompoundTag(Map.of("Inventory", reloaded.children().get("Inventory")))),
                        nativeClose.get("saved"), "real native close save does not duplicate or lose the cursor stock");
                var savedSlots = StockPlayerSlots.restore(reloaded);
                equal(savedSlots.selected(5).count(), 4);
                equal(savedSlots.selected(8), null);
            } finally {
                stop.set(true);
                owner.get(8, TimeUnit.SECONDS);
            }
        }
    }

    static void shiftTransfer(Path root, PinnedVanillaRegistrySnapshot registry, Map<String, byte[]> nativeMove) throws Exception {
        SavedWorldStartTest.setUp(root);
        SavedWorldTcpAdmissionTest.addTerrain(root);
        var before = (CompoundTag) NbtCodec.readNetwork(nativeMove.get("saved-before"));
        var after = (CompoundTag) NbtCodec.readNetwork(nativeMove.get("saved-after"));
        var files = new PlayerSaveFiles(root.resolve("players/data"), Clock.systemUTC());
        files.save(A.id(), player(before, "transfer"));
        files.save(B.id(), player(new CompoundTag(Map.of()), "untouched"));
        Path otherPath = root.resolve("players/data/" + B.id() + ".dat");
        byte[] otherBefore = Files.readAllBytes(otherPath);
        var expectedChunk = SavedWorldTcpAdmissionTest.feed(root).read(SavedWorldTcpAdmissionTest.CENTER).orElseThrow().encode();
        try (var world = SavedWorldStart.open(root); var listener = new ServerSocket();
             var sockets = Executors.newVirtualThreadPerTaskExecutor(); var storage = Executors.newSingleThreadExecutor();
             var ticks = Executors.newSingleThreadExecutor()) {
            var stop = new AtomicBoolean();
            var peers = new CopyOnWriteArrayList<Peer>();
            listener.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
            listener.setSoTimeout(9000);
            require(listener.getInetAddress().isLoopbackAddress(), "stock transfer scope is disposable loopback only");
            var owner = ticks.submit(() -> {
                try {
                    while (!stop.get()) {
                        long now = System.nanoTime() / 1_000_000;
                        for (var peer : peers) { peer.spawn.tick(); peer.play.tick(now); }
                        Thread.sleep(2);
                    }
                } finally {
                    for (var peer : peers) { peer.play.shutdownOnCoordinator(); peer.spawn.shutdownOnCoordinator(); }
                }
                return null;
            });
            try {
                var session = new Peer(root, world, registry, files, storage, A, 605);
                peers.add(session);
                try (var client = new Client(listener, sockets, session, B.id(), expectedChunk, nativeMove.get("join"))) {
                    require(client.content.cursor() == null && client.content.slots().get(45) == null,
                            "fresh ordinary stock begins without cursor or offhand");
                    equal(session.verified.get(), 1);
                    client.wire.send(nativeMove.get("hotbar-to-main"));
                    client.wire.send(nativeMove.get("main-to-hotbar"));
                    for (int slot : new int[] {11, 36, 44}) {
                        String key = "repair-slot-" + slot;
                        bytes(client.wire.read(), nativeMove.get(key), "honest shift was silent; next repair is " + key);
                    }
                    client.wire.send(nativeMove.get("stale-transfer"));
                    bytes(client.wire.read(), nativeMove.get("stale-full"), "stale shift executes then repairs actual stock");
                    equal(session.stock.actions.get(), 3);
                    client.socket.shutdownOutput();
                    equal(client.result.get(8, TimeUnit.SECONDS).profile(), A);
                    session.saved.get(8, TimeUnit.SECONDS);
                }
                var persisted = files.load(A.id()).orElseThrow().data();
                equal(persisted.children().get("Inventory"), after.children().get("Inventory"));
                bytes(NbtCodec.writeNetwork(new CompoundTag(Map.of("Inventory", persisted.children().get("Inventory")))),
                        nativeMove.get("saved-after"), "stock quick-transfer persisted Inventory exact after storage roundtrip");
                equal(persisted.children().get("SelectedItemSlot"), new IntTag(5));
                equal(persisted.children().get("playerGameType"), new IntTag(0));
                equal(persisted.children().get("FixtureOwner"), new StringTag("transfer"));
                require(!persisted.children().containsKey("equipment"), "shift-transfer did not write equipment");

                var reopened = new Peer(root, world, registry, files, storage, A, 606);
                peers.add(reopened);
                try (var client = new Client(listener, sockets, reopened, B.id(), expectedChunk, nativeMove.get("reconnect"))) {
                    equal(client.content.slots().get(36).count(), 64);
                    equal(client.content.slots().get(37).count(), 2);
                    equal(client.content.slots().get(44).count(), 64);
                    equal(client.content.slots().get(10).count(), 20);
                    require(client.content.cursor() == null && client.content.slots().get(45) == null,
                            "no claimed cursor or equipment survives authoritative save");
                    client.socket.shutdownOutput();
                    equal(client.result.get(8, TimeUnit.SECONDS).profile(), A);
                    reopened.saved.get(8, TimeUnit.SECONDS);
                }
                until(() -> peers.stream().noneMatch(p -> p.play.connected() || p.spawn.pending() != 0));
            } finally {
                stop.set(true);
                owner.get(8, TimeUnit.SECONDS);
            }
        }
        bytes(Files.readAllBytes(otherPath), otherBefore, "quick-transfer never rewrote a claimed UUID's file");
    }

    static CompoundTag player(CompoundTag inventory, String marker) {
        var fields = new LinkedHashMap<>(inventory.children());
        fields.put("SelectedItemSlot", new IntTag(5));
        fields.put("playerGameType", new IntTag(0));
        fields.put("FixtureOwner", new StringTag(marker));
        return PlayerSaveFiles.withPose(new CompoundTag(fields), DIM,
                new SavedPlayerPosition.Position(ORIGIN.x(), ORIGIN.y(), ORIGIN.z()), new SavedPlayerPosition.Rotation(-45, 12));
    }

    static class Peer implements ConfigSpawnBridge.Host, BoundedPlayTranscript.Host {
        final Path root;
        final SavedWorldStart world;
        final PlayerSaveFiles files;
        final ExecutorService storage;
        final PinnedVanillaRegistrySnapshot registry;
        final LoginPackets.Profile profile;
        final boolean stockCloseOutputs;
        final int dropCapacity;
        final SavedWorldTcpAdmissionTest.Headless base;
        final ConfigSpawnBridge spawn;
        final BoundedPlayTranscript play;
        final CompletableFuture<Void> saved = new CompletableFuture<>();
        final AtomicInteger verified = new AtomicInteger();
        volatile CompoundTag initial;
        volatile StockOwner stock;
        volatile BoundedPlayTranscript.CloseReason expected = BoundedPlayTranscript.CloseReason.PEER_EOF;

        Peer(Path root, SavedWorldStart world, PinnedVanillaRegistrySnapshot registry, PlayerSaveFiles files,
             ExecutorService storage, LoginPackets.Profile profile, int entity) {
            this(root, world, registry, files, storage, profile, entity, false);
        }

        Peer(Path root, SavedWorldStart world, PinnedVanillaRegistrySnapshot registry, PlayerSaveFiles files,
             ExecutorService storage, LoginPackets.Profile profile, int entity, boolean stockCloseOutputs) {
            this(root, world, registry, files, storage, profile, entity, stockCloseOutputs, 0);
        }

        Peer(Path root, SavedWorldStart world, PinnedVanillaRegistrySnapshot registry, PlayerSaveFiles files,
             ExecutorService storage, LoginPackets.Profile profile, int entity, boolean stockCloseOutputs, int dropCapacity) {
            this.root = root;
            this.world = world;
            this.registry = registry;
            this.files = files;
            this.storage = storage;
            this.profile = profile;
            this.stockCloseOutputs = stockCloseOutputs;
            this.dropCapacity = dropCapacity;
            this.base = new SavedWorldTcpAdmissionTest.Headless(world, registry, profile, null, null, entity, ORIGIN);
            spawn = new ConfigSpawnBridge(this, 1, Duration.ofSeconds(8));
            play = new BoundedPlayTranscript(this, 16, 4, Duration.ofSeconds(4));
        }

        int inventoryActions() { return stock.actions.get(); }
        int failedInventoryActions() { return stock.actionErrors.get(); }
        StockCursorDrops dropOwner() { return Objects.requireNonNull(stock.drops); }

        @Override public PlayerPlacement begin(Result authenticated) throws IOException { return base.begin(authenticated); }
        @Override public void recheckAdmission(Result authenticated) { base.recheckAdmission(authenticated); }
        @Override public int nextEntityId() { return base.nextEntityId(); }

        @Override public PlayJoinBootstrap.Bootstrap bootstrap(Result authenticated, PlayerPlacement.Join joined) throws IOException {
            var bootstrap = base.bootstrap(authenticated, joined);
            equal(joined.mode(), PlayJoinPackets.GameMode.SURVIVAL);
            stock = new StockOwner(StockPlayerSlots.restore(initial), base::inventoryReady, stockCloseOutputs,
                    dropCapacity == 0 ? null : new StockCursorDrops(authenticated.profile().id(), dropCapacity));
            var existing = base.tail;
            base.tail = new PlayPreChunkJoin(existing.others(), existing.self(), existing.border(), existing.time(), existing.spawn(),
                    existing.weather(), existing.ticking(), existing.steps(), existing.view(), existing.postEffects(),
                    new PlayLevelInfoPackets.Content(0, stock.initial.state(), Collections.nCopies(PlayerInventory.MENU_SLOTS,
                            PlayLevelInfoPackets.Stack.empty()), PlayLevelInfoPackets.Stack.empty()));
            return bootstrap;
        }

        PlayerInventory<Stack> stockInventory() { return stock.items; }
        PlayInventoryIngress inventoryRoute() { return stock.route(); }
        int selectedForSave() { return 5; }

        @Override public BoundedPlayTranscript.Session open(Result authenticated) throws IOException {
            return base.open(authenticated, inventoryRoute());
        }

        @Override public void closed(Result authenticated, BoundedPlayTranscript.CloseInfo ending) throws IOException {
            base.closed(authenticated, ending);
            equal(ending.reason(), expected);
            if (ending.reason() != BoundedPlayTranscript.CloseReason.PEER_EOF) return;
            require(stock.carried() == null, "fixture does not authoritatively discard a cursor item");
            require(stock.drops == null || stock.drops.pending() == 0, "fixture must retire accepted stock to its world owner before save");
            int selected = selectedForSave();
            var stable = StockPlayerSlots.write(initial, stock.items, selected);
            if (!new IntTag(selected).equals(stable.children().get("SelectedItemSlot"))) {
                var tags = new LinkedHashMap<>(stable.children());
                tags.put("SelectedItemSlot", new IntTag(selected));
                stable = new CompoundTag(tags);
            }
            var snapshot = stable;
            storage.submit(() -> {
                try { files.save(authenticated.profile().id(), snapshot); saved.complete(null); }
                catch (IOException e) { saved.completeExceptionally(e); }
            });
        }

        private Result serve(Socket socket, int port) throws Exception {
            socket.setSoTimeout(10000);
            var input = socket.getInputStream();
            var handshake = MinecraftProtocol.Handshake.decode(TcpFrameCodec.uncompressed().read(input));
            equal(handshake.intent(), MinecraftProtocol.Intent.LOGIN);
            equal(handshake.protocolVersion(), 779);
            equal(handshake.port(), port);
            var config = world.configuration(registry, "calcite-fixture");
            var session = new LoginConfigurationSession((name, digest, ip) -> {
                require(ip.isLoopbackAddress() && digest.matches("[0-9A-V]{40}"), "fixture verifier scope");
                verified.incrementAndGet();
                return name.equals(profile.name()) ? Optional.of(profile) : Optional.empty();
            }, config, SERVER, 32, true);
            return session.runWithPlayConversation(input, socket.getOutputStream(), socket.getInetAddress(), authenticated -> {
                // The real store is keyed by verifier-bound UUID, never by a client-claimed key.
                var prepared = storage.submit(() -> {
                    initial = files.load(authenticated.profile().id()).orElseThrow().data();
                    StockPlayerSlots.restore(initial); // preflight before a successful Configuration Finish
                    return new SavedWorldTcpAdmissionTest.Ready(world.prepare(authenticated), SavedWorldTcpAdmissionTest.collision(root));
                });
                try { base.ready.set(prepared.get(8, TimeUnit.SECONDS)); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new InterruptedIOException("saved stock admission interrupted"); }
                catch (ExecutionException | TimeoutException e) { throw new IOException("saved stock admission rejected", e); }
                var reservation = spawn.prepare(authenticated);
                return new LoginConfigurationSession.PreparedSpawn() {
                    public PlayJoinBootstrap.Bootstrap admit(Result verified) throws IOException { return reservation.admit(verified); }
                    public Optional<PlayPreChunkJoin> preChunkTail(Result verified) { equal(verified.profile(), profile); return Optional.of(base.tail); }
                    public Optional<PlayContainerPackets.ContentUpdate<Stack>> preChunkStockInventory(Result verified) {
                        equal(verified.profile(), profile);
                        return Optional.of(stock.initial);
                    }
                    public void close() throws IOException { reservation.close(); }
                };
            }, (authenticated, channel) -> play.run(authenticated, new BoundedPlayTranscript.PacketChannel() {
                public byte[] receive() throws IOException { return channel.receive(); }
                public void send(byte[] packet) throws IOException { channel.send(packet); }
                public void stopReading() throws IOException { if (!socket.isInputShutdown()) socket.shutdownInput(); }
            }));
        }
    }

    static final class Client implements AutoCloseable {
        final Socket socket = new Socket();
        final SavedWorldTcpAdmissionTest.Client wire;
        final Future<Result> result;
        PlayContainerPackets.ContentUpdate<Stack> content;
        Client(ServerSocket listener, ExecutorService sockets, Peer peer, UUID claimed, byte[] chunk, byte[] nativeJoin) throws Exception {
            result = sockets.submit(() -> { try (var server = listener.accept()) { return peer.serve(server, listener.getLocalPort()); } });
            socket.connect(listener.getLocalSocketAddress(), 6000);
            socket.setSoTimeout(10000);
            wire = new SavedWorldTcpAdmissionTest.Client(socket);
            wire.configure(peer.profile, listener.getLocalPort(), claimed, SERVER);
            bytes(wire.read(), calcite.wire.ConfigurationPackets.finish(), "saved slot admission before finish");
            wire.send(calcite.wire.ConfigurationPackets.acceptedFinish());
            PlayJoinBootstrap.PlayerPosition pos = null;
            for (String wanted : SavedWorldTcpAdmissionTest.PLAY_ORDER) {
                byte[] packet = wire.read();
                equal(PacketRegistry.name(PLAY, CLIENTBOUND, new PacketReader(packet).varInt()), wanted);
                if (wanted.equals("login")) equal(PlayJoinPackets.readLogin(packet).spawn().mode(), PlayJoinPackets.GameMode.SURVIVAL);
                if (wanted.equals("player_position")) pos = PlayJoinBootstrap.readPosition(packet);
                if (wanted.equals("container_set_content")) {
                    if (nativeJoin != null) bytes(packet, nativeJoin, "independently encoded native initial stock inventory packet");
                    content = PlayContainerPackets.readContent(packet, CODEC);
                }
            }
            equal(content.slots().size(), 46);
            PlayWorldPackets.readBatchStart(wire.read());
            bytes(wire.read(), chunk, "stock menu connection streamed actual saved Anvil chunk");
            equal(PlayWorldPackets.readBatchFinish(wire.read()), 1);
            wire.send(PlayWorldPackets.writeBatchAcknowledged(30));
            ack(wire, Objects.requireNonNull(pos));
            wire.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
            until(() -> peer.play.connected());
        }
        @Override public void close() throws IOException { socket.close(); }
    }

    private static final class StockOwner implements InventoryMenu.World<Stack> {
        final Thread owner = Thread.currentThread();
        final PlayerInventory<Stack> items;
        final BooleanSupplier ready;
        final boolean stockCloseOutputs;
        final InventoryMenu<Stack> menu;
        final StockCursorDrops drops;
        final AtomicInteger actions = new AtomicInteger();
        final AtomicInteger actionErrors = new AtomicInteger();
        final PlayContainerPackets.ContentUpdate<Stack> initial;
        private PlayContainerPackets.ContentUpdate<Stack> bootstrap;
        private Stack held;
        private Consumer<byte[]> send;
        StockOwner(PlayerInventory<Stack> items, BooleanSupplier ready, boolean stockCloseOutputs, StockCursorDrops drops) {
            this.items = items;
            this.ready = ready;
            this.stockCloseOutputs = stockCloseOutputs;
            this.drops = drops;
            menu = new InventoryMenu<>(this, 0);
            menu.initialize();
            initial = Objects.requireNonNull(bootstrap);
        }
        PlayInventoryIngress route() {
            owner();
            return new PlayInventoryIngress(out -> { require(send == null, "one inventory connection"); send = out; return menu; }, BOUNDS, stockCloseOutputs);
        }
        private void owner() { equal(Thread.currentThread(), owner); }
        public boolean ready() { owner(); return ready.getAsBoolean(); }
        public void acted() { owner(); actions.incrementAndGet(); }
        @Override public void suppressClickError(PlayContainerPackets.Header h, PlayContainerPackets.Predictions ignored) {
            owner();
            require(h.input() == PlayContainerPackets.Input.QUICK_CRAFT && h.slot() == -1, "unexpected stock menu action error");
            actionErrors.incrementAndGet();
        }
        public Stack slot(int n) { owner(); return items.menuSlot(n); }
        public Stack carried() { owner(); return held; }
        public void setSlot(int n, Stack stack) { owner(); items.setMenuSlot(n, stack); }
        public void setCarried(Stack stack) { owner(); held = stack; }
        public Stack withCount(Stack s, int count) { return new Stack(s.item(), count, s.patch()); }
        public int count(Stack s) { return s.count(); }
        public boolean sameStack(Stack a, Stack b) { return Objects.equals(a,b); }
        public boolean sameComponents(Stack a, Stack b) {
            return a.item() == b.item() && patch(a).equals(patch(b));
        }
        private Map<ScalarItemStacks.Component, ScalarItemStacks.Value> patch(Stack item) {
            var value = new LinkedHashMap<ScalarItemStacks.Component, ScalarItemStacks.Value>();
            for (var c : item.patch()) value.put(c.component(), c.value());
            return value;
        }
        public boolean mayPickup(int slot) { return slot >= 9 && slot <= 44; }
        public boolean mayPlace(int slot, Stack s) { return mayPickup(slot); }
        public int itemMaximum(Stack s) {
            return STACKS.effective(s, ScalarItemStacks.Component.MAX_STACK_SIZE) instanceof ScalarItemStacks.NumberValue n ? n.value() : 1;
        }
        public int slotMaximum(int slot, Stack s) { return Math.min(64, itemMaximum(s)); }
        public PlayContainerPackets.HashedStack hashVisible(Stack s) {
            try { return StockItemData.hashVisible(s); }
            catch (ProtocolException e) { throw new UncheckedIOException(e); }
        }
        public void sendFull(int state, List<Stack> s, Stack cursor) {
            owner();
            var body = new PlayContainerPackets.ContentUpdate<>(0, state, s, cursor);
            if (send == null) { require(bootstrap == null, "one owner join snapshot"); bootstrap = body; }
            else try { send.accept(PlayContainerPackets.writeContent(body, CODEC)); }
            catch (ProtocolException e) { throw new UncheckedIOException(e); }
        }
        public void sendSlot(int state, int slot, Stack s) {
            owner();
            try { send.accept(PlayContainerPackets.writeSlot(new PlayContainerPackets.SlotUpdate<>(0, state, (short) slot, s), CODEC)); }
            catch (ProtocolException e) { throw new UncheckedIOException(e); }
        }
        public void sendCursor(Stack cursor) {
            owner();
            try { send.accept(PlayContainerPackets.writeCursor(cursor, CODEC)); }
            catch (ProtocolException e) { throw new UncheckedIOException(e); }
        }
        @Override public boolean commitCursorThrow(Stack stock) {
            owner();
            return drops == null ? InventoryMenu.World.super.commitCursorThrow(stock) : drops.offer(stock);
        }
        @Override public void closeInventory() {
            owner();
            if (!stockCloseOutputs || !ready() || held == null) return;
            try {
                var plan = StockCursorReturn.plan(items, 5, held).orElseThrow(
                        () -> new ProtocolException("bounded ordinary close requires a complete no-drop return"));
                var returned = new java.util.ArrayList<byte[]>();
                for (var placed : plan.placements()) returned.add(PlayStockInventoryReturns.write(
                        new PlayStockInventoryReturns.Placed(placed.slot(), placed.resultingStack())));
                if (!plan.apply(items, 5, held)) throw new ProtocolException("authoritative cursor close plan became stale");
                held = null;
                for (byte[] packet : returned) send.accept(packet);
            } catch (ProtocolException e) { throw new UncheckedIOException(e); }
        }
    }

    private static Map<String, byte[]> fixture() throws IOException {
        var input = StockInventoryTcpTest.class.getResourceAsStream("/calcite/world/stock-inventory-tcp-native-26.4.1.tsv");
        var values = new LinkedHashMap<String, byte[]>();
        try (var r = new BufferedReader(new InputStreamReader(Objects.requireNonNull(input), StandardCharsets.UTF_8))) {
            for (String line; (line = r.readLine()) != null;) {
                if (line.startsWith("#")) continue;
                var t = line.split("\t", -1);
                require(t.length == 2 && values.putIfAbsent(t[0], HexFormat.of().parseHex(t[1])) == null, "unique official vectors");
            }
        }
        equal(values.size(), 11);
        return values;
    }

    static void bytes(byte[] actual, byte[] expected, String reason) {
        if (!Arrays.equals(actual, expected)) {
            throw new AssertionError(reason + "\nactual " + HexFormat.of().formatHex(actual)
                    + "\nexpected " + HexFormat.of().formatHex(expected));
        }
    }
}
