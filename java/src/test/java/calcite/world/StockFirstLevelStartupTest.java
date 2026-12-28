package calcite.world;

import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;

public final class StockFirstLevelStartupTest {
    private static final long START=42_123;
    private static final String LEVEL="level.dat",BACKUP="level.dat_old",
            COMMAND="data/fixture/command_storage.dat";
    private static final LoginConfigurationSession.Result VERIFIED=new LoginConfigurationSession.Result(
            new LoginPackets.Profile(new UUID(506,201),"Fixture",List.of()),
            ConfigurationPackets.ClientInformation.defaults(),Optional.empty(),true);
    @FunctionalInterface private interface Checked {void run()throws Exception;}
    private static void refused(Checked call)throws Exception{
        try{call.run();throw new AssertionError("accepted unavailable first-level owner");}catch(IOException expected){}
    }
    private record Fixture(Path root,Path logs,byte[] oldLevel,byte[] oldBackup){}
    private static Fixture fixture(Path folder,boolean initialized)throws Exception{
        var root=Files.createDirectory(folder.resolve("world"));var logs=Files.createDirectory(folder.resolve("logs"));
        SavedWorldStartTest.setUp(root);
        var image=WorldTimeFiles.Image.capture(root.resolve(LEVEL));var doc=WorldTimeFiles.document(image);
        var top=new LinkedHashMap<>(((CompoundTag)doc.tag()).children());
        var data=new LinkedHashMap<>(((CompoundTag)top.get("Data")).children());
        data.put("version_history",new ListTag(3,List.of(new IntTag(MinecraftProtocol.DATA_VERSION-1))));
        data.put("unknown_start_value",new StringTag("retained"));
        data.put("initialized",new ByteTag((byte)(initialized?1:0)));
        top.put("Data",new CompoundTag(data));top.put("root_extra",new LongTag(778));
        var bytes=AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("level-name",new CompoundTag(top))));
        Files.write(root.resolve(LEVEL),bytes);
        // The prior backup is distinct and must not be used instead of the current primary.
        var backup=AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("backup",doc.tag())));
        Files.write(root.resolve(BACKUP),backup);
        return new Fixture(root,logs,bytes,backup);
    }
    private static RescueJournalFrames.Read read(Fixture f)throws IOException{
        var read=RescueJournalFrames.read(Files.readAllBytes(f.logs.resolve("journal-1.bin")));
        assert read.problem()==null&&read.torn()==0;
        return read;
    }
    private static void noJournal(Fixture f){assert !Files.exists(f.logs.resolve("journal-1.bin"));}
    private static void unchanged(Fixture f)throws IOException{
        assert Arrays.equals(f.oldLevel,Files.readAllBytes(f.root.resolve(LEVEL)));
        assert Arrays.equals(f.oldBackup,Files.readAllBytes(f.root.resolve(BACKUP)));
    }
    private static void cleanup(Path folder)throws IOException{
        try(var paths=Files.walk(folder)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
    }
    private static SavedWorldStart open(Fixture f)throws IOException{
        return SavedWorldStart.openForReopenedStockStartup(f.root,f.logs,"world",16L<<20,START);
    }
    private static void gate(CountDownLatch latch){try{latch.await();}catch(InterruptedException interrupted){Thread.currentThread().interrupt();}}

    private static void ordinary(Path folder)throws Exception{
        var f=fixture(folder,true);
        var expected=Files.createDirectory(folder.resolve("expected"));
        Files.write(expected.resolve(LEVEL),f.oldLevel);Files.write(expected.resolve(BACKUP),f.oldBackup);
        LevelDatFile.saveCurrent(expected,LevelDatFile.readCurrent(expected),START);
        byte[] target=Files.readAllBytes(expected.resolve(LEVEL));
        byte[] commandBytes;
        try(var owner=open(f);var lane=Executors.newSingleThreadExecutor();var other=Executors.newSingleThreadExecutor()){
            // Recovery/load completes without opening a new writer or touching
            // the first physical image. Admission and later mutations cannot pass.
            assert owner.metadata().initialized();unchanged(f);noJournal(f);
            refused(()->owner.reservePlayer(VERIFIED));
            refused(()->owner.stockCommandStorage(f.root));
            refused(()->owner.stockScoreboard());
            try(var refusedLane=Executors.newSingleThreadExecutor()){
                refusedLane.shutdown();
                refused(()->owner.enqueueStockFirstLevel(refusedLane));
            }
            unchanged(f);noJournal(f);
            var release=new CountDownLatch(1);
            lane.execute(()->gate(release));
            try{
                assert owner.enqueueStockFirstLevel(lane);
                refused(()->owner.enqueueStockFirstLevel(lane));
                // The first-level executor is held; scoreboard NBT capture
                // cannot depend on level.dat's refresh. No new saved bytes yet.
                assert owner.stockScoreboard().data()!=null;
                unchanged(f);noJournal(f);
                var waiting=new CountDownLatch(1);
                var command=other.submit(()->{
                    waiting.countDown();
                    var storage=owner.stockCommandStorage(f.root);
                    storage.write("fixture","state",new CompoundTag(Map.of("kept",new IntTag(42))));
                    return null;
                });
                assert waiting.await(5,TimeUnit.SECONDS);
                Thread.sleep(25);
                assert !command.isDone()&&!Files.exists(f.root.resolve(COMMAND));
                assert owner.metadata().name().equals("Earlier world");
                unchanged(f);noJournal(f);
                refused(()->SavedWorldStart.open(f.root).close());
                release.countDown();command.get(10,TimeUnit.SECONDS);
            }finally{release.countDown();}
            assert Arrays.equals(target,Files.readAllBytes(f.root.resolve(LEVEL)));
            assert Arrays.equals(f.oldLevel,Files.readAllBytes(f.root.resolve(BACKUP)));
            assert owner.metadata().versionHistory().getLast()==MinecraftProtocol.DATA_VERSION;
            assert owner.prepareStockClockSave().start().metadata().equals(LevelDatFile.readCurrent(f.root));
            var journal=read(f);
            assert journal.header().levelHash().equals(SavedWorldWritePlan.digest(target));
            assert journal.batches().size()==1&&journal.batches().getFirst().records().getFirst().key().equals(COMMAND);
            commandBytes=Files.readAllBytes(f.root.resolve(COMMAND));
            assert Arrays.equals(commandBytes,journal.batches().getFirst().records().getFirst().payload());
            try(var admitted=owner.reservePlayer(VERIFIED)){assert admitted!=null;}
        }
        Files.delete(f.root.resolve(COMMAND));
        try(var reopened=SavedWorldStart.openForReopenedStockStartup(f.root,f.logs,"world",16L<<20,START+1);
            var lane=Executors.newSingleThreadExecutor()){
            // The prior writer's exact record is recovered before the new
            // start's saver is handed the level; no new journal yet.
            assert Arrays.equals(commandBytes,Files.readAllBytes(f.root.resolve(COMMAND)));
            assert Arrays.equals(target,Files.readAllBytes(f.root.resolve(LEVEL)));
            noJournal(f);
            assert reopened.enqueueStockFirstLevel(lane);
            reopened.prepareStockClockSave();
            assert Arrays.equals(target,Files.readAllBytes(f.root.resolve(BACKUP)));
            assert read(f).header().levelHash().equals(SavedWorldWritePlan.digest(Files.readAllBytes(f.root.resolve(LEVEL))));
        }
    }

    private static void fallback(Path folder)throws Exception{
        var f=fixture(folder,true);
        if(!Files.getFileStore(f.root).supportsFileAttributeView("posix"))return;
        try(var owner=open(f);var lane=Executors.newSingleThreadExecutor()){
            var perms=Files.getPosixFilePermissions(f.root);
            try{
                Files.setPosixFilePermissions(f.root,Set.of(java.nio.file.attribute.PosixFilePermission.OWNER_READ,
                        java.nio.file.attribute.PosixFilePermission.OWNER_EXECUTE));
                if(Files.isWritable(f.root))return;
                assert owner.enqueueStockFirstLevel(lane);
                // The first write failed before any target movement. Same old
                // image, same backup, newly named journal, ordinary owner proceeds.
                var clock=owner.prepareStockClockSave();unchanged(f);
                var header=read(f).header();
                assert header.levelHash().equals(SavedWorldWritePlan.digest(f.oldLevel));
                assert read(f).batches().isEmpty();
                Files.setPosixFilePermissions(f.root,perms);
                clock.checkpoint(clock.start().metadata().time()+1,clock.start().clocks().tick(true,true),START+1,null);
                assert !Arrays.equals(f.oldLevel,Files.readAllBytes(f.root.resolve(LEVEL)));
                assert read(f).batches().size()==1;
            }finally{Files.setPosixFilePermissions(f.root,perms);}
        }
    }

    private static void stale(Path folder)throws Exception{
        var f=fixture(folder,true);
        var outside=AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("outside",new CompoundTag(Map.of(
                "Data",new CompoundTag(Map.of("unknown",new LongTag(4))))))));
        var owner=open(f);
        try(var lane=Executors.newSingleThreadExecutor()){
            // Modify a disposable captured before-image after the first plan was made.
            Files.write(f.root.resolve(BACKUP),outside);
            assert owner.enqueueStockFirstLevel(lane);
            refused(()->owner.stockCommandStorage(f.root));
            refused(()->owner.stockScoreboard());
            refused(()->owner.reservePlayer(VERIFIED));
            noJournal(f);assert Arrays.equals(f.oldLevel,Files.readAllBytes(f.root.resolve(LEVEL)));
            assert Arrays.equals(outside,Files.readAllBytes(f.root.resolve(BACKUP)));
        }finally{refused(owner::close);}
        // Failed writer is drained and the exclusive lease is released.
        try(var reopened=SavedWorldStart.open(f.root)){assert reopened.metadata().initialized();}
    }

    private static void closeWait(Path folder)throws Exception{
        var f=fixture(folder,true);
        var owner=open(f);
        try(var lane=Executors.newSingleThreadExecutor();var closing=Executors.newSingleThreadExecutor()){
            var release=new CountDownLatch(1);lane.execute(()->gate(release));
            try{
                assert owner.enqueueStockFirstLevel(lane);
                var close=closing.submit(()->{
                    Thread.currentThread().interrupt();owner.close();
                    assert Thread.currentThread().isInterrupted();
                    return null;
                });
                Thread.sleep(25);assert !close.isDone();
                unchanged(f);noJournal(f);
                refused(()->SavedWorldStart.open(f.root).close());
                release.countDown();close.get(10,TimeUnit.SECONDS);
            }finally{release.countDown();}
        }finally{owner.close();}
        assert !Arrays.equals(f.oldLevel,Files.readAllBytes(f.root.resolve(LEVEL)));
        assert read(f).header().levelHash().equals(SavedWorldWritePlan.digest(Files.readAllBytes(f.root.resolve(LEVEL))));
        try(var reopened=SavedWorldStart.open(f.root)){assert reopened.metadata().initialized();}
    }

    private static void neverAndUninitialized(Path folder)throws Exception{
        var unopened=fixture(Files.createDirectory(folder.resolve("unsubmitted")),true);
        try(var owner=open(unopened)){assert owner.metadata().initialized();}
        unchanged(unopened);noJournal(unopened);
        var initial=fixture(Files.createDirectory(folder.resolve("initial")),false);
        try(var owner=open(initial);var lane=Executors.newSingleThreadExecutor()){
            assert !owner.metadata().initialized();
            assert !owner.enqueueStockFirstLevel(lane);
            unchanged(initial);
            assert read(initial).header().levelHash().equals(SavedWorldWritePlan.digest(initial.oldLevel));
        }
        // Historical current-layout conversion is still the synchronous
        // migration path, never a second deferred first level write.
        var migrated=fixture(Files.createDirectory(folder.resolve("migrate")),true);
        var doc=WorldTimeFiles.document(WorldTimeFiles.Image.capture(migrated.root.resolve(LEVEL)));
        var top=new LinkedHashMap<>(((CompoundTag)doc.tag()).children());
        var data=new LinkedHashMap<>(((CompoundTag)top.get("Data")).children());
        data.put("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION-1));top.put("Data",new CompoundTag(data));
        byte[] legacy=AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named(doc.name(),new CompoundTag(top))));
        Files.write(migrated.root.resolve(LEVEL),legacy);
        try(var owner=SavedWorldStart.openForReopenedStockStartup(migrated.root,null,null,0,START);
            var lane=Executors.newSingleThreadExecutor()){
            assert !owner.enqueueStockFirstLevel(lane);
            assert Arrays.equals(legacy,Files.readAllBytes(migrated.root.resolve("level.dat.pre-migration")));
            assert Arrays.equals(migrated.oldBackup,Files.readAllBytes(migrated.root.resolve(BACKUP)));
            assert !Arrays.equals(legacy,Files.readAllBytes(migrated.root.resolve(LEVEL)));
        }
    }

    public static void main(String[] args)throws Exception{
        var scratch=Files.createTempDirectory("stock-first-level");
        try{
            ordinary(Files.createDirectory(scratch.resolve("ordinary")));
            fallback(Files.createDirectory(scratch.resolve("fallback")));
            stale(Files.createDirectory(scratch.resolve("stale")));
            closeWait(Files.createDirectory(scratch.resolve("drain")));
            neverAndUninitialized(Files.createDirectory(scratch.resolve("other")));
            System.out.println("StockFirstLevelStartupTest: held first owner, exact primary/backup, journal identity, fallback/drift/close and real recovery");
        }finally{cleanup(scratch);}
    }
}
