package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.runtime.PlayerPlacement;
import calcite.wire.ConfigurationPackets;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.LoginPackets;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPInputStream;

public final class VoidWorldRestartTest {
    private static final String OVERWORLD = "minecraft:overworld";
    private static final Path SETTINGS = Path.of("data/minecraft/world_gen_settings.dat");
    private static final BlockPos SPAWN = new BlockPos(8, -60, 8);
    private static final String LEVEL_SHA = "b723e1ac71dca8cf2cd337ae1d4081e4c204ef117394fba5ffeeedf061c6b8ff";

    public static void main(String[] args) throws Exception {
        if (args.length == 2 && args[0].equals("--reopen")) {
            reopen(Path.of(args[1]));
            return;
        }
        String facts = System.getenv("CALCITE_TEST_FEATURE_FACTS");
        String surface = System.getenv("CALCITE_TEST_SURFACE_ASSETS");
        if (facts == null || surface == null) {
            StandaloneSkip.missing("CALCITE_TEST_FEATURE_FACTS, CALCITE_TEST_SURFACE_ASSETS");
            return;
        }
        var root = Files.createTempDirectory("calcite-void-world");
        try {
            var world = Files.createDirectory(root.resolve("world"));
            var materials = SurfaceAssets.open(Path.of(surface));
            var generator = VoidChunkGeneration.open(Path.of(facts), materials, 548373029);
            metadata(world, generator, "cd6e25368efd8e9d4d5879e5c2c3c17222f934041c318955dd59007fe203fe95");
            metadata(Files.createDirectory(root.resolve("second-seed")),
                    VoidChunkGeneration.open(Path.of(facts), materials, -9),
                    "ba31615194c522dec9b881bebd97bed7fd391c13d2037be4211dacb7a012d649");
            generate(world, root.resolve("parked"), generator);
            var before = files(world);
            String first = otherJvm(world);
            String restarted = otherJvm(world);
            assert first.equals(restarted) : "placement or packet changed after restart";
            assert before.equals(files(world)) : "opening a saved world changed its metadata or terrain";
            assert !Files.exists(world.resolve("players")) : "read-only admission created player files";
            System.out.println("Void world restart: native metadata and 81 generated chunks opened through SavedWorldStart in two JVMs");
        } finally {
            try (var paths = Files.walk(root)) {
                for (var path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static void metadata(Path world, VoidChunkGeneration generator, String expected) throws Exception {
        generator.writeNewWorldSettings(world);
        assert digest(unzip(world.resolve(SETTINGS))).equals(expected);
        try {
            generator.writeNewWorldSettings(world);
            throw new AssertionError("rewrote generator settings");
        } catch (java.nio.file.FileAlreadyExistsException rejected) {}
        assert digest(unzip(world.resolve(SETTINGS))).equals(expected);
        var level = new LevelData("Void restart", 0, new LevelData.Difficulty("normal", false, false), false, 0,
                new LevelData.Spawn(OVERWORLD, SPAWN, 0, 0), true, List.of(), false, List.of(), List.of(),
                Optional.empty(), Optional.of(new LevelData.DataPacks(List.of("vanilla"), List.of())), LevelData.VANILLA_FEATURES);
        LevelDatFile.saveCurrent(world, level, 123456789);
        assert digest(unzip(world.resolve("level.dat"))).equals(LEVEL_SHA);
        try {
            generator.writeNewWorldSettings(world);
            throw new AssertionError("wrote generator settings to an initialized world");
        } catch (IOException rejected) {
            assert rejected.getMessage().equals("world already has level metadata");
        }
    }

    private static void generate(Path world, Path parked, VoidChunkGeneration generator) throws IOException {
        Path regions = world.resolve("dimensions/minecraft/overworld/region");
        // The default 10-block spawn search crosses chunks -1 and 1; admission needs 3 more on each side.
        int full = PlayerPlacement.SPAWN_RADIUS + 1;
        int part = full + 1;
        for (int x = -part; x <= part; x++) for (int z = -part; z <= part; z++) {
            var pos = new ChunkPos(x, z);
            try (var anvil = AnvilRegionFile.open(parked, pos.regionX(), pos.regionZ(), true)) {
                generator.saveNew(pos, anvil, 0);
            }
        }
        for (int x = -full; x <= full; x++) for (int z = -full; z <= full; z++) {
            var pos = new ChunkPos(x, z);
            try (var anvil = AnvilRegionFile.open(regions, pos.regionX(), pos.regionZ(), true)) {
                generator.finishParked(pos, parked, anvil, 0);
            }
        }
    }

    private static void reopen(Path world) throws Exception {
        var verified = new Result(new LoginPackets.Profile(new UUID(102, 405), "VoidRestart", List.of()),
                new ConfigurationPackets.ClientInformation("en_us", (byte)8, ConfigurationPackets.ChatVisibility.FULL,
                        true, 127, ConfigurationPackets.MainHand.RIGHT, false, true,
                        ConfigurationPackets.ParticleStatus.ALL), Optional.empty(), true);
        try (var save = SavedWorldStart.open(world)) {
            var realm = save.realms().getFirst();
            assert realm.name().equals(OVERWORLD) && realm.flat() && realm.seaLevel() == -63;
            assert save.worldSpawn().pos().pos().equals(SPAWN);
            var prepared = save.prepare(verified);
            var placement = prepared.begin(verified, () -> 42);
            assert placement.tick() == PlayerPlacement.State.READY;
            var join = placement.commit(() -> 17);
            assert join.dimension().equals(OVERWORLD) && join.position().y() == -60;
            assert Math.abs(join.position().x() - 8) <= 11 && Math.abs(join.position().z() - 8) <= 11;
            var cohort = prepared.distanceCohort(join);
            assert cohort.size() == 81;
            var packet = ChunkPacket.decode(prepared.packet(join.chunk()).orElseThrow().encode());
            assert packet.position().equals(join.chunk());
            assert !packet.light().sky().isEmpty();
            System.out.println(join.position() + " " + digest(packet.encode()));
        }
    }

    private static String otherJvm(Path world) throws Exception {
        String executable = System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java";
        var java = Path.of(System.getProperty("java.home"), "bin", executable).toString();
        var child = new ProcessBuilder(java, "-ea", "-XX:ActiveProcessorCount=2", "-Xmx640m", "-XX:-UsePerfData",
                "-cp", System.getProperty("java.class.path"), VoidWorldRestartTest.class.getName(), "--reopen", world.toString())
                .redirectErrorStream(true).start();
        if (!child.waitFor(40, TimeUnit.SECONDS)) {
            child.destroyForcibly();
            throw new AssertionError("saved world restart timed out");
        }
        String output = new String(child.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (child.exitValue() != 0) throw new AssertionError(output);
        return output;
    }

    private static byte[] unzip(Path file) throws IOException {
        try (var in = new GZIPInputStream(Files.newInputStream(file))) { return in.readAllBytes(); }
    }

    private static String digest(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private static Map<Path,String> files(Path world) throws Exception {
        var map = new LinkedHashMap<Path,String>();
        try (var all = Files.walk(world)) {
            for (var path : all.filter(Files::isRegularFile).toList()) {
                if (!path.equals(world.resolve("session.lock"))) map.put(path, digest(Files.readAllBytes(path)));
            }
        }
        return map;
    }
}
