package calcite.world;

import calcite.ServerMain;
import calcite.game.Vec3;
import calcite.runtime.PlayerSaveFiles;
import calcite.runtime.PreparedLocalService;
import calcite.runtime.PreparedWorldPlay;
import calcite.runtime.SavedPlayerPosition.Position;
import calcite.runtime.SavedPlayerPosition.Rotation;
import calcite.runtime.StockPlayerSlots;
import calcite.wire.ConfigurationPackets;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.LoginPackets;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.Tag;
import calcite.wire.PacketReader;
import calcite.wire.PacketRegistry;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayBlockUsePackets;
import calcite.wire.PlayJoinBootstrap;
import calcite.wire.PlayMovementPackets;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.jar.JarFile;

public final class PreparedLocalServiceTest {
    private static final String DRIVER_FAILURE = "fixture stops after the in-memory placement";
    private static final UUID ID = new UUID(501, 823);
    private static final Result LOCAL = new Result(new LoginPackets.Profile(ID, "PackagedPlayer", List.of()),
            ConfigurationPackets.ClientInformation.defaults(), Optional.empty(), true);
    private static final Position MOVED = new Position(8.375, 64, 8.625);
    private static final Vec3 FEET = new Vec3(MOVED.x(), MOVED.y(), MOVED.z());
    private static final Rotation LOOK = new Rotation(31, -9);

    public static void main(String[] args) throws Exception {
        if (args.length != 0) checkJar(Path.of(args[0]));
        String asset = System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        var registry = asset == null ? null : PinnedVanillaRegistrySnapshot.load(Path.of(asset));
        Path root = Files.createTempDirectory("calcite-local-service");
        try {
            PreparedWorldEditTest.seed(root, ID);
            var player = root.resolve("players/data/" + ID + ".dat");
            var regions = root.resolve("dimensions/minecraft/overworld/region");
            var region = regions.resolve("r.0.0.mca");
            var level = root.resolve("level.dat");
            byte[] oldPlayer = Files.readAllBytes(player), oldRegion = Files.readAllBytes(region), oldLevel = Files.readAllBytes(level);

            try {
                launch(root, registry, true);
                throw new AssertionError("failed owner launch was reported as saved");
            } catch (IOException expected) {
                equal(DRIVER_FAILURE, expected.getMessage());
            }
            bytes(oldPlayer, Files.readAllBytes(player));
            bytes(oldRegion, Files.readAllBytes(region));
            equal(false, Files.exists(player.resolveSibling(ID + ".dat_old")));

            launch(root, registry, false);
            bytes(oldPlayer, Files.readAllBytes(player.resolveSibling(ID + ".dat_old")));
            bytes(oldLevel, Files.readAllBytes(level));
            try (var reopened = SavedWorldStart.open(root)) {
                var prepared = reopened.prepare(LOCAL);
                var placement = prepared.begin(LOCAL, () -> 17);
                equal(calcite.runtime.PlayerPlacement.State.READY, placement.tick());
                var joined = placement.commit(() -> 906);
                equal(MOVED, joined.position());
                equal(LOOK, joined.rotation());
                equal(1, StockPlayerSlots.restore(joined.savedData()).selected(PreparedWorldEditTest.SLOT).count());
                var feed = SavedChunkFeed.vanilla(regions, PreparedWorldEditTest.BOUNDS, (p, entity) -> Optional.empty());
                var at = PreparedWorldEditTest.TARGET;
                equal(PreparedWorldEditTest.STATE, feed.readLoaded(at.chunk()).orElseThrow().world().block(at.x(), at.y(), at.z()));
            }
            refusePlayerEncodingBeforeTerrain(Files.createDirectory(root.resolve("unencodable")),registry);
            refusePlayerBackupBeforeTerrain(Files.createDirectory(root.resolve("bad-backup")),registry);
            System.out.println("Prepared local service: owner stop → peer drain → storage flush/reopen; prepublication failures leave both files unchanged"
                    + (args.length == 0 ? "" : " (production classes loaded from the packaged JAR)"));
        } finally {
            try (var files = Files.walk(root)) {
                for (var p : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
    }

    private static void refusePlayerEncodingBeforeTerrain(Path root,PinnedVanillaRegistrySnapshot registry)throws Exception {
        PreparedWorldEditTest.seed(root,ID);
        var store=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
        var existing=store.load(ID).orElseThrow().data();
        // A valid save fills the tag budget. The normal close adds the final UUID tag.
        equal(false,existing.children().containsKey("UUID"));
        var fields=new LinkedHashMap<>(existing.children());
        int padding=NbtCodec.DEFAULT_LIMITS.tags()-tagCount(existing)-1;
        fields.put("FixturePadding",new ListTag(1,Collections.nCopies(padding,new ByteTag((byte)0))));
        var atLimit=new CompoundTag(fields);
        equal(NbtCodec.DEFAULT_LIMITS.tags(),tagCount(atLimit));
        store.save(ID,atLimit);
        equal(atLimit,store.load(ID).orElseThrow().data());
        var before=SavedWorldTcpAdmissionTest.bytesByRelativePath(root);
        try {
            launch(root,registry,false);
            throw new AssertionError("unencodable player save was reported as saved");
        } catch(IOException expected) {
            equal("NBT tag or depth budget exceeded",expected.getMessage());
        }
        SavedWorldTcpAdmissionTest.checkSavedBytes(root,before);
    }

    private static void refusePlayerBackupBeforeTerrain(Path root,PinnedVanillaRegistrySnapshot registry)throws Exception {
        PreparedWorldEditTest.seed(root,ID);
        var backup=Files.createDirectory(root.resolve("players/data/"+ID+".dat_old"));
        Files.writeString(backup.resolve("sentinel"),"leave this alone");
        var before=SavedWorldTcpAdmissionTest.bytesByRelativePath(root);
        try {
            launch(root,registry,false);
            throw new AssertionError("invalid player backup was reported as saved");
        } catch(IOException expected) {
            equal("expected a regular player file: "+ID+".dat_old",expected.getMessage());
        }
        SavedWorldTcpAdmissionTest.checkSavedBytes(root,before);
    }

    private static int tagCount(Tag tag) {
        return 1+switch(tag) {
            case CompoundTag compound -> compound.children().values().stream().mapToInt(PreparedLocalServiceTest::tagCount).sum();
            case ListTag list -> list.elements().stream().mapToInt(PreparedLocalServiceTest::tagCount).sum();
            default -> 0;
        };
    }

    private static void launch(Path root, PinnedVanillaRegistrySnapshot registry, boolean fail) throws Exception {
        var peer = new Peer();
        final class Control implements PreparedLocalService.AfterTick {
            boolean staged;
            public boolean continuePlaying(PreparedWorldPlay play) throws IOException {
                if (fail && peer.debit) throw new IOException(DRIVER_FAILURE);
                if (peer.ack) return false;
                if (!staged && play.snapshot().filter(s -> s.loaded() && s.position().equals(FEET)).isPresent()) {
                    staged = true;
                    play.placeOnNextTick(new PlayBlockUsePackets.UseItemOn(0, PreparedWorldEditTest.SUPPORT.pack(),
                            1, .5f, 1f, .5f, false, false, 23));
                }
                return true;
            }
        }
        try {
            long ticks = PreparedLocalService.run(root, PreparedLocalService.Access.EDITABLE,
                    world -> PreparedWorldPlay.prepareEditable(world, LOCAL, () -> 17, () -> 905,
                            (connection, saved, joined, position) -> PreparedWorldLifecycleTest.presentation(
                                    world, connection, saved, joined, position, registry, true),
                            (click, dest, shape) -> click.hit().pos().pack() == PreparedWorldEditTest.SUPPORT.pack()
                                    && dest.equals(PreparedWorldEditTest.TARGET)),
                    peer, 120, new Control());
            equal(true, ticks >= 3 && ticks < 120);
            equal(true, peer.ack);
        } catch (IOException failure) {
            if (fail && DRIVER_FAILURE.equals(failure.getMessage())) {
                equal(true, peer.debit);
                equal(true, peer.stopped);
            }
            throw failure;
        }
        equal(true, peer.debit);
        equal(true, peer.stopped);
    }

    private static final class Peer implements PreparedWorldPlay.LocalPeer {
        private static final byte[] EOF = new byte[0];
        private final ArrayBlockingQueue<byte[]> script = new ArrayBlockingQueue<>(8);
        private final byte[] stock = PreparedWorldEditTest.nativeBody("consumed-slot");
        private final byte[] blockAck = PreparedWorldEditTest.nativeBody("ack-23");
        private volatile boolean debit, ack, stopped;
        private boolean firstBatch;

        Peer() throws IOException {}
        public void acknowledgePreparedSpawn() {}
        public void joined(PlayJoinBootstrap.Bootstrap bootstrap, List<byte[]> bodies) {
            equal(22, bodies.size());
            var warp = bootstrap.position();
            offer(new PlayMovementPackets.TeleportAccepted(warp.teleportId(), warp.x(), warp.y(), warp.z(), warp.yaw(), warp.pitch()));
            offer(new PlayMovementPackets.PlayerLoaded());
        }
        private void offer(PlayMovementPackets.Inbound body) { script.add(PlayMovementPackets.write(body)); }
        public byte[] receive() throws IOException {
            try {
                var body = script.take();
                return body == EOF ? null : body;
            } catch (InterruptedException stop) {
                Thread.currentThread().interrupt();
                throw new IOException("local fixture peer interrupted", stop);
            }
        }
        public void send(byte[] body) throws IOException {
            var name = PacketRegistry.name(MinecraftProtocol.State.PLAY, PacketRegistry.Direction.CLIENTBOUND,
                    new PacketReader(body).varInt());
            if (!firstBatch && name.equals("chunk_batch_finished")) {
                firstBatch = true;
                offer(new PlayMovementPackets.PositionRotation(MOVED.x(), MOVED.y(), MOVED.z(), LOOK.yaw(), LOOK.pitch(), 1));
                offer(new PlayMovementPackets.TickEnd());
            }
            if (name.equals("container_set_slot")) { bytes(stock, body); debit = true; }
            if (name.equals("block_changed_ack")) { bytes(blockAck, body); ack = true; }
            equal(false, name.equals("keep_alive"));
        }
        public void stopReading() {
            if (stopped) return;
            stopped = true;
            script.add(EOF);
        }
    }

    private static void checkJar(Path path) throws Exception {
        try (var jar = new JarFile(path.toFile())) {
            equal("calcite.ServerMain", jar.getManifest().getMainAttributes().getValue("Main-Class"));
        }
        for (var type : List.of(ServerMain.class, PreparedLocalService.class, PreparedWorldPlay.class)) {
            var origin = Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI());
            equal(true, Files.isSameFile(path, origin));
        }
    }

    private static void bytes(byte[] want, byte[] got) {
        if (!Arrays.equals(want, got)) throw new AssertionError("different bytes");
    }

    private static void equal(Object want, Object got) {
        if (!Objects.equals(want, got)) throw new AssertionError("expected " + want + ", got " + got);
    }
}
