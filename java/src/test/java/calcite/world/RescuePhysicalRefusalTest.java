package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** CAL-3141: actual denied file reads/writes must not lose the ordinary stock journal. */
public final class RescuePhysicalRefusalTest {
    private static final String REGION="dimensions/minecraft/overworld/region", LOG="journal-7.bin";
    private static final ChunkPos AT=new ChunkPos(0,0),OTHER=new ChunkPos(1,0);
    private record Fixture(Path world,Path rescue,byte[] journal,byte[] oldLevel,byte[] nextLevel,
                           byte[] oldRegion,byte[] update,byte[] neighbor) {
        Path primary(){return world.resolve("level.dat");}
        Path backup(){return world.resolve("level.dat_old");}
        Path region(){return world.resolve(REGION).resolve(AT.regionFilename());}
        Path log(){return rescue.resolve(LOG);}
    }

    public static void main(String[] args)throws Exception{
        String missing=run();
        if(missing!=null)calcite.test.StandaloneSkip.missing(missing);
    }

    private static String run()throws Exception{
        Path root=Files.createTempDirectory("rescue-real-refusal-");
        try {
            if(!Files.getFileStore(root).supportsFileAttributeView("posix")||!denialPossible(root)){
                return "RescuePhysicalRefusalTest skipped: real POSIX permission denial unavailable";
            }
            for(String target:List.of("level","journal","region"))readDenied(root.resolve(target),target);
            lateWrite(root.resolve("late-write"));
            finalMove(root.resolve("final-move"));
        }finally{
            try(var paths=Files.walk(root)){
                for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);
            }
        }
        System.out.println("RescuePhysicalRefusalTest: actual denied level/journal/region reads, late region write and final move; exact journal and resume");
        return null;
    }

    private static boolean denialPossible(Path root)throws IOException{
        Path probe=Files.writeString(root.resolve("probe"),"permission witness");
        var prior=Files.getPosixFilePermissions(probe);
        try{
            Files.setPosixFilePermissions(probe,PosixFilePermissions.fromString("---------"));
            try(var stream=Files.newInputStream(probe)){stream.read();return false;}
            catch(AccessDeniedException denied){return true;}
        }finally{Files.setPosixFilePermissions(probe,prior);Files.delete(probe);}
    }

    private static Fixture fixture(Path parent)throws Exception{
        Path world=Files.createDirectories(parent.resolve("world")),rescue=Files.createDirectory(parent.resolve("rescue"));
        SavedWorldStartTest.setUp(world);Files.createFile(world.resolve("session.lock"));
        byte[] old=Files.readAllBytes(world.resolve("level.dat"));
        LevelDatFile.saveCurrent(world,LevelDatFile.readCurrent(world).withTime(3141),1234);
        byte[] next=Files.readAllBytes(world.resolve("level.dat"));
        Files.write(world.resolve("level.dat"),old);
        Path folder=world.resolve(REGION);
        byte[] sibling,update;
        try(var region=AnvilRegionFile.openReadOnly(folder,0,0)){
            var raw=region.read(AT).orElseThrow();
            var fields=new LinkedHashMap<>(((CompoundTag)NbtCodec.readNamed(raw,NbtCodec.DEFAULT_LIMITS).tag()).children());
            fields.put("LastUpdate",new LongTag(3141));
            byte[] packed=AnvilCompression.DEFLATE.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(fields))));
            update=ByteBuffer.allocate(packed.length+5).putInt(packed.length+1)
                    .put((byte)AnvilCompression.DEFLATE.id()).put(packed).array();
            sibling=region.readJournalRecord(OTHER).orElseThrow();
        }
        byte[] oldRegion=Files.readAllBytes(folder.resolve(AT.regionFilename()));
        var h=new RescueJournalFrames.Header("world",MinecraftProtocol.DATA_VERSION,"physical-refusal",
                SavedWorldWritePlan.digest(old),0);
        try(var journal=RescueJournalFile.create(rescue.resolve(LOG),h)){
            journal.append(3141,List.of(new RescueJournalFrames.Record(1,3141,"level.dat",next),
                    new RescueJournalFrames.Record(1,3141,REGION+"/c.0.0.chunk",update)));
        }
        return new Fixture(world,rescue,Files.readAllBytes(rescue.resolve(LOG)),old,next,oldRegion,update,sibling);
    }

    private static void readDenied(Path parent,String which)throws Exception{
        var f=fixture(parent);
        Path target=switch(which){case "level"->f.primary();case "journal"->f.log();default->f.region();};
        permissions(target,"---------",()->{
            deny(()->{try(var stream=Files.newInputStream(target)){stream.read();}});
            deny(()->start(f));
        });
        check(Arrays.equals(f.oldLevel,Files.readAllBytes(f.primary())),"denied read changed primary "+which);
        check(Arrays.equals(f.oldLevel,Files.readAllBytes(f.backup())),"denied read changed backup "+which);
        check(Arrays.equals(f.oldRegion,Files.readAllBytes(f.region())),"denied read changed region "+which);
        check(Arrays.equals(f.journal,Files.readAllBytes(f.log())),"denied read lost journal "+which);
        try(var names=Files.list(f.rescue)){check(names.count()==1,"denied read retired/marked journal "+which);}
        start(f);verifyComplete(f,null);
    }

    /** Region preflight is read-only, so denial can happen after the pending primary write. */
    private static void lateWrite(Path parent)throws Exception {
        var f=fixture(parent);
        permissions(f.region().getParent(),"r-xr-xr-x",()->{
            // A real directory write refusal; reading the region itself still works.
            check(Arrays.equals(f.oldRegion,Files.readAllBytes(f.region())),"denied folder not readable");
            deny(()->Files.createTempFile(f.region().getParent(),"probe-",".tmp"));
            deny(()->start(f));
            check(Arrays.equals(f.nextLevel,Files.readAllBytes(f.primary())),"did not reach the late write boundary");
            check(Arrays.equals(f.oldRegion,Files.readAllBytes(f.region())),"failed stage changed region");
            check(Arrays.equals(f.journal,Files.readAllBytes(f.log())),"failed stage lost journal");
        });
        Path active=active(f);byte[] marker=Files.readAllBytes(active.resolve("attempt.bin"));
        verifyBeforeImages(f,active);
        // A second startup cannot even read the retained journal. The active attempt still owns it.
        permissions(f.log(),"---------",()->deny(()->start(f)));
        check(Arrays.equals(marker,Files.readAllBytes(active.resolve("attempt.bin"))),"unreadable journal changed marker");
        check(Arrays.equals(f.journal,Files.readAllBytes(f.log())),"journal lost after denied resume");
        check(Arrays.equals(f.oldRegion,Files.readAllBytes(f.region())),"denied resume changed region");
        start(f);
        verifyComplete(f,marker);
    }

    /** Marked mutation completed; deny the final root->attempt journal rename itself. */
    private static void finalMove(Path parent)throws Exception {
        var f=fixture(parent);Path mark;
        try(var lock=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var lease=lock.lock()){
            var logs=Map.of(LOG,f.journal);
            mark=NativeRecoveryAttempt.mark(f.world,f.rescue,"world",lease,logs);
            check(mark!=null,"no durable attempt");
            // Exact production before-image helper. No journal retirement yet.
            var keep=NativeRecoveryAttempt.class.getDeclaredMethod("keep",Path.class,Path.class,Path.class);
            keep.setAccessible(true);
            var report=StockRescueReplay.applyOwnedReport(f.world,lease,"world",logs,57,target->{
                try{keep.invoke(null,f.world,mark.resolve("replaced"),target);}
                catch(InvocationTargetException failure){
                    if(failure.getCause() instanceof IOException e)throw e;
                    throw new AssertionError(failure.getCause());
                }catch(ReflectiveOperationException failure){throw new AssertionError(failure);}
            });
            check(report.applied().equals(new StockRescueReplay.Applied(1,1)),"incomplete fixture replay");
        }
        byte[] completed=Files.readAllBytes(f.region()),marker=Files.readAllBytes(mark.resolve("attempt.bin"));
        verifyBeforeImages(f,mark);
        permissions(f.rescue,"r-xr-xr-x",()->{
            var refusal=deny(()->start(f));
            check(refusal.toString().contains(LOG)||refusal.toString().contains(f.rescue.toString()),
                    "did not reach retained journal rename: "+refusal);
            check(Arrays.equals(f.journal,Files.readAllBytes(f.log())),"final rename refusal lost journal");
            check(Arrays.equals(marker,Files.readAllBytes(mark.resolve("attempt.bin"))),"rename refusal changed mark");
            check(Arrays.equals(completed,Files.readAllBytes(f.region())),"rename refusal changed completed region");
        });
        start(f);verifyComplete(f,marker);
        check(Arrays.equals(completed,Files.readAllBytes(f.region())),"resume rewrote completed region");
    }

    private static void start(Fixture f)throws IOException{
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.rescue,"world",16L<<20)){}
    }
    private static Path active(Fixture f)throws IOException{
        try(var dirs=Files.newDirectoryStream(f.rescue,"recovering-*")){
            var it=dirs.iterator();check(it.hasNext(),"active attempt lost");
            Path mark=it.next();check(!it.hasNext(),"duplicate active attempts");return mark;
        }
    }
    private static void verifyBeforeImages(Fixture f,Path attempt)throws IOException{
        check(Arrays.equals(f.oldLevel,Files.readAllBytes(attempt.resolve("replaced/level.dat"))),"level before-image lost");
        check(Arrays.equals(f.oldRegion,Files.readAllBytes(attempt.resolve("replaced").resolve(REGION)
                .resolve(AT.regionFilename()))),"region before-image lost");
    }
    private static void verifyComplete(Fixture f,byte[] marker)throws IOException{
        check(Arrays.equals(f.nextLevel,Files.readAllBytes(f.primary())),"verified replacement level not recovered");
        check(Arrays.equals(f.oldLevel,Files.readAllBytes(f.backup())),"previous level changed");
        try(var region=AnvilRegionFile.openReadOnly(f.world.resolve(REGION),0,0)){
            check(Arrays.equals(f.update,region.readJournalRecord(AT).orElseThrow()),"pending terrain not recovered");
            check(Arrays.equals(f.neighbor,region.readJournalRecord(OTHER).orElseThrow()),"neighbor changed");
        }
        Path archive;
        try(var dirs=Files.newDirectoryStream(f.rescue,"applied-*")){
            var it=dirs.iterator();check(it.hasNext(),"archive missing");archive=it.next();check(!it.hasNext(),"duplicate archive");
        }
        check(Arrays.equals(f.journal,Files.readAllBytes(archive.resolve(LOG))),"archive journal differs");
        if(marker!=null)check(Arrays.equals(marker,Files.readAllBytes(archive.resolve("attempt.bin"))),"archive marker differs");
        verifyBeforeImages(f,archive);
        try(var names=Files.newDirectoryStream(f.rescue,"recovering-*")){check(!names.iterator().hasNext(),"attempt not finished");}
    }
    @FunctionalInterface private interface Action{void run()throws Exception;}
    private static void permissions(Path path,String mode,Action action)throws Exception {
        var prior=Files.getPosixFilePermissions(path);
        try{Files.setPosixFilePermissions(path,PosixFilePermissions.fromString(mode));action.run();}
        finally{Files.setPosixFilePermissions(path,prior);}
    }
    private static IOException deny(Action action)throws Exception{
        try{action.run();}
        catch(IOException e){
            for(Throwable cause=e;cause!=null;cause=cause.getCause())
                if(cause instanceof AccessDeniedException)return e;
            throw new AssertionError("not a real access denial",e);
        }
        throw new AssertionError("expected actual OS access denial");
    }
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
}
