package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

public final class DynamicAnvilRescueTest {
    private static final int VERSION = ChunkNbtDocument.DATA_VERSION_26_4_1;
    private static final String FOLDER = "dimensions/fixture/deep/poi";
    private static final ChunkPos AT = new ChunkPos(-3,40), NEIGHBOR = new ChunkPos(-2,40);
    private static final String KEY = FOLDER + "/c.-3.40.chunk";

    public static void main(String[] args) throws Exception {
        Path scratch = Files.createTempDirectory("dynamic-anvil-rescue");
        try {
            Path world = Files.createDirectory(scratch.resolve("world"));
            SavedWorldStartTest.setUp(world);
            Path journals = Files.createDirectory(scratch.resolve("journals"));
            Path log = journals.resolve("journal-9.bin");
            var beforeLevel = Files.readAllBytes(world.resolve("level.dat"));
            var header = RescueJournalWriter.start(new RescueJournalFrames.Header("world", VERSION,
                    "00000000000000000000000000000020",SavedWorldWritePlan.digest(beforeLevel),1));
            var raw = poi(VERSION,new CompoundTag(Map.of("1",new CompoundTag(Map.of("Valid",new ByteTag((byte)1))))));
            var record = new RescueJournalFrames.Record(1,10,KEY,frame(raw));
            var folder = Files.createDirectories(world.resolve(FOLDER));
            byte[] prior = poi(VERSION,new CompoundTag(Map.of()));
            try (var region = AnvilRegionFile.open(folder,AT.regionX(),AT.regionZ(),true)) {
                region.write(AT,prior,AnvilCompression.DEFLATE,1);
                region.write(NEIGHBOR,prior,AnvilCompression.DEFLATE,2);
            }

            Path regionPath = folder.resolve(AT.regionFilename());
            byte[] beforeRegion = Files.readAllBytes(regionPath);
            byte[] logBody = journal(header,List.of(record));
            Files.write(log,logBody);
            Path storage = Files.createDirectories(folder.getParent().resolve("storage"));
            Path pin = storage.resolve("pin.txt");
            Files.writeString(pin,"calcite storage pin\nformat=1\nprovider=test\nprovider-format=1\nworld=00000000000000000000000000000020\n");
            refuses(() -> start(world,journals),"pinned world");
            assert Arrays.equals(beforeRegion,Files.readAllBytes(regionPath));
            assert Arrays.equals(logBody,Files.readAllBytes(log));
            Files.delete(pin);

            for (var bad : List.of(new RescueJournalFrames.Record(1,10,KEY,new byte[0]),
                    new RescueJournalFrames.Record(1,10,KEY,frame(poi(VERSION,new IntTag(7)))),
                    new RescueJournalFrames.Record(1,10,KEY,frame(poi(VERSION-1,new CompoundTag(Map.of())))),
                    new RescueJournalFrames.Record(1,10,"poi/c.-3.40.chunk",frame(raw)))) {
                Files.write(log,journal(header,List.of(bad)));
                refuses(() -> start(world,journals),null);
                assert Files.exists(log) && Arrays.equals(beforeRegion, Files.readAllBytes(regionPath));
            }
            // A replaced older tombstone does not suppress the newer valid record.
            Files.write(log,journal(header,List.of(new RescueJournalFrames.Record(1,9,KEY,new byte[0]),record)));
            start(world,journals);
            assert Files.notExists(log);
            start(world,journals);
            try (var region = AnvilRegionFile.openReadOnly(folder,AT.regionX(),AT.regionZ())) {
                assert Arrays.equals(region.read(AT).orElseThrow(),raw);
                assert Arrays.equals(region.read(NEIGHBOR).orElseThrow(),prior) && region.timestamp(NEIGHBOR)==2;
            }
            System.out.println("DynamicAnvilRescueTest: POI recovery, scoped provider pin, two startups, no neighbor writes");
        } finally {
            try (var paths = Files.walk(scratch)) {
                for (var p : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
    }

    private static void start(Path world,Path journals) throws IOException {
        try (var owner = SavedWorldStart.openWithRescueJournal(world,journals,"world",16L<<20)) {
            assert owner.realms().stream().anyMatch(d -> d.name().equals("fixture:deep"));
        }
    }

    private static byte[] poi(int version,Tag sections) throws IOException {
        return NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of("DataVersion",new IntTag(version),"Sections",sections))));
    }
    private static byte[] frame(byte[] raw) throws IOException {
        var packed=AnvilCompression.DEFLATE.compress(raw);
        return ByteBuffer.allocate(packed.length+5).putInt(packed.length+1).put((byte)2).put(packed).array();
    }
    private static byte[] journal(byte[] head,List<RescueJournalFrames.Record> records) {
        var body=RescueJournalWriter.frame(1,10,records);
        return ByteBuffer.allocate(head.length+body.length).put(head).put(body).array();
    }
    private interface IO { void run() throws IOException; }
    private static void refuses(IO action,String reason) throws IOException {
        try { action.run(); throw new AssertionError("accepted invalid recovery"); }
        catch (IOException expected) { if(reason!=null&&!expected.getMessage().contains(reason))throw expected; }
    }
}
