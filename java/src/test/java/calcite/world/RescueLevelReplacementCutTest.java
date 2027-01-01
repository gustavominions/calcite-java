package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class RescueLevelReplacementCutTest {
    private static final String REGION="dimensions/minecraft/overworld/region";
    private static final String KEY=REGION+"/c.0.0.chunk", NAME="journal-17.bin";
    private static final ChunkPos AT=new ChunkPos(0,0),OTHER=new ChunkPos(1,0);
    private record Fixture(Path world,Path rescue,byte[] old,byte[] next,byte[] raw,byte[] sibling,byte[] update,
                           byte[] journal) {}

    public static void main(String[] args)throws Exception {
        Path temp=Files.createTempDirectory("rescue-level-cut-");
        try {
            if(args.length==0||args[0].equals("startup")){
                startup(temp.resolve("unmarked"),false);
                startup(temp.resolve("marked"),true);
                damagedStartup(temp.resolve("damaged-unmarked"),false);
                damagedStartup(temp.resolve("damaged-marked"),true);
                prefixPreviousHistory(temp.resolve("prefix-no-pending"),false,false,args.length>1?Path.of(args[1]):null);
                prefixPreviousHistory(temp.resolve("prefix-pending"),true,true,null);
                previousOnlyStartup(temp.resolve("previous-only-missing"),false,false);
                previousOnlyStartup(temp.resolve("previous-only-damaged"),true,false);
                previousOnlyStartup(temp.resolve("previous-only-marked"),true,true);
                fallbackThenSave(temp.resolve("fallback-then-save"));
                fallbackReopenedStartup(temp.resolve("fallback-reopened"));
            }
            if(args.length==0||args[0].equals("copy")){
                copy(temp.resolve("copy"));
                damagedCopy(temp.resolve("damaged-copy"));
                previousOnlyCopy(temp.resolve("previous-only-copy"),true);
                previousOnlyCopy(temp.resolve("previous-only-missing-copy"),false);
            }
            if(args.length==0||args[0].equals("retry")){
                retryClassifiers(temp);
                readRetry(temp.resolve("wait-primary"),false,"release");
                readRetry(temp.resolve("wait-previous"),true,"release");
                readRetry(temp.resolve("timeout-previous"),true,"timeout");
                readRetry(temp.resolve("wait-other-primary"),false,"other");
                readRetry(temp.resolve("stop-waiting-primary"),false,"interrupt");
                deniedPrimary(temp.resolve("denied-primary"));
            }
            if(args.length==0){
                reject(temp.resolve("other-primary"),"other-primary");
                reject(temp.resolve("unknown-previous"),"unknown-previous");
                // Native no-pending replacement now has dedicated positive cases above.
                reject(temp.resolve("damaged-unknown-previous"),"damaged-unknown-previous");
                reject(temp.resolve("damaged-invalid-previous"),"damaged-invalid-previous");
                reject(temp.resolve("readable-wrong-root"),"readable-wrong-root");
                reject(temp.resolve("depth-budget"),"depth-budget");
                fallbackWithoutJournal(temp.resolve("damaged-without-journal"),true);
                fallbackWithoutJournal(temp.resolve("missing-without-journal"),false);
                deniedFallbackDirectory(temp.resolve("denied-fallback-dir"));
                archiveCollision(temp.resolve("archive-collision"));
                reject(temp.resolve("directory-primary"),"directory-primary");
                reject(temp.resolve("invalid-previous"),"invalid-previous");
                reject(temp.resolve("linked-previous"),"linked-previous");
                retirement(temp.resolve("retirement"),false);
                retirement(temp.resolve("damaged-retirement"),true);
                damagedSibling(temp.resolve("damaged-sibling"));
            }
        }finally{
            try(var paths=Files.walk(temp)){
                for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);
            }
        }
        System.out.println("RescueLevelReplacementCutTest: native missing/damaged primary, exact backup hash, pending and no-pending journal, previous-level startup, marked/private copy and conservative denial controls");
    }

    private static Fixture fixture(Path parent,boolean withLevel)throws Exception {
        Path world=Files.createDirectories(parent.resolve("world")),rescue=Files.createDirectory(parent.resolve("rescue"));
        SavedWorldStartTest.setUp(world);
        Files.createFile(world.resolve("session.lock"));
        byte[] old=Files.readAllBytes(world.resolve("level.dat"));
        LevelDatFile.saveCurrent(world,LevelDatFile.readCurrent(world).withTime(123),1234);
        byte[] next=Files.readAllBytes(world.resolve("level.dat"));
        check(Arrays.equals(old,Files.readAllBytes(world.resolve("level.dat_old"))),"old level rotation");
        Path region=world.resolve(REGION);
        byte[] sibling,update;
        try(var file=AnvilRegionFile.openReadOnly(region,0,0)){
            var current=file.read(AT).orElseThrow();
            var fields=new LinkedHashMap<>(((CompoundTag)NbtCodec.readNamed(current,NbtCodec.DEFAULT_LIMITS).tag()).children());
            fields.put("LastUpdate",new LongTag(456));
            byte[] packed=AnvilCompression.DEFLATE.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(fields))));
            update=ByteBuffer.allocate(packed.length+5).putInt(packed.length+1)
                    .put((byte)AnvilCompression.DEFLATE.id()).put(packed).array();
            sibling=file.readJournalRecord(OTHER).orElseThrow();
        }
        byte[] raw=Files.readAllBytes(region.resolve(AT.regionFilename()));
        var records=new java.util.ArrayList<RescueJournalFrames.Record>();
        records.add(new RescueJournalFrames.Record(1,8,KEY,update));
        if(withLevel)records.add(new RescueJournalFrames.Record(1,8,"level.dat",next));
        var header=new RescueJournalFrames.Header("world",MinecraftProtocol.DATA_VERSION,"cut",
                SavedWorldWritePlan.digest(old),0);
        try(var journal=RescueJournalFile.create(rescue.resolve(NAME),header)){journal.append(8,records);}
        byte[] log=Files.readAllBytes(rescue.resolve(NAME));
        // Emulate the native saver cut after the primary has moved to level.dat_old.
        Files.delete(world.resolve("level.dat"));
        return new Fixture(world,rescue,old,next,raw,sibling,update,log);
    }

    private static void startup(Path parent,boolean marked)throws Exception {
        var f=fixture(parent,true);
        Path marker=null;
        if(marked){
            // An already-durable marker can encounter this cut; use the real marker writer.
            // While marking, the primary is still the known previous version.
            Files.write(f.world.resolve("level.dat"),f.old,StandardOpenOption.CREATE_NEW);
            try(var lock=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=lock.lock()){
                marker=NativeRecoveryAttempt.mark(f.world,f.rescue,"world",held,Map.of(NAME,f.journal));
                check(marker!=null,"missing marker");
            }
            Files.delete(f.world.resolve("level.dat"));
        }
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.rescue,"world",16L<<20)){
            check(owner.metadata().time()==123,"pending level time was not restored");
        }
        verifyRecovered(f.world,f);
        if(marker!=null)check(Files.notExists(marker),"completed marker not archived");
        Path archive;
        try(var dirs=Files.newDirectoryStream(f.rescue,"applied-*")){
            var it=dirs.iterator();check(it.hasNext(),"journal not archived");
            archive=it.next();check(!it.hasNext(),"ambiguous archive");
        }
        check(Arrays.equals(f.journal,Files.readAllBytes(archive.resolve(NAME))),"journal archive changed");
        check(Arrays.equals(f.raw,Files.readAllBytes(archive.resolve("replaced").resolve(REGION).resolve(AT.regionFilename()))),
                "region before-image lost");
        byte[] complete=Files.readAllBytes(f.world.resolve(REGION).resolve(AT.regionFilename()));
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.rescue,"world",16L<<20)){
            check(owner.metadata().time()==123,"second open time");
        }
        verifyRecovered(f.world,f);
        check(Arrays.equals(complete,Files.readAllBytes(f.world.resolve(REGION).resolve(AT.regionFilename()))),
                "second startup changed a completed region");
    }

    /** Native CAL-3121 damaged(): truncated readable gzip, known previous
     * metadata and a pending current level write. The raw damaged primary
     * belongs in the attempt's before-image, never in the valid backup. */
    private static void damagedStartup(Path parent,boolean marked)throws Exception{
        var f=fixture(parent,true);
        var damaged=Arrays.copyOf(f.next,12);
        Files.write(f.world.resolve("level.dat"),damaged,StandardOpenOption.CREATE_NEW);
        Path marker=null;
        if(marked){
            try(var lock=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=lock.lock()){
                marker=NativeRecoveryAttempt.mark(f.world,f.rescue,"world",held,Map.of(NAME,f.journal));
                check(marker!=null,"damaged primary recovery attempt not marked");
            }
            check(Arrays.equals(damaged,Files.readAllBytes(f.world.resolve("level.dat"))),"mark modified damaged primary");
        }
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.rescue,"world",16L<<20)){
            check(owner.metadata().time()==123,"new pending level not restored after damage");
        }
        verifyRecovered(f.world,f);
        if(marker!=null)check(Files.notExists(marker),"marked damaged recovery not archived");
        Path archive;
        try(var entries=Files.newDirectoryStream(f.rescue,"applied-*")){
            var it=entries.iterator();check(it.hasNext(),"damaged primary recovery archive missing");
            archive=it.next();check(!it.hasNext(),"ambiguous archive");
        }
        check(Arrays.equals(damaged,Files.readAllBytes(archive.resolve("replaced/level.dat"))),"corrupt primary before-image lost");
        check(Arrays.equals(f.journal,Files.readAllBytes(archive.resolve(NAME))),"journal changed in archive");
        check(Arrays.equals(f.raw,Files.readAllBytes(archive.resolve("replaced").resolve(REGION).resolve(AT.regionFilename()))),"terrain before-image lost");
        var complete=Files.readAllBytes(f.world.resolve(REGION).resolve(AT.regionFilename()));
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.rescue,"world",16L<<20)){
            check(owner.metadata().time()==123,"second startup after damaged recovery");
        }
        check(Arrays.equals(complete,Files.readAllBytes(f.world.resolve(REGION).resolve(AT.regionFilename()))),"cold reopen changed region");
        verifyRecovered(f.world,f);
    }

    private static void damagedCopy(Path parent)throws Exception{
        var f=fixture(parent,true);var damaged=Arrays.copyOf(f.next,12);
        Files.write(f.world.resolve("level.dat"),damaged,StandardOpenOption.CREATE_NEW);
        var preview=OfflineWorldRecovery.preview(f.world,f.rescue,"world");
        check(preview.files()==1&&preview.records()==1,"damaged source preview");
        var dest=parent.resolve("copy");
        check(OfflineWorldRecovery.recover(f.world,f.rescue,dest,"world",57).equals(new StockRescueReplay.Applied(1,1)),"damaged private copy");
        verifyRecovered(dest,f);
        check(Arrays.equals(damaged,Files.readAllBytes(f.world.resolve("level.dat"))),"source damaged primary changed");
        check(Arrays.equals(f.old,Files.readAllBytes(f.world.resolve("level.dat_old"))),"source valid backup changed");
        check(Arrays.equals(f.raw,Files.readAllBytes(f.world.resolve(REGION).resolve(AT.regionFilename()))),"source region changed");
        check(Arrays.equals(f.journal,Files.readAllBytes(f.rescue.resolve(NAME))),"source journal changed");
    }

    private static List<Path> corruptionArchives(Path world)throws IOException{
        try(var entries=Files.newDirectoryStream(world,"level.dat_corrupted_*")){
            var result=new java.util.ArrayList<Path>();for(var p:entries)result.add(p);return List.copyOf(result);
        }
    }

    private static void checkPreviousPublished(Path world,Fixture f,byte[] corrupt,boolean terrainReplayed)throws Exception{
        check(Arrays.equals(f.old,Files.readAllBytes(world.resolve("level.dat"))),"previous metadata not restored exactly");
        check(Arrays.equals(f.old,Files.readAllBytes(world.resolve("level.dat_old"))),"valid previous backup changed");
        var archives=corruptionArchives(world);
        if(corrupt==null)check(archives.isEmpty(),"missing primary manufactured corruption archive");
        else{
            check(archives.size()==1,"expected one raw primary archive: "+archives);
            check(Arrays.equals(corrupt,Files.readAllBytes(archives.getFirst())),"damaged primary archive differs");
        }
        if(terrainReplayed){
            try(var file=AnvilRegionFile.openReadOnly(world.resolve(REGION),0,0)){
                check(Arrays.equals(f.update,file.readJournalRecord(AT).orElseThrow()),"no-pending journal terrain not recovered");
                check(Arrays.equals(f.sibling,file.readJournalRecord(OTHER).orElseThrow()),"no-pending untouched sibling differs");
            }
        }else check(Arrays.equals(f.raw,Files.readAllBytes(world.resolve(REGION).resolve(AT.regionFilename()))),"standalone fallback changed terrain");
    }

    /** Native recover() replays terrain without inventing a level write;
     * the real startup loader then publishes its known previous metadata. */
    private static void previousOnlyStartup(Path parent,boolean damaged,boolean marked)throws Exception{
        var f=fixture(parent,false);byte[] corrupt=damaged?Arrays.copyOf(f.next,12):null;
        if(corrupt!=null)Files.write(f.world.resolve("level.dat"),corrupt,StandardOpenOption.CREATE_NEW);
        Path marker=null;
        if(marked){
            try(var lock=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=lock.lock()){
                marker=NativeRecoveryAttempt.mark(f.world,f.rescue,"world",held,Map.of(NAME,f.journal));
                check(marker!=null,"no-pending attempt missing");
            }
            if(corrupt!=null)check(Arrays.equals(corrupt,Files.readAllBytes(f.world.resolve("level.dat"))),"mark wrote primary");
            else check(Files.notExists(f.world.resolve("level.dat")),"mark created missing primary");
        }
        long expected;
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.rescue,"world",16L<<20)){
            expected=owner.metadata().time();
            check(expected!=123,"nonexistent journal level write was invented");
        }
        checkPreviousPublished(f.world,f,corrupt,true);
        Path archive;
        try(var entries=Files.newDirectoryStream(f.rescue,"applied-*")){
            var it=entries.iterator();check(it.hasNext(),"no-pending journal archive missing");
            archive=it.next();check(!it.hasNext(),"ambiguous journal archive");
        }
        check(Arrays.equals(f.journal,Files.readAllBytes(archive.resolve(NAME))),"no-pending journal archive changed");
        check(Files.notExists(archive.resolve("replaced/level.dat")),"replay manufactured a level target");
        check(Arrays.equals(f.raw,Files.readAllBytes(archive.resolve("replaced").resolve(REGION).resolve(AT.regionFilename()))),"no-pending raw region before-image");
        if(marker!=null)check(Files.notExists(marker),"no-pending changing marker not completed");
        var complete=Files.readAllBytes(f.world.resolve(REGION).resolve(AT.regionFilename()));
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.rescue,"world",16L<<20)){
            check(owner.metadata().time()==expected,"no-pending second startup read different metadata");
        }
        checkPreviousPublished(f.world,f,corrupt,true);
        check(Arrays.equals(complete,Files.readAllBytes(f.world.resolve(REGION).resolve(AT.regionFilename()))),"no-pending cold reopen changed region");
    }

    /** The ordinary metadata owner can immediately save after fallback,
     * rotating the restored valid bytes rather than the damaged primary. */
    private static void fallbackThenSave(Path parent)throws Exception{
        var f=fixture(parent,false);var corrupt=Arrays.copyOf(f.next,12);
        Files.write(f.world.resolve("level.dat"),corrupt,StandardOpenOption.CREATE_NEW);
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.rescue,"world",16L<<20)){
            checkPreviousPublished(f.world,f,corrupt,true);
            var save=owner.prepareStockClockSave();
            owner.rescueTick(4567);save.flush(4567,save.start().clocks(),2222);
            check(LevelDatFile.readCurrent(f.world).time()==4567,"ordinary clock owner cannot save after fallback");
            check(Arrays.equals(f.old,Files.readAllBytes(f.world.resolve("level.dat_old"))),"first ordinary save rotated corrupt rather than valid previous");
        }
        var archives=corruptionArchives(f.world);check(archives.size()==1&&Arrays.equals(corrupt,Files.readAllBytes(archives.getFirst())),"ordinary save changed corrupt archive");
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.rescue,"world",16L<<20)){
            check(owner.metadata().time()==4567,"ordinary saved time did not reopen");
        }
    }

    /** Real reopened stock startup hands the now-valid previous data to its
     * already existing first metadata saver, with no new writer before it. */
    private static void fallbackReopenedStartup(Path parent)throws Exception{
        var f=fixture(parent,false);var corrupt=Arrays.copyOf(f.next,12);
        Files.write(f.world.resolve("level.dat"),corrupt,StandardOpenOption.CREATE_NEW);
        try(var owner=SavedWorldStart.openForReopenedStockStartup(f.world,f.rescue,"world",16L<<20,2333);
                var lane=java.util.concurrent.Executors.newSingleThreadExecutor()){
            checkPreviousPublished(f.world,f,corrupt,true);
            try(var logs=Files.newDirectoryStream(f.rescue,"journal-*.bin")){check(!logs.iterator().hasNext(),"startup journal named before first metadata saver");}
            check(owner.enqueueStockFirstLevel(lane),"no first level saver after fallback");
            check(owner.prepareStockClockSave().start().metadata().equals(LevelDatFile.readCurrent(f.world)),"refreshed fallback metadata differs");
            check(Arrays.equals(f.old,Files.readAllBytes(f.world.resolve("level.dat_old"))),"first saver lost valid fallback backup");
            var archives=corruptionArchives(f.world);check(archives.size()==1&&Arrays.equals(corrupt,Files.readAllBytes(archives.getFirst())),"first saver changed corrupt primary archive");
            try(var logs=Files.newDirectoryStream(f.rescue,"journal-*.bin")){
                var it=logs.iterator();check(it.hasNext(),"new journal absent");
                var read=RescueJournalFrames.read(Files.readAllBytes(it.next()));
                check(read.header().levelHash().equals(SavedWorldWritePlan.digest(Files.readAllBytes(f.world.resolve("level.dat")))),"new journal named corrupt fallback identity");
                check(!it.hasNext(),"ambiguous new journal");
            }
        }
        var opened=Files.readAllBytes(f.world.resolve("level.dat"));
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.rescue,"world",16L<<20)){
            check(Arrays.equals(opened,Files.readAllBytes(f.world.resolve("level.dat"))),"refreshed fallback changed on cold reopen");
        }
    }

    /** Pure offline replay leaves the primary untouched, as native recover()
     * does. Its subsequent ordinary rescue-enabled startup consumes the same
     * current validated backup, without changing the original source. */
    private static void previousOnlyCopy(Path parent,boolean damaged)throws Exception{
        var f=fixture(parent,false);byte[] corrupt=damaged?Arrays.copyOf(f.next,12):null;
        if(corrupt!=null)Files.write(f.world.resolve("level.dat"),corrupt,StandardOpenOption.CREATE_NEW);
        var preview=OfflineWorldRecovery.preview(f.world,f.rescue,"world");
        check(preview.files()==0&&preview.records()==1,"no-pending preview invented level file");
        Path dest=parent.resolve("copy");
        check(OfflineWorldRecovery.recover(f.world,f.rescue,dest,"world",57).equals(new StockRescueReplay.Applied(0,1)),"no-pending copy replay");
        if(corrupt==null)check(Files.notExists(dest.resolve("level.dat")),"offline replay created level without record");
        else check(Arrays.equals(corrupt,Files.readAllBytes(dest.resolve("level.dat"))),"offline replay changed damaged primary");
        check(Arrays.equals(f.old,Files.readAllBytes(dest.resolve("level.dat_old"))),"offline replay changed previous");
        check(corruptionArchives(dest).isEmpty(),"offline replay prematurely archived primary");
        Path newRescue=Files.createDirectory(parent.resolve("copy-rescue"));
        try(var owner=SavedWorldStart.openWithRescueJournal(dest,newRescue,"world",16L<<20)){
            check(owner.metadata().time()!=123,"copy loader invented level record");
        }
        checkPreviousPublished(dest,f,corrupt,true);
        if(corrupt==null)check(Files.notExists(f.world.resolve("level.dat")),"source changed by private copy");
        else check(Arrays.equals(corrupt,Files.readAllBytes(f.world.resolve("level.dat"))),"source damaged primary changed");
        check(Arrays.equals(f.old,Files.readAllBytes(f.world.resolve("level.dat_old"))),"source backup changed");
        check(Arrays.equals(f.raw,Files.readAllBytes(f.world.resolve(REGION).resolve(AT.regionFilename()))),"source region changed");
        check(Arrays.equals(f.journal,Files.readAllBytes(f.rescue.resolve(NAME))),"source journal changed");
    }

    /** An interrupted loader may start with no active logs and the previous
     * file still present; the same native fallback must finish this cut. */
    /** Native reads the complete current NBT root and need not consume
     * the gzip trailer. Exact raw identity is still required; a pending
     * journal replacement remains subject to its original full validator. */
    private static void prefixPreviousHistory(Path parent,boolean withLevel,boolean damaged,Path witness)throws Exception{
        var f=fixture(parent,withLevel);
        byte[] prefix=f.old.clone();prefix[prefix.length-8]^=0x7f;
        Files.write(f.world.resolve("level.dat_old"),prefix);
        var read=RescueJournalFrames.read(f.journal);
        Files.delete(f.rescue.resolve(NAME));
        var header=new RescueJournalFrames.Header("world",MinecraftProtocol.DATA_VERSION,"prefix",
                SavedWorldWritePlan.digest(prefix),0);
        try(var journal=RescueJournalFile.create(f.rescue.resolve(NAME),header)){
            journal.append(8,read.batches().getFirst().records());
        }
        byte[] log=Files.readAllBytes(f.rescue.resolve(NAME));
        byte[] broken=damaged?Arrays.copyOf(f.next,12):null;
        if(broken!=null)Files.write(f.world.resolve("level.dat"),broken);
        // Initial preflight must not silently normalize the raw gzip image.
        var preview=OfflineWorldRecovery.preview(f.world,f.rescue,"world");
        check(preview.records()==1&&preview.files()==(withLevel?1:0),"prefix backup preview");
        var wrong=prefix.clone();wrong[wrong.length-7]^=0x7f;
        Files.write(f.world.resolve("level.dat_old"),wrong);
        try{OfflineWorldRecovery.preview(f.world,f.rescue,"world");throw new AssertionError("wrong raw previous hash admitted");}
        catch(IOException rejected){}
        check(Arrays.equals(log,Files.readAllBytes(f.rescue.resolve(NAME))),"wrong raw source modified history");
        Files.write(f.world.resolve("level.dat_old"),prefix);
        long age=LevelData.parse((CompoundTag)((CompoundTag)NbtCodec.readCompressedNamed(
                new java.io.ByteArrayInputStream(prefix),NbtCodec.DEFAULT_LIMITS).tag()).children().get("Data")).time();
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.rescue,"world",16L<<20)){
            check(owner.metadata().time()==(withLevel?123:age),"prefix history selected wrong world");
        }
        check(Arrays.equals(prefix,Files.readAllBytes(f.world.resolve("level.dat_old"))),"physical previous bytes normalized");
        check(Arrays.equals(withLevel?f.next:prefix,Files.readAllBytes(f.world.resolve("level.dat"))),"exact restored prefix/current level");
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.rescue,"world",16L<<20)){
            check(owner.metadata().time()==(withLevel?123:age),"prefix cold world changed");
        }
        try(var file=AnvilRegionFile.openReadOnly(f.world.resolve(REGION),0,0)){
            check(Arrays.equals(f.update,file.readJournalRecord(AT).orElseThrow()),"prefix history terrain");
            check(Arrays.equals(f.sibling,file.readJournalRecord(OTHER).orElseThrow()),"prefix history changed retained neighbor");
        }
        if(witness!=null){
            Files.createDirectories(witness);
            Files.write(witness.resolve("prefix"),prefix);
            Files.write(witness.resolve("restored"),Files.readAllBytes(f.world.resolve("level.dat")));
            Files.write(witness.resolve("complete"),f.old);
            Files.write(witness.resolve("damaged"),Arrays.copyOf(f.next,12));
            Files.write(witness.resolve("unrelated"),AnvilCompression.GZIP.compress(NbtCodec.writeNamed(
                    new Named("",new CompoundTag(Map.of("unrelated",new IntTag(4)))))));
        }
        if(!withLevel){
            LevelDatFile.saveCurrent(f.world,LevelDatFile.readCurrent(f.world).withTime(age+1),5);
            check(Arrays.equals(prefix,Files.readAllBytes(f.world.resolve("level.dat_old"))),"prefix bytes not exact previous history");
            check(LevelDatFile.readCurrent(f.world).time()==age+1,"new ordinary level not written");
        }
        System.out.println("physical exact gzip-root backup history, pending="+withLevel+": wrong hash refused, cold exact, neighbor retained");
    }

    private static void fallbackWithoutJournal(Path parent,boolean damaged)throws Exception{
        var f=fixture(parent,false);byte[] corrupt=damaged?Arrays.copyOf(f.next,12):null;
        if(corrupt!=null)Files.write(f.world.resolve("level.dat"),corrupt,StandardOpenOption.CREATE_NEW);
        Files.delete(f.rescue.resolve(NAME));
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.rescue,"world",16L<<20)){
            check(owner.metadata().time()!=123,"standalone fallback derived a nonexistent journal level");
        }
        checkPreviousPublished(f.world,f,corrupt,false);
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.rescue,"world",16L<<20)){
            check(owner.metadata().time()!=123,"standalone fallback cold reopen time");
        }
        checkPreviousPublished(f.world,f,corrupt,false);
    }

    private static void deniedFallbackDirectory(Path parent)throws Exception{
        var f=fixture(parent,false);var corrupt=Arrays.copyOf(f.next,12);
        Files.write(f.world.resolve("level.dat"),corrupt,StandardOpenOption.CREATE_NEW);Files.delete(f.rescue.resolve(NAME));
        if(!Files.getFileStore(f.world).supportsFileAttributeView("posix"))return;
        var permissions=Files.getPosixFilePermissions(f.world);
        boolean denied=false;
        try{
            Files.setPosixFilePermissions(f.world,java.nio.file.attribute.PosixFilePermissions.fromString("r-x------"));
            try{var probe=Files.createTempFile(f.world,"fallback-probe-",".tmp");Files.delete(probe);}
            catch(java.nio.file.AccessDeniedException refused){denied=true;}
            if(!denied)return;
            refuses(()->{try(var ignored=SavedWorldStart.openWithRescueJournal(f.world,f.rescue,"world",16L<<20)){}});
            check(Arrays.equals(corrupt,Files.readAllBytes(f.world.resolve("level.dat"))),"denied fallback changed primary");
            check(Arrays.equals(f.old,Files.readAllBytes(f.world.resolve("level.dat_old"))),"denied fallback changed backup");
            try(var entries=Files.list(f.rescue)){check(entries.count()==0,"denied fallback started writer");}
        }finally{Files.setPosixFilePermissions(f.world,permissions);}
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.rescue,"world",16L<<20)){
            check(owner.metadata().time()!=123,"retry after denied fallback failed");
        }
        checkPreviousPublished(f.world,f,corrupt,false);
        System.out.println("actual denied fallback directory left inputs intact; next startup completed");
    }

    private static void archiveCollision(Path parent)throws Exception{
        var f=fixture(parent,false);var corrupt=Arrays.copyOf(f.next,12);
        Files.write(f.world.resolve("level.dat"),corrupt,StandardOpenOption.CREATE_NEW);Files.delete(f.rescue.resolve(NAME));
        var prefix="level.dat_corrupted_"+java.time.LocalDateTime.now().format(
                java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd_HH-mm-ss",java.util.Locale.ROOT));
        var existing=f.world.resolve(prefix);byte[] sentinel={9,8,7};Files.write(existing,sentinel,StandardOpenOption.CREATE_NEW);
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.rescue,"world",16L<<20)){
            check(owner.metadata().time()!=123,"archive collision fallback failed");
        }
        check(Arrays.equals(sentinel,Files.readAllBytes(existing)),"older corruption archive overwritten");
        var archives=corruptionArchives(f.world);check(archives.size()==2,"expected prior and new archives");
        for(var archive:archives)if(!archive.equals(existing))check(Arrays.equals(corrupt,Files.readAllBytes(archive)),"new raw archive differs");
        check(Arrays.equals(f.old,Files.readAllBytes(f.world.resolve("level.dat"))),"archive collision changed level");
        check(Arrays.equals(f.old,Files.readAllBytes(f.world.resolve("level.dat_old"))),"archive collision changed backup");
    }

    private static void retryClassifiers(Path world){
        String primary=world.resolve("level.dat").toString(),previous=world.resolve("level.dat_old").toString();
        for(boolean windows:new boolean[]{false,true}){
            check(RescueLevelIdentity.retryableStartupRead(world,new java.nio.file.AccessDeniedException(primary),windows),"primary denial");
            check(RescueLevelIdentity.retryableStartupRead(world,new java.nio.file.AccessDeniedException(previous),windows),"previous denial");
            check(!RescueLevelIdentity.retryableStartupRead(world,new java.nio.file.AccessDeniedException(world.toString()),windows),"directory denial");
            check(!RescueLevelIdentity.retryableStartupRead(world,new java.nio.file.AccessDeniedException(world.resolve("journal-1.bin").toString()),windows),"journal denial");
            check(!RescueLevelIdentity.retryableStartupRead(world,new java.nio.file.NoSuchFileException(primary),windows),"missing file is not held");
            check(!RescueLevelIdentity.retryableStartupRead(world,new java.nio.file.FileSystemException(primary,null,"Input/output error"),windows),"unknown IO must fail closed");
            check(!RescueLevelIdentity.retryableStartupRead(world,new IOException("malformed metadata"),windows),"parse failure is not held");
            for(String reason:List.of("The process cannot access the file because it is being used by another process",
                    "The process cannot access the file because another process has locked a portion of the file"))
                check(RescueLevelIdentity.retryableStartupRead(world,new java.nio.file.FileSystemException(primary,null,reason),windows)==windows,"Windows held reason only");
        }
    }

    /** Real temporary POSIX read refusal while the startup owns its lease.
     * Only the fixture restores its mode (the server never changes it). */
    private static void readRetry(Path parent,boolean old,String mode)throws Exception{
        var f=fixture(parent,true);
        Path primary=f.world.resolve("level.dat"),previous=f.world.resolve("level.dat_old");
        if(!old)Files.write(primary,f.old,StandardOpenOption.CREATE_NEW);
        if(mode.equals("other"))LevelDatFile.saveCurrent(f.world,LevelDatFile.readCurrent(f.world).withTime(98765),9876);
        Path kept=old?previous:primary;
        if(!Files.getFileStore(kept).supportsFileAttributeView("posix"))return;
        byte[] primaryBefore=old?null:Files.readAllBytes(primary),backupBefore=Files.readAllBytes(previous);
        var permissions=Files.getPosixFilePermissions(kept);
        var outcome=new java.util.concurrent.atomic.AtomicReference<Throwable>();
        var stoppedInterrupt=new java.util.concurrent.atomic.AtomicBoolean();
        var success=new java.util.concurrent.atomic.AtomicBoolean();
        var elapsed=new java.util.concurrent.atomic.AtomicLong();
        Thread worker=new Thread(()->{
            long start=System.nanoTime();
            try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.rescue,"world",16L<<20)){
                check(owner.metadata().time()==123,"startup after release did not recover pending level");
                success.set(true);
            }catch(Throwable failure){
                outcome.set(failure);stoppedInterrupt.set(Thread.currentThread().isInterrupted());
            }finally{elapsed.set(System.nanoTime()-start);}
        },"fixture-level-read-wait");
        try{
            Files.setPosixFilePermissions(kept,java.util.Set.of());
            try{Files.readAllBytes(kept);return;}catch(java.nio.file.AccessDeniedException expected){}
            worker.start();
            // The actual startup must have attained (and retained) its lease.
            // No fake retry implementation or injected storage read.
            long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(3);
            boolean owned=false;
            while(System.nanoTime()<deadline&&worker.isAlive()&&!owned){
                try(var channel=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);
                    var competing=channel.tryLock()){
                    owned=competing==null;
                }catch(java.nio.channels.OverlappingFileLockException held){owned=true;}
                if(!owned)Thread.sleep(10);
            }
            check(owned,"startup did not own its lease while waiting");
            Thread.sleep(600);
            check(worker.isAlive()&&!success.get()&&outcome.get()==null,"startup didn't wait for held level input");
            mustKeepUnapplied(f);
            check(Files.getPosixFilePermissions(kept).isEmpty(),"startup changed denied file mode");
            switch(mode){
                case "release","other" -> Files.setPosixFilePermissions(kept,permissions);
                case "interrupt" -> worker.interrupt();
                case "timeout" -> {} // retain the real refusal through the bounded wait
                default -> throw new AssertionError(mode);
            }
            worker.join(12_000);
            check(!worker.isAlive(),"startup wait did not terminate");
            if(mode.equals("release")){
                check(success.get()&&outcome.get()==null,"held level failed after release: "+outcome.get());
                verifyRecovered(f.world,f);
            }else{
                check(!success.get()&&outcome.get() instanceof IOException,"expected startup refusal: "+outcome.get());
                if(mode.equals("timeout")){
                    check(outcome.get() instanceof java.nio.file.AccessDeniedException,"timeout lost the original denied read");
                    check(elapsed.get()>=java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(4900),"ordinary patience expired too early");
                    check(Files.getPosixFilePermissions(kept).isEmpty(),"timed-out startup changed file mode");
                }
                if(mode.equals("interrupt"))
                    check(outcome.get() instanceof java.io.InterruptedIOException&&stoppedInterrupt.get(),"interruption lost");
                mustKeepUnapplied(f);
            }
        }finally{
            Files.setPosixFilePermissions(kept,permissions);
            if(worker.isAlive()){worker.interrupt();worker.join(12_000);}
        }
        if(mode.equals("other")){
            check(Arrays.equals(primaryBefore,Files.readAllBytes(primary)),"mismatched primary after release was rewritten");
            check(Arrays.equals(backupBefore,Files.readAllBytes(previous)),"mismatched primary changed the backup");
            mustKeepUnapplied(f);
        }else if(!mode.equals("release")){
            check(old?Files.notExists(primary):Arrays.equals(primaryBefore,Files.readAllBytes(primary)),"refused primary changed");
            check(Arrays.equals(backupBefore,Files.readAllBytes(previous)),"refused backup changed");
            // A subsequent real startup after the holder released the input
            // must still recover exactly the same pending terrain and level.
            try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.rescue,"world",16L<<20)){
                check(owner.metadata().time()==123,"next start after held level failed");
            }
            verifyRecovered(f.world,f);
        }
        System.out.println("actual POSIX level "+(old?"previous":"primary")+" "+mode+" verified");
    }

    private static void mustKeepUnapplied(Fixture f)throws IOException{
        check(Arrays.equals(f.journal,Files.readAllBytes(f.rescue.resolve(NAME))),"held level changed pending journal");
        check(Arrays.equals(f.raw,Files.readAllBytes(f.world.resolve(REGION).resolve(AT.regionFilename()))),"held level changed pending region");
        try(var entries=Files.list(f.rescue)){check(entries.count()==1,"held level made recovery state");}
    }

    private static void deniedPrimary(Path parent)throws Exception{
        var f=fixture(parent,true);var primary=f.world.resolve("level.dat");
        var damaged=Arrays.copyOf(f.next,12);Files.write(primary,damaged,StandardOpenOption.CREATE_NEW);
        if(!Files.getFileStore(primary).supportsFileAttributeView("posix"))return;
        var permissions=Files.getPosixFilePermissions(primary);boolean denied=false;
        try{
            Files.setPosixFilePermissions(primary,java.util.Set.of());
            try{Files.readAllBytes(primary);}catch(java.nio.file.AccessDeniedException unread){denied=true;}
            if(!denied)return; // e.g. privileged test runner: no physical refusal proved
            refuses(()->OfflineWorldRecovery.preview(f.world,f.rescue,"world"));
            refuses(()->{try(var ignored=SavedWorldStart.openWithRescueJournal(f.world,f.rescue,"world",16L<<20)){}});
            check(Arrays.equals(f.journal,Files.readAllBytes(f.rescue.resolve(NAME))),"denied primary retired journal");
            try(var entries=Files.list(f.rescue)){check(entries.count()==1,"denied primary created attempt or retirement");}
        }finally{Files.setPosixFilePermissions(primary,permissions);}
        check(Arrays.equals(damaged,Files.readAllBytes(primary)),"denied primary mutated");
        check(Arrays.equals(f.old,Files.readAllBytes(f.world.resolve("level.dat_old"))),"denied primary changed backup");
        check(Arrays.equals(f.raw,Files.readAllBytes(f.world.resolve(REGION).resolve(AT.regionFilename()))),"denied primary changed region");
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.rescue,"world",16L<<20)){
            check(owner.metadata().time()==123,"next readable startup failed");
        }
        verifyRecovered(f.world,f);
        System.out.println("actual POSIX denied primary retained, next readable startup recovered");
    }

    private static void copy(Path parent)throws Exception {
        var f=fixture(parent,true);
        var preview=OfflineWorldRecovery.preview(f.world,f.rescue,"world");
        check(preview.files()==1&&preview.records()==1,"unexpected preview "+preview);
        Path dest=parent.resolve("copy");
        var applied=OfflineWorldRecovery.recover(f.world,f.rescue,dest,"world",57);
        check(applied.equals(new StockRescueReplay.Applied(1,1)),"unexpected replay "+applied);
        verifyRecovered(dest,f);
        check(Files.notExists(f.world.resolve("level.dat")),"source primary recreated");
        check(Arrays.equals(f.old,Files.readAllBytes(f.world.resolve("level.dat_old"))),"source backup changed");
        check(Arrays.equals(f.raw,Files.readAllBytes(f.world.resolve(REGION).resolve(AT.regionFilename()))),"source region changed");
        check(Arrays.equals(f.journal,Files.readAllBytes(f.rescue.resolve(NAME))),"source journal changed");
    }

    private static void reject(Path parent,String kind)throws Exception {
        var f=fixture(parent,!kind.equals("without-pending-level")&&!kind.equals("damaged-without-pending"));
        Path primary=f.world.resolve("level.dat"),previous=f.world.resolve("level.dat_old");
        switch(kind){
            case "other-primary" -> {
                Files.write(primary,f.old,StandardOpenOption.CREATE_NEW);
                LevelDatFile.saveCurrent(f.world,LevelDatFile.readCurrent(f.world).withTime(997),1234);
            }
            case "unknown-previous" -> {
                Files.write(primary,f.old,StandardOpenOption.CREATE_NEW);
                LevelDatFile.saveCurrent(f.world,LevelDatFile.readCurrent(f.world).withTime(997),1234);
                Files.move(primary,previous,java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            case "damaged-without-pending" -> Files.write(primary,Arrays.copyOf(f.next,12),StandardOpenOption.CREATE_NEW);
            case "damaged-unknown-previous" -> {
                Files.write(primary,f.old,StandardOpenOption.CREATE_NEW);
                LevelDatFile.saveCurrent(f.world,LevelDatFile.readCurrent(f.world).withTime(997),1234);
                Files.move(primary,previous,java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                Files.write(primary,Arrays.copyOf(f.next,12),StandardOpenOption.CREATE_NEW);
            }
            case "damaged-invalid-previous" -> {
                Files.write(primary,Arrays.copyOf(f.next,12),StandardOpenOption.CREATE_NEW);
                Files.write(previous,new byte[]{1,2,3});
            }
            case "readable-wrong-root" -> Files.write(primary,AnvilCompression.GZIP.compress(
                    NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of("unrelated",new IntTag(1)))))),
                    StandardOpenOption.CREATE_NEW);
            case "depth-budget" -> {
                var bytes=new java.io.ByteArrayOutputStream();
                var out=new java.io.DataOutputStream(bytes);
                out.writeByte(10);out.writeShort(0);
                for(int i=0;i<NbtCodec.DEFAULT_LIMITS.depth()+2;i++){out.writeByte(10);out.writeShort(0);}
                for(int i=0;i<NbtCodec.DEFAULT_LIMITS.depth()+3;i++)out.writeByte(0);
                Files.write(primary,AnvilCompression.GZIP.compress(bytes.toByteArray()),StandardOpenOption.CREATE_NEW);
            }
            case "directory-primary" -> Files.createDirectory(primary);
            case "invalid-previous" -> Files.write(previous,new byte[]{1,2,3});
            case "linked-previous" -> {
                if(!Files.getFileStore(parent).supportsFileAttributeView("unix"))return;
                Path linked=parent.resolve("linked-level");
                Files.move(previous,linked);
                Files.createSymbolicLink(previous,linked);
            }
            default -> {}
        }
        byte[] primaryBytes=Files.isRegularFile(primary)?Files.readAllBytes(primary):null;
        byte[] prior=Files.readAllBytes(previous);
        boolean hadPrimary=Files.exists(primary);
        refuses(()->OfflineWorldRecovery.preview(f.world,f.rescue,"world"));
        Path copy=parent.resolve("should-not-exist");
        refuses(()->OfflineWorldRecovery.recover(f.world,f.rescue,copy,"world",57));
        check(Files.notExists(copy),"recovery created a copy on refusal: "+kind);
        refuses(()->{try(var ignored=SavedWorldStart.openWithRescueJournal(f.world,f.rescue,"world",16L<<20)){}});
        check(hadPrimary==Files.exists(primary),"primary existence changed: "+kind);
        if(primaryBytes!=null)check(Arrays.equals(primaryBytes,Files.readAllBytes(primary)),"primary changed: "+kind);
        check(Arrays.equals(prior,Files.readAllBytes(previous)),"backup changed: "+kind);
        check(Arrays.equals(f.raw,Files.readAllBytes(f.world.resolve(REGION).resolve(AT.regionFilename()))),"region changed: "+kind);
        check(Arrays.equals(f.journal,Files.readAllBytes(f.rescue.resolve(NAME))),"journal changed: "+kind);
        try(var entries=Files.list(f.rescue)){check(entries.count()==1,"unexpected retirement/attempt: "+kind);}
    }

    /** CAL-3141: preserve an unrelated damaged chunk body; this isn't a header-repair operation. */
    private static void damagedSibling(Path parent)throws Exception {
        var f=fixture(parent,true);
        Path region=f.world.resolve(REGION);
        byte[] corrupt;
        try(var file=AnvilRegionFile.open(region,0,0,true)){
            file.writePreflightCompressed(OTHER,new byte[]{0x7f,0x6f,0x01},AnvilCompression.DEFLATE,1234);
            file.force();
            corrupt=file.readJournalRecord(OTHER).orElseThrow();
            check(file.diagnostics().isEmpty(),"unexpected damaged header");
            refuses(()->file.read(OTHER));
        }
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.rescue,"world",16L<<20)){
            check(owner.metadata().time()==123,"damaged sibling blocked unrelated journal");
        }
        try(var file=AnvilRegionFile.openReadOnly(region,0,0)){
            check(Arrays.equals(f.update,file.readJournalRecord(AT).orElseThrow()),"undamaged target not recovered");
            check(Arrays.equals(corrupt,file.readJournalRecord(OTHER).orElseThrow()),"corrupt neighbor bytes not preserved");
            check(file.timestamp(OTHER)==1234,"corrupt neighbor timestamp changed");
            refuses(()->file.read(OTHER));
        }
    }

    private static void retirement(Path parent,boolean damaged)throws Exception {
        var f=fixture(parent,true);
        if(damaged)Files.write(f.world.resolve("level.dat"),Arrays.copyOf(f.next,12),StandardOpenOption.CREATE_NEW);
        try(var lock=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=lock.lock()){
            RescueRetirement.mark(f.rescue,"world",held,Map.of(NAME,f.journal));
        }
        byte[] marker=Files.readAllBytes(f.rescue.resolve("retiring.bin"));
        refuses(()->{try(var ignored=SavedWorldStart.openWithRescueJournal(f.world,f.rescue,"world",16L<<20)){}});
        if(damaged)check(Arrays.equals(Arrays.copyOf(f.next,12),Files.readAllBytes(f.world.resolve("level.dat"))),"retirement changed damaged primary");
        else check(Files.notExists(f.world.resolve("level.dat")),"retirement recreated primary");
        check(Arrays.equals(f.old,Files.readAllBytes(f.world.resolve("level.dat_old"))),"retirement changed backup");
        check(Arrays.equals(f.raw,Files.readAllBytes(f.world.resolve(REGION).resolve(AT.regionFilename()))),"retirement changed region");
        check(Arrays.equals(f.journal,Files.readAllBytes(f.rescue.resolve(NAME))),"retirement discarded pending journal");
        check(Arrays.equals(marker,Files.readAllBytes(f.rescue.resolve("retiring.bin"))),"retirement marker changed");
    }

    private static void verifyRecovered(Path world,Fixture f)throws IOException {
        check(Arrays.equals(f.next,Files.readAllBytes(world.resolve("level.dat"))),"pending level bytes differ");
        check(Arrays.equals(f.old,Files.readAllBytes(world.resolve("level.dat_old"))),"backup bytes differ");
        try(var file=AnvilRegionFile.openReadOnly(world.resolve(REGION),0,0)){
            check(Arrays.equals(f.update,file.readJournalRecord(AT).orElseThrow()),"terrain update bytes differ");
            check(Arrays.equals(f.sibling,file.readJournalRecord(OTHER).orElseThrow()),"untouched sibling differs");
        }
    }
    @FunctionalInterface private interface Checked { void run()throws Exception; }
    private static void refuses(Checked fn)throws Exception {
        try {fn.run();}catch(IOException expected){return;}
        throw new AssertionError("expected recovery refusal");
    }
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
}
