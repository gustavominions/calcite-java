package calcite.world;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;

public final class PreparedWorldPreflightTest {
    private record Outcome(int code, String output) {}

    public static void main(String[] args) throws Exception {
        Path jar = args.length == 0 ? null : Path.of(args[0]).toAbsolutePath();
        Path scratch = Files.createTempDirectory("calcite-world-preflight");
        try {
            Path world = Files.createDirectory(scratch.resolve("world"));
            SavedWorldStartTest.setUp(world);
            Path badRegistry = Files.write(scratch.resolve("bad-registry.bin"), new byte[]{1, 2, 3});
            var original = files(world);
            expect(run(jar, scratch, "--check-world", world.toString()), 2, "--registry-snapshot FILE");
            expect(run(jar, scratch, "--check-world", world.toString(), "--registry-snapshot", badRegistry.toString(),
                    "--port", "0"), 2, "--registry-snapshot FILE");
            expect(check(jar, scratch, world, badRegistry), 1, "snapshot SHA-256 differs");
            expect(run(jar, scratch, "--help"), 0, "status/ping only; login closed");
            require(original.equals(files(world)), "invalid invocations changed the save");

            String configured = System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
            if (configured != null) {
                Path registry = Path.of(configured).toAbsolutePath();
                expect(check(jar, scratch, world, registry), 1, "requires an existing session.lock");
                require(original.equals(files(world)), "preflight created a lock file");

                Files.createFile(world.resolve("session.lock"));
                var before = files(world);
                try (var held = SavedWorldStart.open(world)) {
                    expect(check(jar, scratch, world, registry), 1, "session.lock is already held");
                }
                expect(check(jar, scratch, world, registry), 0, "49 FULL/lit spawn columns");
                require(before.equals(files(world)), "successful preflight changed existing files");

                Files.delete(world.resolve("dimensions/minecraft/overworld/region/r.0.0.mca"));
                before = files(world);
                expect(check(jar, scratch, world, registry), 1, "missing required FULL Anvil chunk");
                require(before.equals(files(world)), "incomplete preflight changed the save");

                var data = LevelDatFile.readCurrent(world);
                LevelDatFile.saveCurrent(world, new LevelData(data.name(), data.gameType(), data.difficulty(),
                        data.allowCommands(), data.time(), data.spawn(), false, data.brands(), data.modded(),
                        data.removedFeatures(), data.versionHistory(), data.player(), data.packs(), data.features()), 26041);
                before = files(world);
                expect(check(jar, scratch, world, registry), 1, "world is not initialized");
                require(before.equals(files(world)), "unsupported preflight changed the save");
            }
            require(!Files.exists(scratch.resolve("calcite-data")), "preflight initialized the status service");
            System.out.println("Prepared-world preflight: "
                    + (configured == null ? "argument and registry refusal (positive fixture needs the pinned export)"
                                         : "valid, held/missing lock, incomplete terrain and unsupported metadata with no writes")
                    + (jar == null ? "" : " via java -jar"));
        } finally {
            try (var paths = Files.walk(scratch)) {
                for (var p : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
    }

    private static Outcome check(Path jar, Path cwd, Path world, Path registry) throws Exception {
        return run(jar, cwd, "--check-world", world.toString(), "--registry-snapshot", registry.toString());
    }

    private static Outcome run(Path jar, Path cwd, String... args) throws Exception {
        var command = new ArrayList<String>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        if (jar != null) command.addAll(List.of("-jar", jar.toString()));
        else {
            var main = Path.of(calcite.ServerMain.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            command.addAll(List.of("-cp", main.toString(), "calcite.ServerMain"));
        }
        command.addAll(List.of(args));
        var process = new ProcessBuilder(command).directory(cwd.toFile()).redirectErrorStream(true).start();
        if (!process.waitFor(15, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("preflight process did not exit");
        }
        try (var out = process.getInputStream()) {
            return new Outcome(process.exitValue(), new String(out.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private static Map<String,String> files(Path root) throws Exception {
        var before = new TreeMap<String,String>();
        var digest = MessageDigest.getInstance("SHA-256");
        try (var tree = Files.walk(root)) {
            for (var file : tree.toList()) before.put(root.relativize(file).toString(),
                    Files.isDirectory(file) ? "directory" : HexFormat.of().formatHex(digest.digest(Files.readAllBytes(file))));
        }
        return before;
    }

    private static void expect(Outcome outcome, int code, String text) {
        require(outcome.code() == code && outcome.output().contains(text), "unexpected preflight output: " + outcome);
        require(!outcome.output().contains("Listening on "), "preflight started a listener");
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
