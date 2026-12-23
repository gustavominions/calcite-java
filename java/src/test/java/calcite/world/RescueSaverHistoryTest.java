package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class RescueSaverHistoryTest {
    private static final String FIRST = "journal-1.bin", SECOND = "journal-2.bin";
    private static final ChunkPos AT = new ChunkPos(1,2), NEIGHBOR = new ChunkPos(0,2);
    private static final String KEY = "region/c.1.2.chunk";

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("rescue-saver-history-");
        try {
            Path journal = Files.createDirectory(root.resolve("rescue"));
            Path levelFixture = Files.createDirectory(root.resolve("metadata"));
            var level = new LevelData("History",0,new LevelData.Difficulty("normal",false,false),false,0,
                    new LevelData.Spawn("minecraft:overworld",new BlockPos(0,64,0),0,0),true,List.of("vanilla"),
                    false,List.of(),List.of(),Optional.empty(),Optional.empty(),LevelData.VANILLA_FEATURES);
            byte[][] states = new byte[4][];
            for (int i=0; i<states.length; i++) {
                LevelDatFile.saveCurrent(levelFixture,level.withTime(i*100L),1000+i);
                states[i] = Files.readAllBytes(levelFixture.resolve("level.dat"));
            }
            var chunk = terrain(AT,30);
            var first = journal.resolve(FIRST);
            var second = journal.resolve(SECOND);
            try (var log = RescueJournalFile.create(first,header(states[0]))) {
                log.append(10,List.of(new RescueJournalFrames.Record(1,10,"level.dat",states[1])));
            }
            try (var log = RescueJournalFile.create(second,header(states[2]))) {
                log.append(30,List.of(new RescueJournalFrames.Record(1,30,"level.dat",states[3]),
                        new RescueJournalFrames.Record(1,30,KEY,record(chunk))));
            }
            var logs = Map.of(FIRST,Files.readAllBytes(first),SECOND,Files.readAllBytes(second));
            var backup = world(root.resolve("backup"),states[0]);
            byte[] oldRegion = Files.readAllBytes(backup.resolve("region").resolve(AT.regionFilename()));
            try (var replay = StockRescueReplay.lockPrivateCopy(backup)) {
                try {
                    replay.apply("world",logs,41);
                    throw new AssertionError("old backup was overwritten");
                } catch (IOException expected) {
                    assert expected.getMessage().contains("current level.dat") : expected;
                }
            }
            assert Arrays.equals(states[0],Files.readAllBytes(backup.resolve("level.dat")));
            assert Arrays.equals(oldRegion,Files.readAllBytes(backup.resolve("region").resolve(AT.regionFilename())));
            for (int i=1; i<states.length; i++) {
                var current = world(root.resolve("live-"+i),states[i]);
                recover(current,logs,states[3],chunk);
            }
            // Entity threads keep independent evidence of the level they saw; native accepts that hash.
            var threadPath = journal.resolve("entities-overworld-1.bin");
            try (var log = RescueJournalFile.create(threadPath,header(states[0]))) {
                log.append(5,List.of(new RescueJournalFrames.Record(1,5,"entities/c.1.2.chunk",new byte[0])));
            }
            var withThread = new LinkedHashMap<>(logs);
            withThread.put(threadPath.getFileName().toString(),Files.readAllBytes(threadPath));
            recover(world(root.resolve("thread-level"),states[0]),withThread,states[3],chunk);
            assert Arrays.equals(logs.get(FIRST),Files.readAllBytes(first));
            assert Arrays.equals(logs.get(SECOND),Files.readAllBytes(second));
        } finally {
            try (var paths = Files.walk(root)) {
                for (var path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
        System.out.println("RescueSaverHistoryTest: obsolete backup refused, live levels and preceding save accepted, exact Anvil recovery");
    }

    private static RescueJournalFrames.Header header(byte[] level) {
        return new RescueJournalFrames.Header("world",MinecraftProtocol.DATA_VERSION,"00000000000000000000000000000012",
                SavedWorldWritePlan.digest(level),1);
    }

    private static byte[] terrain(ChunkPos at,long tick) throws Exception {
        var doc=ChunkNbtDocument.createFull(at,0);
        var fields = new LinkedHashMap<>(doc.tag().children());
        fields.put("LastUpdate",new LongTag(tick));
        return NbtCodec.writeNamed(new Named("",new CompoundTag(fields)));
    }

    private static byte[] record(byte[] bytes) throws Exception {
        byte[] packed=AnvilCompression.DEFLATE.compress(bytes);
        return ByteBuffer.allocate(packed.length+5).putInt(packed.length+1)
                .put((byte)AnvilCompression.DEFLATE.id()).put(packed).array();
    }

    private static Path world(Path world,byte[] level) throws Exception {
        Files.createDirectories(world);
        Files.write(world.resolve("level.dat"),level);
        Files.createFile(world.resolve("session.lock"));
        try (var region = AnvilRegionFile.open(world.resolve("region"),0,0,true)) {
            region.write(AT,terrain(AT,1),AnvilCompression.DEFLATE,11);
            region.write(NEIGHBOR,terrain(NEIGHBOR,2),AnvilCompression.DEFLATE,12);
        }
        return world;
    }

    private static void recover(Path world,Map<String,byte[]> logs,byte[] level,byte[] chunk) throws Exception {
        try (var replay = StockRescueReplay.lockPrivateCopy(world)) {
            assert replay.apply("world",logs,41).records() >= 1;
        }
        assert Arrays.equals(level,Files.readAllBytes(world.resolve("level.dat")));
        try (var record = AnvilRegionFile.openReadOnly(world.resolve("region"),0,0)) {
            assert Arrays.equals(chunk,record.read(AT).orElseThrow());
            assert Arrays.equals(terrain(NEIGHBOR,2),record.read(NEIGHBOR).orElseThrow());
            assert record.timestamp(NEIGHBOR)==12;
        }
        byte[] regionBefore=Files.readAllBytes(world.resolve("region").resolve(AT.regionFilename()));
        try (var replay=StockRescueReplay.lockPrivateCopy(world)) {
            assert replay.apply("world",logs,42).equals(new StockRescueReplay.Applied(0,0));
        }
        assert Arrays.equals(regionBefore,Files.readAllBytes(world.resolve("region").resolve(AT.regionFilename())));
    }
}
