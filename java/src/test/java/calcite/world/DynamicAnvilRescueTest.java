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
            var rootPin=Files.createDirectory(world.resolve("storage")).resolve("pin.txt");
            Files.move(pin,rootPin);
            refuses(()->start(world,journals),"requires storage provider test");
            try(var replay=StockRescueReplay.lockPrivateCopy(world)) {
                refuses(()->replay.apply("world",Map.of("journal-9.bin",logBody),30),"requires storage provider test");
            }
            assert Arrays.equals(beforeRegion,Files.readAllBytes(regionPath));
            assert Arrays.equals(beforeLevel,Files.readAllBytes(world.resolve("level.dat")));
            assert Arrays.equals(logBody,Files.readAllBytes(log));
            Files.delete(rootPin);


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
            matchingBytesDoNotProveDurability(world,journals,log,regionPath,logBody);
            externalDurability(world,journals,log,header,folder);
            partialStop(scratch);
            drainedCheckpoint(scratch);
            System.out.println("DynamicAnvilRescueTest: POI recovery, durability barrier, retained journal and retry");
        } finally {
            try (var paths = Files.walk(scratch)) {
                for (var p : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
    }

    private static void matchingBytesDoNotProveDurability(Path world,Path journals,Path log,Path region,byte[] body)throws Exception{
        if(!Files.getFileStore(region).supportsFileAttributeView("posix"))return;
        var permissions=Files.getPosixFilePermissions(region);
        Files.write(log,body);
        byte[] before=Files.readAllBytes(region);
        try{
            Files.setPosixFilePermissions(region,java.util.Set.of(java.nio.file.attribute.PosixFilePermission.OWNER_READ));
            if(!Files.isWritable(region)){
                // The matching record is readable, but this process cannot open the file for a durability barrier.
                refuses(()->start(world,journals),null);
                assert Arrays.equals(body,Files.readAllBytes(log));
                assert Arrays.equals(before,Files.readAllBytes(region));
            }
        }finally{Files.setPosixFilePermissions(region,permissions);}
        start(world,journals);
        assert Files.notExists(log)&&Arrays.equals(before,Files.readAllBytes(region));
    }

    private static void externalDurability(Path world,Path journals,Path log,byte[] header,Path folder)throws Exception{
        var random=new java.util.Random(2827);var payload=new java.util.ArrayList<Tag>();
        for(int i=0;i<20;i++){var bytes=new byte[55_000];random.nextBytes(bytes);payload.add(new ByteArrayTag(bytes));}
        byte[] raw=NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of("DataVersion",new IntTag(VERSION),
                "Sections",new CompoundTag(Map.of()),"fixture:opaque",new ListTag(7,payload)))));
        var record=new RescueJournalFrames.Record(1,10,KEY,frame(raw));
        try(var file=AnvilRegionFile.open(folder,AT.regionX(),AT.regionZ(),true)){
            file.write(AT,raw,AnvilCompression.DEFLATE,13);
            assert file.isExternal(AT);
        }
        matchingBytesDoNotProveDurability(world,journals,log,folder.resolve(AT.externalFilename()),journal(header,List.of(record)));
    }

    private static void partialStop(Path scratch)throws Exception{
        Path world=Files.createDirectory(scratch.resolve("partial")),journals=Files.createDirectory(scratch.resolve("partial-journals"));
        PreparedWorldEditTest.seed(world,new java.util.UUID(506,826));
        var owner=SavedWorldStart.openWithRescueJournal(world,journals,"world",16L<<20);
        long time;List<SavedWorldClocks.Clock> clocks;
        try{
            var plan=owner.prepareLocalClockSave();time=plan.start().metadata().time()+1;
            var updated=plan.start().clocks().tick(true,true);clocks=updated.clocks();
            try{
                plan.flush(time,updated,123456789L,()->{},at->{
                    if(at.getFileName().toString().equals("level.dat"))throw new IOException("fixture: interrupted after main level write");
                });
                throw new AssertionError("partial save was accepted");
            }catch(SavedWorldStart.SaveWriteUncertain partial){assert partial.part()==SavedWorldStart.SaveWriteUncertain.Part.WORLD_TIME;}
        }finally{
            try{owner.close();throw new AssertionError("rescue stop reported a partial save as clean");}
            catch(IOException failed){assert failed.getCause() instanceof SavedWorldStart.SaveWriteUncertain:failed;}
        }
        var held=journals.resolve("journal-1.bin");
        assert Files.size(held)>0;
        var plans=RescueJournalFrames.read(Files.readAllBytes(held));
        assert plans.batches().stream().flatMap(b->b.records().stream()).anyMatch(r->r.key().equals("data/minecraft/world_clocks.dat"));
        try(var recovered=SavedWorldStart.openWithRescueJournal(world,journals,"world",16L<<20)){
            assert recovered.localClockStart().metadata().time()==time;
            assert recovered.localClockStart().clocks().clocks().equals(clocks);
        }
    }

    private static void drainedCheckpoint(Path scratch)throws Exception{
        Path world=Files.createDirectory(scratch.resolve("drained")),journals=Files.createDirectory(scratch.resolve("drained-journal"));
        PreparedWorldEditTest.seed(world,new java.util.UUID(506,827));
        Path current=journals.resolve("journal-1.bin");
        try(var owner=SavedWorldStart.openWithRescueJournal(world,journals,"world",16L<<20)){
            var clock=owner.prepareLocalClockSave();
            clock.flush(clock.start().metadata().time()+1,clock.start().clocks().tick(true,true),123456789L,()->{},at->{});
            byte[] before=Files.readAllBytes(current);
            var clocks=world.resolve("data/minecraft/world_clocks.dat");
            byte[] target=Files.readAllBytes(clocks);
            // A good write to level.dat alone cannot retire the rest of this full save.
            Files.delete(clocks);
            assert !owner.checkpointDrainedRescue();
            assert Files.notExists(clocks)&&Arrays.equals(before,Files.readAllBytes(current));
            Files.write(clocks,target);
            var stranger=journals.resolve("journal-9.bin");
            Files.write(stranger,before);
            refuses(owner::checkpointDrainedRescue,"journal changed");
            assert Arrays.equals(before,Files.readAllBytes(current))&&Arrays.equals(before,Files.readAllBytes(stranger));
            Files.delete(stranger);
            assert owner.checkpointDrainedRescue();
            assert Files.notExists(current);
            var replacement=RescueJournalFrames.read(Files.readAllBytes(journals.resolve("journal-2.bin")));
            assert replacement.header()!=null&&replacement.batches().isEmpty()&&replacement.torn()==0&&replacement.problem()==null;
            assert !owner.checkpointDrainedRescue();
        }
        try(var reopened=SavedWorldStart.openWithRescueJournal(world,journals,"world",16L<<20)){
            assert reopened.localClockStart().metadata().time()>0;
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
