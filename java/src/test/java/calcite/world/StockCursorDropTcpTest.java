package calcite.world;

import calcite.runtime.PlayerSaveFiles;
import calcite.runtime.StockCursorDrops;
import calcite.wire.LoginPackets;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import static calcite.world.SavedWorldTcpAdmissionTest.equal;
import static calcite.world.SavedWorldTcpAdmissionTest.require;
import static calcite.world.SavedWorldTcpAdmissionTest.until;
import static calcite.world.StockInventoryTcpTest.bytes;
import static calcite.world.StockInventoryTcpTest.player;

public final class StockCursorDropTcpTest {
    private static final LoginPackets.Profile OWNER = new LoginPackets.Profile(new UUID(704, 1), "CursorDropOwner", List.of());
    private static final UUID CLAIMED = new UUID(704, 2);
    private static final List<String> ORIGINAL = List.of("join", "drop-one", "full-cursor", "stale-full", "drop-all",
            "closed-cursor", "saved-after", "reconnect");

    public static void main(String[] args) throws Exception {
        var official = fixture("native");
        var original = fixture("calcite");
        equal(official.size(), 16);
        equal(List.copyOf(original.keySet()), ORIGINAL);
        for (String key : ORIGINAL) bytes(original.get(key), official.get(key), "exact Calcite/official " + key);

        String path = System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if (path == null) {
            System.out.println("Stock cursor-drop original/official bytes matched; TCP skipped: verified registry export not supplied.");
            System.out.println("ok");
            return;
        }
        Path root = Files.createTempDirectory("calcite-stock-cursor-drop");
        try { replay(root, PinnedVanillaRegistrySnapshot.load(Path.of(path)), official); }
        finally {
            try (var all = Files.walk(root)) {
                for (var file : all.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
            }
        }
        System.out.println("Stock cursor-drop TCP: exact predicted throws and fail-closed full/closed stock preservation; GZIP save and reconnect.");
    }

    private static void replay(Path root, PinnedVanillaRegistrySnapshot registry, Map<String, byte[]> nativeDrop) throws Exception {
        SavedWorldStartTest.setUp(root);
        SavedWorldTcpAdmissionTest.addTerrain(root);
        var before = (CompoundTag) NbtCodec.readNetwork(nativeDrop.get("saved-before"));
        var after = (CompoundTag) NbtCodec.readNetwork(nativeDrop.get("saved-after"));
        var files = new PlayerSaveFiles(root.resolve("players/data"), Clock.systemUTC());
        files.save(OWNER.id(), player(before, "drop"));
        files.save(CLAIMED, player(new CompoundTag(Map.of()), "claimed"));
        Path other = root.resolve("players/data/" + CLAIMED + ".dat");
        byte[] otherBefore = Files.readAllBytes(other);
        var expectedChunk = SavedWorldTcpAdmissionTest.feed(root).read(SavedWorldTcpAdmissionTest.CENTER).orElseThrow().encode();
        var operations = new LinkedBlockingQueue<Runnable>();
        try (var world = SavedWorldStart.open(root); var listener = new ServerSocket();
             var sockets = Executors.newVirtualThreadPerTaskExecutor(); var storage = Executors.newSingleThreadExecutor();
             var ticks = Executors.newSingleThreadExecutor()) {
            var stop = new AtomicBoolean();
            var peers = new CopyOnWriteArrayList<StockInventoryTcpTest.Peer>();
            listener.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
            listener.setSoTimeout(9000);
            require(listener.getInetAddress().isLoopbackAddress(), "disposable stock handoff listener must be local");
            var owner = ticks.submit(() -> {
                try {
                    while (!stop.get()) {
                        long now = System.nanoTime() / 1_000_000;
                        for (var p : peers) { p.spawn.tick(); p.play.tick(now); }
                        for (Runnable work; (work = operations.poll()) != null;) work.run();
                        Thread.sleep(2);
                    }
                } finally {
                    for (var p : peers) { p.play.shutdownOnCoordinator(); p.spawn.shutdownOnCoordinator(); }
                }
                return null;
            });
            try {
                var session = new StockInventoryTcpTest.Peer(root, world, registry, files, storage, OWNER, 705, false, 1);
                peers.add(session);
                try (var client = new StockInventoryTcpTest.Client(listener, sockets, session, CLAIMED, expectedChunk, nativeDrop.get("join"))) {
                    require(client.content.cursor() == null && client.content.slots().get(45) == null, "ordinary stock survival join");
                    equal(session.verified.get(), 1);
                    client.wire.send(nativeDrop.get("pickup"));
                    client.wire.send(nativeDrop.get("throw-one"));
                    client.wire.send(nativeDrop.get("full-request"));
                    bytes(client.wire.read(), nativeDrop.get("full-cursor"), "first throw silent; full handoff preserves four-item cursor");
                    equal(session.inventoryActions(), 3);
                    require(session.play.connected(), "backpressure is not a connection error");
                    var first = ownerStep(operations, () -> session.dropOwner().drain());
                    receipt(first, nativeDrop.get("drop-one"), "accepted one-item handoff");

                    client.wire.send(nativeDrop.get("throw-all"));
                    bytes(client.wire.read(), nativeDrop.get("stale-full"), "accepted stale outside action repairs authoritative content");
                    var second = ownerStep(operations, () -> {
                        var drops = session.dropOwner().drain();
                        session.dropOwner().closeForOffers();
                        return drops;
                    });
                    receipt(second, nativeDrop.get("drop-all"), "accepted four-item handoff");

                    client.wire.send(nativeDrop.get("pickup-other"));
                    client.wire.send(nativeDrop.get("closed-request"));
                    bytes(client.wire.read(), nativeDrop.get("closed-cursor"), "closed handoff preserves unrelated seven-item cursor");
                    equal(session.inventoryActions(), 6);
                    require(ownerStep(operations, () -> session.dropOwner().drain()).isEmpty(), "denied actions never enqueue receipts");
                    require(session.play.connected(), "closed stock handoff does not close the connection");
                    client.wire.send(nativeDrop.get("put-back"));
                    until(() -> session.inventoryActions() == 7);
                    client.socket.shutdownOutput();
                    equal(client.result.get(8, TimeUnit.SECONDS).profile(), OWNER);
                    session.saved.get(8, TimeUnit.SECONDS);
                }
                var persisted = files.load(OWNER.id()).orElseThrow().data();
                equal(persisted.children().get("Inventory"), after.children().get("Inventory"));
                bytes(NbtCodec.writeNetwork(new CompoundTag(Map.of("Inventory", persisted.children().get("Inventory")))),
                        nativeDrop.get("saved-after"), "exact persisted ordinary stock drop Inventory after GZIP reopen");
                equal(persisted.children().get("SelectedItemSlot"), new IntTag(5));
                equal(persisted.children().get("playerGameType"), new IntTag(0));
                equal(persisted.children().get("FixtureOwner"), new StringTag("drop"));
                require(!persisted.children().containsKey("equipment"), "outside cursor drop did not write equipment");

                var reopened = new StockInventoryTcpTest.Peer(root, world, registry, files, storage, OWNER, 706);
                peers.add(reopened);
                try (var client = new StockInventoryTcpTest.Client(listener, sockets, reopened, CLAIMED, expectedChunk, nativeDrop.get("reconnect"))) {
                    equal(client.content.slots().get(37).count(), 7);
                    require(client.content.slots().get(41) == null, "accepted dropped stock must not reappear in inventory");
                    require(client.content.cursor() == null && client.content.slots().get(45) == null, "no extra cursor or equipment after reconnect");
                    client.socket.shutdownOutput();
                    equal(client.result.get(8, TimeUnit.SECONDS).profile(), OWNER);
                    reopened.saved.get(8, TimeUnit.SECONDS);
                }
                until(() -> peers.stream().noneMatch(peer -> peer.play.connected() || peer.spawn.pending() != 0));
            } finally {
                stop.set(true);
                owner.get(8, TimeUnit.SECONDS);
            }
        }
        bytes(Files.readAllBytes(other), otherBefore, "verified stock owner never rewrites a claimed UUID's save");
    }

    private static void receipt(List<StockCursorDrops.Drop> accepted, byte[] nativeItem, String label) throws Exception {
        equal(accepted.size(), 1);
        var drop = accepted.getFirst();
        equal(drop.thrower(), OWNER.id());
        bytes(NbtCodec.writeNetwork(drop.item()), nativeItem, label);
    }

    private static <T> T ownerStep(LinkedBlockingQueue<Runnable> operations, Supplier<T> work) throws Exception {
        var result = new CompletableFuture<T>();
        operations.add(() -> {
            try { result.complete(work.get()); }
            catch (Throwable failure) { result.completeExceptionally(failure); }
        });
        return result.get(8, TimeUnit.SECONDS);
    }

    private static Map<String, byte[]> fixture(String source) throws Exception {
        String path = "/calcite/world/stock-cursor-drop-tcp-" + source + "-26.4.1.tsv";
        var stream = StockCursorDropTcpTest.class.getResourceAsStream(path);
        var rows = new LinkedHashMap<String, byte[]>();
        try (var reader = new BufferedReader(new InputStreamReader(Objects.requireNonNull(stream, path), StandardCharsets.UTF_8))) {
            for (String line; (line = reader.readLine()) != null;) {
                if (line.startsWith("#")) continue;
                String[] f = line.split("\t", -1);
                require(f.length == 2 && rows.putIfAbsent(f[0], HexFormat.of().parseHex(f[1])) == null, "unique native fixture");
            }
        }
        return rows;
    }
}
