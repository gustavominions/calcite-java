package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayJoinPackets.Difficulty;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

public final class StockLevelHistorySaveTest {
    private static final int CURRENT = MinecraftProtocol.DATA_VERSION;
    private static final String OVERWORLD = "minecraft:overworld";
    private static final StringTag EXTRA = new StringTag("untouched");

    public static void main(String[] args) throws Exception {
        var world = Files.createTempDirectory("calcite-stock-level-history");
        try {
            var level = world.resolve("level.dat");
            var fields = new LinkedHashMap<>(LevelData.parse(new CompoundTag(Map.of("LevelName",new StringTag("fixture"))))
                    .write(100).children());
            fields.put("version_history",new IntArrayTag(new int[]{3839, 4802}));
            fields.put("Version",new CompoundTag(Map.of("Name",new StringTag("26.3"),"Id",new IntTag(5120),
                    "Snapshot",new ByteTag((byte)1),"Series",new StringTag("main"),"fixture_version_extra",EXTRA)));
            fields.put("fixture_extra",EXTRA);
            fields.put("difficulty_settings",new CompoundTag(Map.of("difficulty",new StringTag("easy"),
                    "hardcore",new ByteTag((byte)1),"fixture_difficulty_extra",EXTRA)));
            gzip(level,new CompoundTag(Map.of("Data",new CompoundTag(fields),"unknown_root",EXTRA)));
            var baseline = Files.readAllBytes(level);
            var meta = Files.createDirectories(world.resolve("data/minecraft"));
            var dimension = new CompoundTag(Map.of("type",new StringTag(OVERWORLD),
                    "generator",new CompoundTag(Map.of("type",new StringTag("minecraft:flat")))));
            gzip(meta.resolve("world_gen_settings.dat"),new CompoundTag(Map.of("DataVersion",new IntTag(CURRENT),
                    "data",new CompoundTag(Map.of("seed",new LongTag(17),
                            "dimensions",new CompoundTag(Map.of(OVERWORLD,dimension)))))));
            try (var start = SavedWorldStart.open(world)) {
                equal(List.of(3839,4802),start.metadata().versionHistory());
                equal(new LevelData.Difficulty("normal",false,false),start.metadata().difficulty());
                var save = start.prepareStockClockSave();
                var bank = save.start().clocks();
                save.checkpoint(10,bank,200,Difficulty.HARD);
                var checkpointData = LevelDatFile.readCurrent(world);
                equal(List.of(3839,4802,CURRENT),checkpointData.versionHistory());
                equal(new LevelData.Difficulty("hard",false,false),checkpointData.difficulty());
                if (!Arrays.equals(baseline,Files.readAllBytes(world.resolve("level.dat_old"))))
                    throw new AssertionError("first checkpoint did not retain the exact previous file");
                var checkpoint = Files.readAllBytes(level);
                save.flush(12,bank,300);
                if (!Arrays.equals(checkpoint,Files.readAllBytes(world.resolve("level.dat_old"))))
                    throw new AssertionError("close did not retain its checkpoint as the exact previous file");
            }
            try (var opened = SavedWorldStart.open(world)) {
                equal(List.of(3839,4802,CURRENT),opened.metadata().versionHistory());
                equal(12L,opened.metadata().time());
                equal(new LevelData.Difficulty("hard",false,false),opened.metadata().difficulty());
                var stored = WorldTimeFiles.document(WorldTimeFiles.Image.capture(level));
                equal("fixture",stored.name());
                var root = ((CompoundTag)stored.tag()).children();
                equal(EXTRA,root.get("unknown_root"));
                var data = ((CompoundTag)root.get("Data")).children();
                equal(EXTRA,data.get("fixture_extra"));
                var version = ((CompoundTag)data.get("Version")).children();
                equal(new StringTag(MinecraftProtocol.VERSION_NAME),version.get("Name"));
                equal(new IntTag(CURRENT),version.get("Id"));
                equal(new ByteTag((byte)0),version.get("Snapshot"));
                equal(new StringTag("main"),version.get("Series"));
                equal(EXTRA,version.get("fixture_version_extra"));
                var difficulty = ((CompoundTag)data.get("difficulty_settings")).children();
                equal(new ByteTag((byte)0),difficulty.get("hardcore"));
                equal(new ByteTag((byte)0),difficulty.get("locked"));
                equal(EXTRA,difficulty.get("fixture_difficulty_extra"));
                equal(new ListTag(3,List.of(new IntTag(3839),new IntTag(4802),new IntTag(CURRENT))),data.get("version_history"));
            }
            var locked = new LevelData.Difficulty("hard",true,true);
            fields.put("difficulty_settings",new CompoundTag(Map.of("difficulty",new StringTag("hard"),
                    "hardcore",new ByteTag((byte)1),"locked",new ByteTag((byte)1))));
            gzip(level,new CompoundTag(Map.of("Data",new CompoundTag(fields))));
            try (var start = SavedWorldStart.open(world)) {
                equal(locked,start.metadata().difficulty());
                var save = start.prepareStockClockSave();
                save.flush(30,save.start().clocks(),400);
            }
            try (var reopened = SavedWorldStart.open(world)) {
                equal(locked,reopened.metadata().difficulty());
            }
            var backup = Files.readAllBytes(world.resolve("level.dat_old"));
            fields.put("Version",new CompoundTag(Map.of("Series",new StringTag("another_series"))));
            gzip(level,new CompoundTag(Map.of("Data",new CompoundTag(fields))));
            var incompatible = Files.readAllBytes(level);
            try (var unexpected = SavedWorldStart.open(world)) {
                throw new AssertionError("incompatible version series reached a stock checkpoint owner");
            } catch (IOException expected) {
                if (!expected.getMessage().contains("incompatible version series")) throw expected;
            }
            if (!Arrays.equals(incompatible,Files.readAllBytes(level))
                    || !Arrays.equals(backup,Files.readAllBytes(world.resolve("level.dat_old"))))
                throw new AssertionError("refusing an incompatible series changed level metadata");
        } finally {
            try (var files = Files.walk(world)) {
                for (var path : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
        System.out.println("Stock level checkpoints preserve effective difficulty and refresh version metadata");
    }

    private static void gzip(Path file,CompoundTag root) throws IOException {
        try (var out = new GZIPOutputStream(Files.newOutputStream(file))) {
            out.write(NbtCodec.writeNamed(new Named("fixture",root)));
        }
    }

    private static void equal(Object expected,Object got) {
        if (!expected.equals(got)) throw new AssertionError("expected " + expected + ", got " + got);
    }
}
