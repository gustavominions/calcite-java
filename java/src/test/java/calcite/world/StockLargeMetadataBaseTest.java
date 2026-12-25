package calcite.world;

import calcite.wire.NbtCodec.*;
import calcite.wire.PlayJoinPackets.Difficulty;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Actual owned saved-data/terrain and clock stage over the native 8 MiB cut. */
public final class StockLargeMetadataBaseTest {
    private static final String ALPHA="data/alpha/command_storage.dat",BETA="data/beta/command_storage.dat",
            GAMMA="data/gamma/command_storage.dat",LEVEL="level.dat",
            TERRAIN="dimensions/minecraft/overworld/region/c.0.0.chunk";
    private static final long LIMIT=8L<<20;
    private enum Ending { PUBLISHED, BEFORE_FILES, AFTER_FILES }
    @FunctionalInterface private interface Checked {void run()throws Exception;}
    private static void refused(Checked call)throws Exception{
        try{call.run();throw new AssertionError("accepted forbidden base action");}catch(IOException expected){}
    }
    private static CompoundTag noise(int seed,int size){
        var bytes=new byte[size];new Random(seed).nextBytes(bytes);
        return new CompoundTag(Map.of("payload",new ByteArrayTag(bytes)));
    }
    private static RescueJournalFrames.Read read(Path journal)throws IOException{
        var parsed=RescueJournalFrames.read(Files.readAllBytes(journal));
        assert parsed.header()!=null&&parsed.problem()==null&&parsed.torn()==0;
        return parsed;
    }
    private static void take(Map<String,RescueJournalFrames.Record> result,RescueJournalFrames.Read log){
        for(var batch:log.batches())for(var row:batch.records())result.put(row.key(),row);
    }
    private static void sameRows(Map<String,RescueJournalFrames.Record> a,Map<String,RescueJournalFrames.Record> b){
        assert new ArrayList<>(a.keySet()).equals(new ArrayList<>(b.keySet())):"retained key order";
        for(var key:a.keySet()){
            var before=a.get(key);var after=b.get(key);
            assert before.tick()==after.tick()&&before.kind()==after.kind()&&Arrays.equals(before.payload(),after.payload()):key;
        }
    }
    private static void matchFiles(Path root,Map<String,RescueJournalFrames.Record> expected)throws IOException{
        for(var row:expected.values())if(!row.key().equals(TERRAIN))
            assert Arrays.equals(row.payload(),Files.readAllBytes(root.resolve(row.key()))):row.key();
    }
    private static void cleanup(Path root)throws IOException{
        try(var paths=Files.walk(root)){for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}
    }

    static void exercise(Path folder,Ending ending)throws Exception{
        var root=Files.createDirectory(folder.resolve("world"));var logs=Files.createDirectory(folder.resolve("logs"));
        SavedWorldStartTest.setUp(root);
        var region=root.resolve("dimensions/minecraft/overworld/region");var pos=new ChunkPos(0,0);
        var terrainFile=region.resolve(pos.regionFilename());
        byte[] oldTerrain=Files.readAllBytes(terrainFile),oldLevel=Files.readAllBytes(root.resolve(LEVEL));
        Path earlier=logs.resolve("journal-1.bin"),open=logs.resolve("journal-3.bin"),finished=logs.resolve("journal-5.bin");
        Map<String,RescueJournalFrames.Record> expected=new LinkedHashMap<>();
        byte[] priorAlpha,changedTerrain;
        var world=SavedWorldStart.openWithRescueJournal(root,logs,"world",24L<<20);
        try{
            var storage=world.stockCommandStorage(root);
            // Real command-storage publication, repeated incompressible bounded
            // values, not padding or fictitious records. Latest alpha remains
            // small while its already durable journal exceeds the native cut.
            world.rescueTick(30);
            storage.write("alpha","state",noise(1,900_000));
            storage.write("beta","state",noise(2,4096));
            for(int i=3;i<20&&Files.size(earlier)<=LIMIT;i++){
                world.rescueTick(30+i);
                storage.write("alpha","state",noise(i,900_000));
            }
            assert Files.size(earlier)>LIMIT&&Files.size(earlier)<(24L<<20);
            priorAlpha=Files.readAllBytes(root.resolve(ALPHA));
            // Own the real terrain store before the staged checkpoint.
            var settings=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(
                    root.resolve("data/minecraft/world_gen_settings.dat"))).tag();
            var disk=world.openStockChunkStorage("minecraft:overworld",(CompoundTag)settings.children().get("data"),
                    SavedChunkTicks.stockOwner(),FreshStockLighting::project);
            var chunk=disk.load(pos).orElseThrow().document();
            var fields=new LinkedHashMap<>(chunk.tag().children());fields.put("LastUpdate",new LongTag(100));
            var modified=chunk.withTag(new CompoundTag(fields));changedTerrain=modified.bytes();

            var clock=world.prepareStockClockSave();var rules=world.stockGameRules();clock.bindRules(rules);
            rules.set("random_tick_speed",7);
            var start=clock.start();world.rescueTick(99);
            var receipt=clock.stageCheckpoint(start.metadata().time()+1,start.clocks().tick(true,true),44_012,
                    Difficulty.NORMAL,null,null);
            var first=read(earlier);take(expected,first);
            assert first.batches().getLast().tick()==99&&!first.header().levelHash().isEmpty();
            var blank=read(open);
            assert blank.header().levelHash().isEmpty()&&blank.batches().isEmpty();
            assert Arrays.equals(oldLevel,Files.readAllBytes(root.resolve(LEVEL)));
            assert !world.checkpointDrainedRescue();
            refused(()->clock.stageCheckpoint(start.metadata().time()+2,start.clocks(),44_013,null,null,null));
            byte[] preserved=Files.readAllBytes(earlier);

            world.rescueTick(100);
            storage.write("alpha","state",noise(90,8000)); // later replaces an earlier key
            storage.write("gamma","state",noise(91,4000));
            disk.save(pos,chunk,modified,new AtomicBoolean(true));
            assert Arrays.equals(preserved,Files.readAllBytes(earlier));
            assert Arrays.equals(oldLevel,Files.readAllBytes(root.resolve(LEVEL)));
            var later=read(open);assert later.header().levelHash().isEmpty()&&later.batches().size()==3;
            take(expected,later);
            assert expected.get(ALPHA).tick()==100&&expected.get(BETA).tick()==30;
            if(ending==Ending.BEFORE_FILES){
                refused(receipt::close);
                assert Arrays.equals(oldLevel,Files.readAllBytes(root.resolve(LEVEL)));
                assert Files.exists(earlier)&&Files.exists(open)&&!Files.exists(finished);
            }else if(ending==Ending.AFTER_FILES){
                // Refuse final named replacement after target publication. A
                // dummy directory is never removed by the writer, and both
                // earlier journals survive. Remove our obstruction for recovery.
                Files.createDirectory(finished);
                refused(receipt::publish);
                assert Files.isDirectory(finished)&&Files.exists(earlier)&&Files.exists(open);
                assert Arrays.equals(expected.get(LEVEL).payload(),Files.readAllBytes(root.resolve(LEVEL)));
                Files.delete(finished);
            }else{
                receipt.publish();
                assert !Files.exists(earlier)&&!Files.exists(open)&&Files.isRegularFile(finished);
                var named=read(finished);var compact=new LinkedHashMap<String,RescueJournalFrames.Record>();take(compact,named);
                assert named.header().levelHash().equals(SavedWorldWritePlan.digest(Files.readAllBytes(root.resolve(LEVEL))));
                sameRows(expected,compact);
                matchFiles(root,expected);
                refused(receipt::publish);
            }
        }finally{
            if(ending==Ending.PUBLISHED)world.close();else refused(world::close);
        }

        // After the named successor exists, the current level must be that
        // exact identity, but the terrain and all other metadata may need
        // redo. For the unnamed failure paths either old or new is accepted.
        Files.write(root.resolve(ALPHA),priorAlpha);
        Files.delete(root.resolve(GAMMA));
        Files.write(terrainFile,oldTerrain);
        try(var recovered=SavedWorldStart.openWithRescueJournal(root,logs,"world",24L<<20)){
            matchFiles(root,expected);
            try(var disk=AnvilRegionFile.openReadOnly(region,0,0)){
                assert Arrays.equals(changedTerrain,disk.read(pos).orElseThrow());
            }
        }
    }

    private static void fallback(Path folder)throws Exception{
        var root=Files.createDirectory(folder.resolve("world"));var logs=Files.createDirectory(folder.resolve("logs"));
        if(!Files.getFileStore(logs).supportsFileAttributeView("posix"))return;
        SavedWorldStartTest.setUp(root);
        var earlier=logs.resolve("journal-1.bin");
        Map<String,RescueJournalFrames.Record> expected=new LinkedHashMap<>();
        try(var world=SavedWorldStart.openWithRescueJournal(root,logs,"world",24L<<20)){
            var storage=world.stockCommandStorage(root);
            for(int i=1;i<=12;i++)storage.write("alpha","state",noise(i,800_000));
            assert Files.size(earlier)>LIMIT;
            var clock=world.prepareStockClockSave();var start=clock.start();
            var permissions=Files.getPosixFilePermissions(logs);
            SavedWorldStart.StockClockSave.Checkpoint receipt;
            try{
                Files.setPosixFilePermissions(logs,Set.of(java.nio.file.attribute.PosixFilePermission.OWNER_READ,
                        java.nio.file.attribute.PosixFilePermission.OWNER_EXECUTE));
                if(Files.isWritable(logs))return;
                receipt=clock.stageCheckpoint(start.metadata().time()+1,start.clocks().tick(true,true),
                        45_000,Difficulty.NORMAL,null,null);
                assert Files.exists(earlier)&&!Files.exists(logs.resolve("journal-3.bin"));
                take(expected,read(earlier));
            }finally{Files.setPosixFilePermissions(logs,permissions);}
            try(receipt){receipt.publish();}
            matchFiles(root,expected);
            assert Files.exists(earlier)&&!Files.exists(logs.resolve("journal-3.bin"));
        }
        try(var reopened=SavedWorldStart.openWithRescueJournal(root,logs,"world",24L<<20)){
            matchFiles(root,expected);
        }
    }

    private static void drainLaterGeneration(Path folder)throws Exception{
        var root=Files.createDirectory(folder.resolve("world"));var logs=Files.createDirectory(folder.resolve("logs"));
        SavedWorldStartTest.setUp(root);
        try(var world=SavedWorldStart.openWithRescueJournal(root,logs,"world",24L<<20)){
            var storage=world.stockCommandStorage(root);
            for(int i=1;i<=12;i++){
                world.rescueTick(i);storage.write("alpha","state",noise(i,800_000));
            }
            var clock=world.prepareStockClockSave();var start=clock.start();
            var settings=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(
                    root.resolve("data/minecraft/world_gen_settings.dat"))).tag();
            var disk=world.openStockChunkStorage("minecraft:overworld",(CompoundTag)settings.children().get("data"),
                    SavedChunkTicks.stockOwner(),FreshStockLighting::project);
            var pos=new ChunkPos(0,0);var before=disk.load(pos).orElseThrow().document();
            var tags=new LinkedHashMap<>(before.tag().children());tags.put("LastUpdate",new LongTag(15));
            world.rescueTick(14);
            try(var receipt=clock.stageCheckpoint(start.metadata().time()+1,start.clocks().tick(true,true),1234,null,null,null)){
                assert Files.exists(logs.resolve("journal-3.bin"));
                world.rescueTick(15);
                disk.save(pos,before,before.withTag(new CompoundTag(tags)),new AtomicBoolean(true));
                receipt.publish();
            }
            // A second actual large base after acknowledged publication:
            // the older retained terrain must still survive until the exact
            // clean drain passes the second generation as well.
            for(int i=20;i<=31;i++){
                world.rescueTick(i);storage.write("alpha","state",noise(i,800_000));
            }
            world.rescueTick(32);
            try(var receipt=clock.stageCheckpoint(start.metadata().time()+2,start.clocks().tick(true,true).tick(true,true),
                    1235,null,null,null)){
                assert Files.exists(logs.resolve("journal-7.bin"));
                var latest=disk.load(pos).orElseThrow().document();var next=new LinkedHashMap<>(latest.tag().children());
                next.put("LastUpdate",new LongTag(33));
                world.rescueTick(33);
                disk.save(pos,latest,latest.withTag(new CompoundTag(next)),new AtomicBoolean(true));
                receipt.publish();
                assert Files.exists(logs.resolve("journal-9.bin"));
            }
            // Exact clean drain must retire the later-generation terrain too.
            assert world.checkpointDrainedRescue();
            try(var files=Files.list(logs)){
                var current=files.filter(p->p.getFileName().toString().startsWith("journal-")).toList();
                assert current.size()==1&&read(current.getFirst()).batches().isEmpty();
            }
        }
    }

    public static void main(String[] args)throws Exception{
        var scratch=Files.createTempDirectory("stock-large-base");
        try{
            for(var ending:Ending.values()){
                var row=Files.createDirectory(scratch.resolve(ending.name().toLowerCase()));
                try{exercise(row,ending);}finally{cleanup(row);}
            }
            var fallback=Files.createDirectory(scratch.resolve("fallback"));
            try{fallback(fallback);}finally{cleanup(fallback);}
            var drain=Files.createDirectory(scratch.resolve("drain"));
            try{drainLaterGeneration(drain);}finally{cleanup(drain);}
            System.out.println("StockLargeMetadataBaseTest: real >8 MiB owned journal, unnamed cut, retained union order, both recovery cuts, refused-start fallback and generation-aware drain");
        }finally{cleanup(scratch);}
    }
}
