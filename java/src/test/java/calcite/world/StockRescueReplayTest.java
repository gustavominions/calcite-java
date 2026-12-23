package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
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
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static calcite.wire.NbtCodec.*;

public final class StockRescueReplayTest {
    private static final String PLAYER = "players/data/0b4f7c5e-2c51-4d6e-9a43-3d2a5f1e6b70.dat";
    private static final String ROOT = "dimensions/minecraft/overworld/";
    private static final String SAVER = "journal-2.bin", THREAD = "entities-minecraft_overworld-1.bin";
    private static final ChunkPos A = new ChunkPos(-3, 40), C = new ChunkPos(33, 7), E = new ChunkPos(1, 1),
            F = new ChunkPos(2, 2), NEIGHBOR = new ChunkPos(34, 7), EMPTY_TERRAIN = new ChunkPos(0, 0);

    private static boolean linkChecksAvailable() throws IOException {
        return Files.getFileStore(Path.of(System.getProperty("java.io.tmpdir")))
                .supportsFileAttributeView("unix");
    }

    public static void main(String[] args) throws Exception {
        // Hard-link and symbolic-link refusal requires filesystem capabilities that are
        // unavailable to ordinary Windows users. The recovery checks still run there.
        boolean linkChecks = linkChecksAvailable();
        boolean regionParentsOnly = args.length == 1 && args[0].equals("--missing-region-parents");
        if (args.length != 0 && !regionParentsOnly) {
            child(args);
            return;
        }
        var fixture = fixtures();
        var journals = Map.of(SAVER, fixture.get(SAVER), THREAD, fixture.get(THREAD));
        Path sandbox = Files.createTempDirectory("stock-rescue-copy-");
        try {
            if (regionParentsOnly) {
                verifyMissingRegionParents(sandbox, fixture);
                System.out.println("Stock rescue creates missing region directories only in the private copy");
                System.out.println("ok");
                return;
            }
            Path world = seed(sandbox.resolve("world"), fixture);
            var before = snapshot(world);
            Path region = world.resolve(ROOT + "region");
            byte[] rawNeighbor = readRecord(region, NEIGHBOR);
            Path late = region.resolve(A.externalFilename());
            Files.createDirectory(late);
            try (var locked = StockRescueReplay.lockPrivateCopy(world)) {
                refuses("session.lock is already held", () -> StockRescueReplay.lockPrivateCopy(world).close());
                refuses("external Anvil path", () -> locked.apply("world", journals, 57));
                sameTree(before, snapshot(world), "later sidecar refused before files or regions change");
            }
            Files.delete(late);
            if (linkChecks) {
                var linked = sandbox.resolve("linked-private-test-region.mca");
                Files.createLink(linked, filename(region, A));
                try (var locked = StockRescueReplay.lockPrivateCopy(world)) {
                    refuses("shared files", () -> locked.apply("world", journals, 57));
                    sameTree(before, snapshot(world), "hard-linked region refused before writes");
                }
                Files.delete(linked);
            }
            try (var locked = StockRescueReplay.lockPrivateCopy(world)) {
                refuses("player UUID", () -> locked.apply("world", Map.of(SAVER, fixture.get("bad-player")), 57));
                sameTree(before, snapshot(world), "unrelated valid plan records cannot hide bad early player data");
                refuses("injected after first terrain record", () -> locked.apply("world", journals, 57, path -> {
                    if (path.equals(ROOT + "region/r.1.0.mca")) throw new IOException("injected after first terrain record");
                }));
                refuses("close and inspect", () -> locked.apply("world", journals, 57));
            }
            same(fixture.get("level"), Files.readAllBytes(world.resolve("level.dat")), "level after interruption");
            same(fixture.get("terrain-c"), readRecord(region, C), "first terrain record persisted");
            require(!Arrays.equals(fixture.get("terrain-a"), readRecord(region, A)), "last region still unchanged");
            try (var locked = StockRescueReplay.lockPrivateCopy(world)) {
                require(locked.apply("world", journals, 57).equals(new StockRescueReplay.Applied(0, 1)),
                        "reopen rereads actual level and replays only outstanding region");
            }
            verifyRecovered(world, fixture, before, rawNeighbor);
            var recovered = snapshot(world);
            try (var locked = StockRescueReplay.lockPrivateCopy(world)) {
                require(locked.apply("world", journals, 99).equals(new StockRescueReplay.Applied(0, 0)),
                        "already applied stock records not republished");
            }
            sameTree(recovered, snapshot(world), "second reopen keeps all files unchanged");
            same(before.get("journal-2.bin"), recovered.get("journal-2.bin"), "journal not retired or overwritten");
            same(before.get(THREAD), recovered.get(THREAD), "thread journal not retired or overwritten");
            Path fileCut = seed(sandbox.resolve("file-cut"), fixture);
            try (var locked = StockRescueReplay.lockPrivateCopy(fileCut)) {
                refuses("injected after player rename", () -> locked.apply("world", journals, 57, path -> {
                    if (path.equals(PLAYER)) throw new IOException("injected after player rename");
                }));
            }
            same(fixture.get("base"), Files.readAllBytes(fileCut.resolve("level.dat")), "base level remains after first rename");
            same(fixture.get("player"), Files.readAllBytes(fileCut.resolve(PLAYER)), "player rename committed before terrain");
            try (var locked = StockRescueReplay.lockPrivateCopy(fileCut)) {
                require(locked.apply("world", journals, 57).equals(new StockRescueReplay.Applied(1, 4)),
                        "same journal replays level, both region payloads and entity edits from base level");
            }
            same(fixture.get("terrain-a"), readRecord(fileCut.resolve(ROOT + "region"), A), "file-cut replay terrain");
            verifyColdRestart(sandbox.resolve("killed-after-player"), fixture, PLAYER, 1, 4);
            verifyColdRestart(sandbox.resolve("killed-after-level"), fixture, "level.dat", 0, 4);
            verifyColdRestart(sandbox.resolve("killed-after-terrain"), fixture, ROOT + "region/r.1.0.mca", 0, 1);
            // An independent update of a later local region must invalidate its old witness.
            Path changedWorld = seed(sandbox.resolve("later-region-changed"), fixture);
            Path changedRegion = changedWorld.resolve(ROOT + "region");
            byte[] replacement = NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                    "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),
                    "xPos",new IntTag(A.x()),"zPos",new IntTag(A.z()),"LastUpdate",new LongTag(2000)))));
            byte[][] observed = {null};
            try (var locked = StockRescueReplay.lockPrivateCopy(changedWorld)) {
                refuses("stock rescue slot changed after preflight", () -> locked.apply("world", journals, 57, path -> {
                    if (path.equals(ROOT + "region/r.1.0.mca")) {
                        write(changedRegion,A,replacement);
                        observed[0] = readRecord(changedRegion,A);
                    }
                }));
            }
            require(observed[0] != null,"earlier region's publication not observed");
            same(observed[0],readRecord(changedRegion,A),"changed later region preserved");
            same(fixture.get("terrain-c"),readRecord(changedRegion,C),"earlier region retained");
            verifyMissingFileParents(sandbox, fixture);
            verifyMissingRegionParents(sandbox, fixture);
            System.out.println("StockRescueReplayTest: locked offline replay, native framed bytes, "
                    + "neighbor preservation and restart after a killed JVM at three write boundaries");
        } finally {
            try (var files = Files.walk(sandbox)) {
                for (var file : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
            }
        }
    }

    private static void verifyMissingRegionParents(Path sandbox, Map<String,byte[]> fixture) throws IOException {
        Path source = Files.createDirectory(sandbox.resolve("missing-region-parents"));
        Path folder = Files.createDirectory(sandbox.resolve("region-parent-journals"));
        Files.createFile(source.resolve("session.lock"));
        Files.write(source.resolve("level.dat"), fixture.get("base"));

        byte[] sample = fixture.get(SAVER);
        byte[] header = Arrays.copyOf(sample,RescueJournalPlanTest.frameEnd(sample,15));
        String terrainKey = ROOT + "region/c." + A.x() + "." + A.z() + ".chunk";
        String clearKey = ROOT + "entities/c." + E.x() + "." + E.z() + ".chunk";
        byte[] terrain = RescueJournalPlanTest.withFrame(header,
                RescueJournalPlanTest.frame(terrainKey,fixture.get("terrain-a"),1,1,1));
        byte[] clear = RescueJournalPlanTest.withFrame(header,RescueJournalPlanTest.frame(clearKey,new byte[0],1,2,2));
        Files.write(folder.resolve(SAVER),terrain);
        Files.write(folder.resolve("journal-3.bin"),clear);

        Path emptyAncestor = source.resolve("dimensions");
        var preview = OfflineWorldRecovery.preview(source,folder,"world");
        require(preview.batches()==2 && preview.files()==0 && preview.records()==1 && preview.newRegions()==2,
                "record and clear-only region appear in a read-only preview");
        require(Files.notExists(emptyAncestor),"preview created a source directory");
        if (linkChecksAvailable()) {
            var linked = Files.createDirectory(sandbox.resolve("linked-region-ancestor"));
            Files.createSymbolicLink(emptyAncestor,linked);
            refuses("real directory",() -> OfflineWorldRecovery.preview(source,folder,"world"));
            Files.delete(emptyAncestor);
        }

        Path copy = sandbox.resolve("copy-with-new-region-parents");
        var applied = OfflineWorldRecovery.recover(source,folder,copy,"world",57);
        require(applied.equals(new StockRescueReplay.Applied(0,1)),"copied the terrain record without counting a clear of an absent slot");
        var recoveredRegion = copy.resolve(ROOT + "region");
        var recoveredEntities = copy.resolve(ROOT + "entities");
        same(fixture.get("terrain-a"),readRecord(recoveredRegion,A),"native framed terrain bytes");
        require(Files.size(filename(recoveredEntities,E))==0 && readRecord(recoveredEntities,E)==null,
                "clear-only folder creates a zero-byte MCA with no slot");
        require(Files.notExists(emptyAncestor),"replay created a source directory");
        same(fixture.get("base"),Files.readAllBytes(source.resolve("level.dat")),"source world unchanged");
        same(terrain,Files.readAllBytes(folder.resolve(SAVER)),"terrain journal unchanged");
        same(clear,Files.readAllBytes(folder.resolve("journal-3.bin")),"clear journal unchanged");

        var journals = Map.of(SAVER,terrain,"journal-3.bin",clear);
        try (var owner = StockRescueReplay.lockPrivateCopy(copy)) {
            require(owner.apply("world",journals,99).equals(new StockRescueReplay.Applied(0,0)), "reopen is idempotent");
            Path excluded = Files.createFile(recoveredRegion.resolve(A.externalFilename()));
            refuses("external Anvil path",() -> owner.apply("world",journals,99));
            require(Files.exists(excluded),"preflight touched an excluded sidecar");
        }
        try (var file = AnvilRegionFile.openReadOnly(recoveredRegion,A.regionX(),A.regionZ())) {
            require(file.timestamp(A)==57,"reopen did not republish the terrain");
        }
    }

    private static void verifyMissingFileParents(Path sandbox, Map<String,byte[]> fixture) throws IOException {
        Path source = Files.createDirectory(sandbox.resolve("missing-file-parents"));
        Path journalFolder = Files.createDirectory(sandbox.resolve("file-parent-journals"));
        Files.createFile(source.resolve("session.lock"));
        Files.write(source.resolve("level.dat"), fixture.get("base"));
        String stats = "players/stats/0b4f7c5e-2c51-4d6e-9a43-3d2a5f1e6b70.json";
        String saved = ROOT + "data/minecraft/world_border.dat";
        byte[] json = """
                {"stats":{},"DataVersion":%d}
                """.formatted(MinecraftProtocol.DATA_VERSION).getBytes(StandardCharsets.UTF_8);
        byte[] nbt = AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",new CompoundTag(Map.of()))))));
        byte[] sample = fixture.get(SAVER);
        byte[] header = Arrays.copyOf(sample,RescueJournalPlanTest.frameEnd(sample,15));
        var journal = RescueJournalPlanTest.withFrame(header,RescueJournalPlanTest.frame(stats,json,1,1,1));
        var second = RescueJournalPlanTest.withFrame(header,RescueJournalPlanTest.frame(saved,nbt,1,2,2));
        Files.write(journalFolder.resolve(SAVER), journal);
        Files.write(journalFolder.resolve("journal-3.bin"), second);

        // An existing linked ancestor is still refused before any output.
        Path blocked = source.resolve("dimensions");
        if (linkChecksAvailable()) {
            Path linkTarget = Files.createDirectory(sandbox.resolve("unrelated"));
            Files.createSymbolicLink(blocked, linkTarget);
            refuses("real directory", () -> OfflineWorldRecovery.preview(source,journalFolder,"world"));
            Files.delete(blocked);
        }
        var preview = OfflineWorldRecovery.preview(source,journalFolder,"world");
        require(preview.batches()==2 && preview.files()==2 && preview.records()==0 && preview.newRegions()==0, "missing file parents can be previewed");
        var before = snapshot(source);
        require(Files.notExists(source.resolve("players")) && Files.notExists(blocked), "preview created a source directory");

        Path copy = sandbox.resolve("copy-with-new-file-parents");
        var applied = OfflineWorldRecovery.recover(source,journalFolder,copy,"world",1);
        require(applied.equals(new StockRescueReplay.Applied(2,0)), "both files recovered in the new copy");
        same(json, Files.readAllBytes(copy.resolve(stats)), "restored statistics byte-for-byte");
        same(nbt, Files.readAllBytes(copy.resolve(saved)), "restored saved data byte-for-byte");
        sameTree(before, snapshot(source), "replay leaves source alone");
        require(Files.notExists(source.resolve("players")) && Files.notExists(blocked), "replay created a source directory");
        same(journal, Files.readAllBytes(journalFolder.resolve(SAVER)), "replay retains the source journal");
        same(second, Files.readAllBytes(journalFolder.resolve("journal-3.bin")), "replay retains the second journal");
        try (var owner = StockRescueReplay.lockPrivateCopy(copy)) {
            require(owner.apply("world",Map.of(SAVER,journal,"journal-3.bin",second),99).equals(new StockRescueReplay.Applied(0,0)),
                    "copy reopen does not rewrite restored files");
        }
    }

    private static void verifyColdRestart(Path run, Map<String, byte[]> fixture, String cutoff,
                                          int filesLeft, int recordsLeft) throws Exception {
        Path world = seed(run.resolve("world"), fixture);
        var before = snapshot(world);
        Path region = world.resolve(ROOT + "region");
        byte[] rawNeighbor = readRecord(region, NEIGHBOR);
        Path ready = run.resolve("ready");
        Path cutLog = run.resolve("cut.log");
        var cut = startChild(cutLog, "--pause-after-write", world.toString(), cutoff, ready.toString());
        try {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            while (!Files.exists(ready) && cut.isAlive() && System.nanoTime() - deadline < 0) {
                Thread.sleep(10);
            }
            require(Files.exists(ready) && cut.isAlive(),
                    "replay did not reach " + cutoff + ": " + Files.readString(cutLog));
            refuses("session.lock is already held", () -> StockRescueReplay.lockPrivateCopy(world).close());
            cut.destroyForcibly();
            require(cut.waitFor(10, TimeUnit.SECONDS) && cut.exitValue() != 0,
                    "cut worker did not terminate abnormally at " + cutoff);
        } finally {
            reap(cut);
        }

        // The child is gone before inspecting its partial output or starting the replay.
        var partial = snapshot(world);
        var expected = new TreeMap<>(before);
        expected.put(PLAYER, fixture.get("player"));
        if (!cutoff.equals(PLAYER)) expected.put("level.dat", fixture.get("level"));
        if (cutoff.equals(ROOT + "region/r.1.0.mca")) {
            same(fixture.get("terrain-c"), readRecord(region, C), "cut worker wrote the first terrain record");
            same(fixture.get("entity-e"), readRecord(world.resolve(ROOT + "entities"), E), "cut worker wrote the entity");
            require(readRecord(world.resolve(ROOT + "entities"), F) == null, "cut worker cleared the entity");
            expected.put(ROOT + "region/r.1.0.mca", partial.get(ROOT + "region/r.1.0.mca"));
            expected.put(ROOT + "entities/r.0.0.mca", partial.get(ROOT + "entities/r.0.0.mca"));
        }
        sameTree(expected, partial, "partial state at " + cutoff);

        replayInChild(run.resolve("replay.log"), world, 57, filesLeft, recordsLeft);
        verifyRecovered(world, fixture, before, rawNeighbor);
        var recovered = snapshot(world);
        require(recovered.keySet().equals(before.keySet()), "replay kept the original file set");
        same(before.get(SAVER), recovered.get(SAVER), "saver journal retained across process restart");
        same(before.get(THREAD), recovered.get(THREAD), "thread journal retained across process restart");
        replayInChild(run.resolve("repeat.log"), world, 99, 0, 0);
        sameTree(recovered, snapshot(world), "repeat process did not republish completed records");
    }

    private static void replayInChild(Path log, Path world, int timestamp, int files, int records) throws Exception {
        var replay = startChild(log, "--replay", world.toString(), Integer.toString(timestamp));
        try {
            require(replay.waitFor(20, TimeUnit.SECONDS), "replay worker timed out");
            String output = Files.readString(log);
            require(replay.exitValue() == 0, "replay worker failed: " + output);
            require(output.strip().equals("applied " + files + " files and " + records + " records"),
                    "unexpected replay worker result: " + output);
        } finally {
            reap(replay);
        }
    }

    private static Process startChild(Path log, String... args) throws IOException {
        var java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        var command = new ArrayList<>(List.of(java, "-ea", "-Xmx128m", "-cp",
                System.getProperty("java.class.path"), StockRescueReplayTest.class.getName()));
        command.addAll(Arrays.asList(args));
        return new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile()).start();
    }

    private static void reap(Process child) throws InterruptedException {
        if (child.isAlive()) {
            child.destroyForcibly();
            require(child.waitFor(10, TimeUnit.SECONDS), "replay worker did not exit");
        }
    }

    private static void child(String[] args) throws Exception {
        if (!(args.length == 4 && args[0].equals("--pause-after-write"))
                && !(args.length == 3 && args[0].equals("--replay"))) {
            throw new IllegalArgumentException("unknown replay fixture arguments");
        }
        Path world = Path.of(args[1]);
        try (var locked = StockRescueReplay.lockPrivateCopy(world)) {
            var journals = Map.of(SAVER, Files.readAllBytes(world.resolve(SAVER)),
                    THREAD, Files.readAllBytes(world.resolve(THREAD)));
            if (args[0].equals("--replay")) {
                var applied = locked.apply("world", journals, Integer.parseInt(args[2]));
                System.out.println("applied " + applied.files() + " files and " + applied.records() + " records");
                return;
            }
            locked.apply("world", journals, 57, key -> {
                if (!key.equals(args[2])) return;
                Files.createFile(Path.of(args[3]));
                try {
                    new CountDownLatch(1).await(60, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IOException("cut worker was interrupted without termination", interrupted);
                }
                throw new IOException("parent did not terminate cut worker");
            });
            throw new AssertionError("cutoff was never reached: " + args[2]);
        }
    }

    private static void verifyRecovered(Path world, Map<String, byte[]> fixture, Map<String, byte[]> before,
                                        byte[] rawNeighbor) throws IOException {
        Path region = world.resolve(ROOT + "region");
        same(fixture.get("player"), Files.readAllBytes(world.resolve(PLAYER)), "exact native player gzip");
        same(fixture.get("level"), Files.readAllBytes(world.resolve("level.dat")), "exact native level gzip");
        same(fixture.get("terrain-a"), readRecord(region, A), "exact native compressed terrain A");
        same(fixture.get("terrain-c"), readRecord(region, C), "exact native compressed terrain C");
        same(fixture.get("entity-e"), readRecord(world.resolve(ROOT + "entities"), E), "exact entity tie winner");
        require(readRecord(world.resolve(ROOT + "entities"), F) == null, "entity deletion");
        same(before.get(PLAYER + "_old"), Files.readAllBytes(world.resolve(PLAYER + "_old")),
                "native primary replay does not rotate player backup");
        same(before.get("players/previous.dat"), Files.readAllBytes(world.resolve("players/previous.dat")),
                "unrelated player file");
        same(before.get(ROOT + "region/r.0.0.mca"), Files.readAllBytes(filename(region, EMPTY_TERRAIN)),
                "entire empty-terrain region left untouched");
        same(rawNeighbor, readRecord(region, NEIGHBOR), "same-region neighbor encoded bytes");
        try (var file = AnvilRegionFile.openReadOnly(region, NEIGHBOR.regionX(), NEIGHBOR.regionZ())) {
            same(terrain(NEIGHBOR), file.read(NEIGHBOR).orElseThrow(), "same-region neighbor contents");
            require(file.timestamp(NEIGHBOR) == 21 && file.timestamp(C) == 57, "same-region neighbor timestamp");
        }
    }

    private static Map<String, byte[]> fixtures() throws IOException {
        var result = new LinkedHashMap<String, byte[]>();
        try (var in = StockRescueReplayTest.class.getResourceAsStream("rescue-plan-5141.txt")) {
            for (var row : new String(in.readAllBytes(), StandardCharsets.US_ASCII).lines().toList()) {
                int split = row.indexOf('=');
                result.put(row.substring(0, split), HexFormat.of().parseHex(row.substring(split + 1)));
            }
        }
        return result;
    }

    private static Path seed(Path world, Map<String, byte[]> fixture) throws IOException {
        Files.createDirectories(world.resolve("players/data"));
        Files.createFile(world.resolve("session.lock"));
        Files.write(world.resolve("level.dat"), fixture.get("base"));
        Files.write(world.resolve(SAVER), fixture.get(SAVER));
        Files.write(world.resolve(THREAD), fixture.get(THREAD));
        var first = RescueJournalFrames.read(fixture.get(SAVER)).batches().getFirst().records().getFirst();
        require(first.key().equals(PLAYER), "pinned pre-replay player");
        Files.write(world.resolve(PLAYER), first.payload());
        Files.write(world.resolve(PLAYER + "_old"), first.payload());
        Files.write(world.resolve("players/previous.dat"), fixture.get("player"));
        var region = world.resolve(ROOT + "region");
        for (var position : new ChunkPos[] {A, C, NEIGHBOR, EMPTY_TERRAIN}) write(region, position, terrain(position));
        for (var position : new ChunkPos[] {E, F}) write(world.resolve(ROOT + "entities"), position,
                NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                        "Position", new IntArrayTag(new int[] {position.x(), position.z()}),
                        "DataVersion", new IntTag(MinecraftProtocol.DATA_VERSION))))));
        return world;
    }

    private static byte[] terrain(ChunkPos p) throws IOException {
        return NbtCodec.writeNamed(new Named("", new CompoundTag(Map.of("DataVersion", new IntTag(MinecraftProtocol.DATA_VERSION),
                "xPos", new IntTag(p.x()), "zPos", new IntTag(p.z()), "LastUpdate", new LongTag(1000)))));
    }

    private static Path filename(Path dir, ChunkPos p) {
        return dir.resolve("r." + p.regionX() + "." + p.regionZ() + ".mca");
    }

    private static void write(Path dir, ChunkPos p, byte[] bytes) throws IOException {
        try (var file = AnvilRegionFile.open(dir, p.regionX(), p.regionZ(), true)) {
            file.write(p, bytes, AnvilCompression.STORED, 21);
        }
    }

    private static byte[] readRecord(Path dir, ChunkPos p) throws IOException {
        try (var file = AnvilRegionFile.openReadOnly(dir, p.regionX(), p.regionZ())) {
            return file.readInlineRecord(p).orElse(null);
        }
    }

    private static Map<String, byte[]> snapshot(Path world) throws IOException {
        var result = new TreeMap<String, byte[]>();
        try (var files = Files.walk(world)) {
            for (var file : files.filter(Files::isRegularFile).toList()) {
                String key = world.relativize(file).toString().replace('\\','/');
                // Windows denies reads of the exclusively locked session file. The
                // fixture creates it empty and only its presence matters here.
                result.put(key, key.equals("session.lock") ? new byte[0] : Files.readAllBytes(file));
            }
        }
        return result;
    }

    private static void sameTree(Map<String, byte[]> expected, Map<String, byte[]> actual, String message) {
        require(expected.keySet().equals(actual.keySet()), message + " file set");
        expected.forEach((key, bytes) -> same(bytes, actual.get(key), message + " at " + key));
    }
    private static void same(byte[] expected, byte[] actual, String message) {
        require(Arrays.equals(expected, actual), message);
    }
    private static void require(boolean yes, String message) {
        if (!yes) throw new AssertionError(message);
    }
    @FunctionalInterface private interface Attempt { void call() throws IOException; }
    private static void refuses(String pattern, Attempt action) throws IOException {
        try { action.call(); }
        catch (IOException refused) {
            require(refused.getMessage().contains(pattern), "unexpected refusal " + refused);
            return;
        }
        throw new AssertionError("did not refuse " + pattern);
    }
}
