package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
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
                try (var initial = SavedWorldStart.open(world)) {
                    // Let the actual owner initialize its lock marker before taking hashes.
                }
                var before = files(world);
                try (var held = SavedWorldStart.open(world)) {
                    // Reopening the lock file in this JVM could release its POSIX lease.
                    expect(check(jar, scratch, world, registry), 1, "session.lock is already held");
                }
                require(before.equals(files(world)), "refused preflight changed the leased save");
                expect(check(jar, scratch, world, registry), 0, "49 FULL/lit spawn columns");
                require(before.equals(files(world)), "successful preflight changed existing files");

                stockChest(world, "minecraft:chest");
                before = files(world);
                expect(check(jar, scratch, world, registry), 0, "49 FULL/lit spawn columns");
                require(before.equals(files(world)), "preflight changed the stock chest");

                stockChest(world, "fixture:unknown");
                before = files(world);
                expect(check(jar, scratch, world, registry), 1, "unsupported saved block entity");
                require(before.equals(files(world)), "preflight changed an unsupported block entity");

                stockChest(world, "minecraft:chest");
                var spawn = LevelDatFile.readCurrent(world).spawn().pos();
                var at = new ChunkPos(spawn.x() >> 4, spawn.z() >> 4);
                var entities = Files.createDirectories(world.resolve("dimensions/minecraft/overworld/entities"));
                try (var file = AnvilRegionFile.open(entities, at.regionX(), at.regionZ(), true)) {
                    var mob = new CompoundTag(Map.of("id", new StringTag("minecraft:pig")));
                    var sidecar = EntityChunkData.writeCurrent(at, List.of(mob));
                    file.write(at, NbtCodec.writeNamed(new Named("", sidecar)), AnvilCompression.DEFLATE, 80);
                }
                before = files(world);
                expect(check(jar, scratch, world, registry), 1, "unloaded or invalid entities");
                require(before.equals(files(world)), "preflight changed an entity sidecar");
                Files.delete(entities.resolve("r."+at.regionX()+"."+at.regionZ()+".mca"));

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
                                         : "stock chest, unsupported block/entity data, held/missing lock, incomplete terrain and unsupported metadata without writes")
                    + (jar == null ? "" : " via java -jar"));
        } finally {
            try (var paths = Files.walk(scratch)) {
                for (var p : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
    }

    private static void stockChest(Path world, String id) throws Exception {
        var pos=LevelDatFile.readCurrent(world).spawn().pos();
        var at=new ChunkPos(pos.x()>>4,pos.z()>>4);
        var region=world.resolve("dimensions/minecraft/overworld/region");
        try(var file=AnvilRegionFile.open(region,at.regionX(),at.regionZ(),false)) {
            var original=ChunkNbtDocument.read(file.read(at).orElseThrow());
            int y=pos.y()+1;
            var states=VanillaWorldRegistries.v26_4_1().blockStates();
            var row=original.section(y>>4).orElseGet(()->ChunkSectionNbt.create(y>>4));
            var palette=row.palette(RuntimePalette.Kind.BLOCK_STATES,states)
                    .orElseGet(()->new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,states.size(),0));
            palette.set(pos.x()&15,y&15,pos.z()&15,states.decode(new StringTag("minecraft:chest")));
            var updated=original.withSection(row.withPalette(RuntimePalette.Kind.BLOCK_STATES,states,palette));
            var tags=new LinkedHashMap<>(updated.tag().children());
            tags.put("block_entities",new ListTag(10,List.of(new CompoundTag(Map.of(
                    "id",new StringTag(id),"x",new IntTag(pos.x()),"y",new IntTag(y),"z",new IntTag(pos.z()),
                    "LootTable",new StringTag("minecraft:chests/spawn_bonus_chest"))))));
            updated.withTag(new CompoundTag(tags)).writeTo(file,AnvilCompression.DEFLATE,78);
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
