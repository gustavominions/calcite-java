package calcite.world;

import calcite.runtime.PreparedLocalService;
import calcite.runtime.PreparedWorldPlay;
import calcite.runtime.TickRate;
import calcite.wire.ConfigurationPackets;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.LoginPackets;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.LongTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.PacketReader;
import calcite.wire.PacketRegistry;
import calcite.wire.PlayJoinBootstrap;
import calcite.wire.PlayLevelInfoPackets;
import calcite.wire.PlayMovementPackets;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;

public final class PreparedLocalWorldTimeTest {
    private static final UUID ID = new UUID(506, 825);
    private static final Result LOCAL = new Result(new LoginPackets.Profile(ID, "ClockPlayer", List.of()),
            ConfigurationPackets.ClientInformation.defaults(), Optional.empty(), true);
    private static final Set<Long> SAMPLED_TICKS = Set.of(1L, 19L, 20L, 22L, 23L, 24L, 40L, 41L, 60L);

    public static void main(String[] args) throws Exception {
        var root = Files.createTempDirectory("calcite-local-clock-preview");
        try {
            PreparedWorldEditTest.seed(root, ID);
            var level = root.resolve("level.dat");
            var storage = root.resolve("data/minecraft");
            var clocks = storage.resolve("world_clocks.dat");
            var beforeLevel = Files.readAllBytes(level);
            var beforeClocks = Files.readAllBytes(clocks);
            var rate = new TickRate();
            var peer = new Peer();
            var owner = new ArrayList<String>();
            long completed = PreparedLocalService.runWithWorldTime(root,
                    world -> PreparedWorldPlay.prepare(world, LOCAL, () -> 17L, () -> 905,
                            (result, saved, joined, position) -> PreparedWorldLifecycleTest.presentation(
                                    world, result, saved, joined, position, null, false)),
                    peer, 110, rate, (play, time) -> {
                        long tick = time.serverTick();
                        if (SAMPLED_TICKS.contains(tick)) {
                            var overworld = time.clocks().clocks().getFirst();
                            var end = time.clocks().clocks().getLast();
                            owner.add("owner " + tick + " " + time.gameTime() + " " + time.runsNormally()
                                    + " " + overworld.totalTicks() + " " + overworld.partialTick()
                                    + " " + end.totalTicks() + " " + end.partialTick());
                        }
                        if (tick == 19) rate.setFrozen(true);
                        if (tick == 22) equal(true, rate.step(1));
                        if (tick == 40) rate.setFrozen(false);
                        return tick < 60;
                    });
            equal(60L, completed);
            equal(true, peer.stopped);
            try (var input = Objects.requireNonNull(PreparedLocalWorldTimeTest.class
                    .getResourceAsStream("/calcite/runtime/local-world-time-26.4.1.txt"))) {
                var original = new String(input.readAllBytes(), StandardCharsets.US_ASCII).lines().toList();
                equal(original.stream().filter(line -> line.startsWith("owner ")).toList(), owner);
                equal(original.stream().filter(line -> line.startsWith("wire ")).toList(), peer.wire);
            }
            equal(true, Arrays.equals(beforeLevel, Files.readAllBytes(level)));
            equal(true, Arrays.equals(beforeClocks, Files.readAllBytes(clocks)));
            var scheduled = storage.resolve("scheduled_events.dat");
            var entry = new CompoundTag(Map.of("id", new StringTag("demo"), "trigger_time", new LongTag(12346),
                    "callback", new CompoundTag(Map.of("type", new StringTag("minecraft:function"), "id", new StringTag("fixture:later")))));
            byte[] data = NbtCodec.writeNamed(new NbtCodec.Named("", new CompoundTag(Map.of(
                    "DataVersion", new IntTag(MinecraftProtocol.DATA_VERSION),
                    "data", new CompoundTag(Map.of("events", new ListTag(10, List.of(entry))))))));
            Files.write(scheduled, data);
            try (var world = SavedWorldStart.openWithPlayerPoseContinuity(root)) {
                try { world.localClockStart(); throw new AssertionError("timed preview skipped saved functions"); }
                catch (IOException blocked) { equal("local clock preview does not run saved functions", blocked.getMessage()); }
            }
            var at = PreparedWorldEditTest.TARGET.chunk();
            var regions = root.resolve("dimensions/minecraft/overworld/region");
            try (var region = AnvilRegionFile.open(regions, at.regionX(), at.regionZ(), false)) {
                var document = ChunkNbtDocument.readFrom(region, at).orElseThrow();
                var fields = new LinkedHashMap<>(document.tag().children());
                fields.put("block_ticks", new ListTag(10, List.of(new CompoundTag(Map.of("i", new StringTag("minecraft:stone"))))));
                document.withTag(new CompoundTag(fields)).writeTo(region, AnvilCompression.DEFLATE, 87);
            }
            try (var world = SavedWorldStart.openWithPlayerPoseContinuity(root);
                 var lease = world.reservePlayer(LOCAL)) {
                var prepared = lease.prepare();
                try { prepared.requireLocalClockCohort(); throw new AssertionError("timed preview skipped saved block ticks"); }
                catch (IOException blocked) { equal("local clock preview does not run saved block_ticks", blocked.getMessage()); }
            }
            System.out.println("Prepared local world time: frozen and stepped owner snapshots, native age frames, unchanged clock files");
        } finally {
            try (var files = Files.walk(root)) {
                for (var path : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static final class Peer implements PreparedWorldPlay.LocalPeer {
        private static final byte[] EOF = new byte[0];
        private final ArrayBlockingQueue<byte[]> input = new ArrayBlockingQueue<>(8);
        final List<String> wire = new ArrayList<>();
        volatile boolean stopped;

        public void acknowledgePreparedSpawn() {}
        public void joined(PlayJoinBootstrap.Bootstrap bootstrap, List<byte[]> beforeChunks) throws IOException {
            var time = PlayLevelInfoPackets.readTime(beforeChunks.get(14));
            equal(12345L, time.gameTime());
            equal(2, time.clocks().size());
            var warp = bootstrap.position();
            input.add(PlayMovementPackets.write(new PlayMovementPackets.TeleportAccepted(warp.teleportId(),
                    warp.x(), warp.y(), warp.z(), warp.yaw(), warp.pitch())));
            input.add(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
        }
        public byte[] receive() throws IOException {
            try { var body = input.take(); return body == EOF ? null : body; }
            catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                throw new IOException("fixture input interrupted", stopped);
            }
        }
        public void send(byte[] body) throws IOException {
            var name = PacketRegistry.name(MinecraftProtocol.State.PLAY, PacketRegistry.Direction.CLIENTBOUND,
                    new PacketReader(body).varInt());
            if (name.equals("set_time")) {
                equal(List.of(), PlayLevelInfoPackets.readTime(body).clocks());
                wire.add("wire " + HexFormat.of().formatHex(body));
            }
        }
        public void stopReading() {
            if (stopped) return;
            stopped = true;
            input.add(EOF);
        }
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError("expected " + expected + " got " + actual);
    }
}
