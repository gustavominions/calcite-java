package calcite.world;

import calcite.runtime.PlayerSaveFiles;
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
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import static calcite.world.SavedWorldTcpAdmissionTest.equal;
import static calcite.world.SavedWorldTcpAdmissionTest.require;
import static calcite.world.SavedWorldTcpAdmissionTest.until;
import static calcite.world.StockInventoryTcpTest.bytes;
import static calcite.world.StockInventoryTcpTest.player;

public final class StockQuickCraftTcpTest {
    private static final LoginPackets.Profile OWNER = new LoginPackets.Profile(new UUID(702, 1), "QuickCraftOwner", List.of());
    private static final UUID CLAIMED = new UUID(702, 2);
    private static final List<String> PREPARE = List.of("pickup", "begin", "add-first", "rejected-add", "add-other",
            "add-empty", "duplicate-add");
    private static final List<String> COMMIT = List.of("commit-slot-36", "commit-slot-38", "commit-cursor");
    private static final List<String> UNKNOWN = List.of("unknown-begin", "unknown-add", "unknown-end");
    private static final List<String> ORIGINAL = List.of("join", "commit-slot-36", "commit-slot-38", "commit-cursor",
            "stale-full", "saved-after", "reconnect");

    public static void main(String[] args) throws Exception {
        var official = fixture("native");
        var original = fixture("calcite");
        equal(official.size(), 20);
        equal(List.copyOf(original.keySet()), ORIGINAL);
        for (String key : ORIGINAL) bytes(original.get(key), official.get(key), "exact Calcite/official " + key);

        String path = System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if (path == null) {
            System.out.println("Stock quick-craft original/official bytes matched; TCP skipped: verified registry export not supplied.");
            System.out.println("ok");
            return;
        }
        Path root = Files.createTempDirectory("calcite-stock-quick-craft");
        try { replay(root, PinnedVanillaRegistrySnapshot.load(Path.of(path)), official); }
        finally {
            try (var all = Files.walk(root)) {
                for (var file : all.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
            }
        }
        System.out.println("Stock quick-craft TCP: native drag phases, action fault isolation, exact repairs, save and rejoin.");
    }

    private static void replay(Path root, PinnedVanillaRegistrySnapshot registry, Map<String, byte[]> nativeDrag) throws Exception {
        SavedWorldStartTest.setUp(root);
        SavedWorldTcpAdmissionTest.addTerrain(root);
        var before = (CompoundTag) NbtCodec.readNetwork(nativeDrag.get("saved-before"));
        var after = (CompoundTag) NbtCodec.readNetwork(nativeDrag.get("saved-after"));
        var files = new PlayerSaveFiles(root.resolve("players/data"), Clock.systemUTC());
        files.save(OWNER.id(), player(before, "drag"));
        files.save(CLAIMED, player(new CompoundTag(Map.of()), "claimed"));
        Path other = root.resolve("players/data/" + CLAIMED + ".dat");
        byte[] otherBefore = Files.readAllBytes(other);
        var expectedChunk = SavedWorldTcpAdmissionTest.feed(root).read(SavedWorldTcpAdmissionTest.CENTER).orElseThrow().encode();
        try (var world = SavedWorldStart.open(root); var listener = new ServerSocket();
             var sockets = Executors.newVirtualThreadPerTaskExecutor(); var storage = Executors.newSingleThreadExecutor();
             var ticks = Executors.newSingleThreadExecutor()) {
            var stop = new AtomicBoolean();
            var peers = new CopyOnWriteArrayList<StockInventoryTcpTest.Peer>();
            listener.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
            listener.setSoTimeout(9000);
            require(listener.getInetAddress().isLoopbackAddress(), "disposable stock drag listener must be local");
            var owner = ticks.submit(() -> {
                try {
                    while (!stop.get()) {
                        long now = System.nanoTime() / 1_000_000;
                        for (var p : peers) { p.spawn.tick(); p.play.tick(now); }
                        Thread.sleep(2);
                    }
                } finally {
                    for (var p : peers) { p.play.shutdownOnCoordinator(); p.spawn.shutdownOnCoordinator(); }
                }
                return null;
            });
            try {
                var session = new StockInventoryTcpTest.Peer(root, world, registry, files, storage, OWNER, 701);
                peers.add(session);
                try (var client = new StockInventoryTcpTest.Client(listener, sockets, session, CLAIMED, expectedChunk, nativeDrag.get("join"))) {
                    require(client.content.cursor() == null && client.content.slots().get(45) == null, "ordinary stock survival join");
                    equal(session.verified.get(), 1);
                    for (String key : PREPARE) client.wire.send(nativeDrag.get(key));
                    client.wire.send(nativeDrag.get("commit-move"));
                    for (String key : COMMIT) bytes(client.wire.read(), nativeDrag.get(key), "only expected commit repair " + key);
                    equal(session.inventoryActions(), 8);
                    equal(session.failedInventoryActions(), 1);
                    require(session.play.connected(), "recoverable menu action error did not close the stock owner");
                    for (String key : UNKNOWN) client.wire.send(nativeDrag.get(key));
                    client.wire.send(nativeDrag.get("stale-pickup"));
                    bytes(client.wire.read(), nativeDrag.get("stale-full"), "unsupported drag is silent; stale cleanup resends actual state");
                    equal(session.inventoryActions(), 12);
                    equal(session.failedInventoryActions(), 1);
                    client.socket.shutdownOutput();
                    equal(client.result.get(8, TimeUnit.SECONDS).profile(), OWNER);
                    session.saved.get(8, TimeUnit.SECONDS);
                }
                var persisted = files.load(OWNER.id()).orElseThrow().data();
                equal(persisted.children().get("Inventory"), after.children().get("Inventory"));
                bytes(NbtCodec.writeNetwork(new CompoundTag(Map.of("Inventory", persisted.children().get("Inventory")))),
                        nativeDrag.get("saved-after"), "exact persisted ordinary drag Inventory after GZIP reopen");
                equal(persisted.children().get("SelectedItemSlot"), new IntTag(5));
                equal(persisted.children().get("playerGameType"), new IntTag(0));
                equal(persisted.children().get("FixtureOwner"), new StringTag("drag"));
                require(!persisted.children().containsKey("equipment"), "quick craft did not write equipment");

                var reopened = new StockInventoryTcpTest.Peer(root, world, registry, files, storage, OWNER, 702);
                peers.add(reopened);
                try (var client = new StockInventoryTcpTest.Client(listener, sockets, reopened, CLAIMED, expectedChunk, nativeDrag.get("reconnect"))) {
                    equal(client.content.slots().get(36).count(), 64);
                    equal(client.content.slots().get(37).count(), 20);
                    equal(client.content.slots().get(38).count(), 2);
                    equal(client.content.slots().get(39).count(), 2);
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

    private static Map<String, byte[]> fixture(String source) throws Exception {
        String path = "/calcite/world/stock-quick-craft-tcp-" + source + "-26.4.1.tsv";
        var stream = StockQuickCraftTcpTest.class.getResourceAsStream(path);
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
