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
            }
            if(args.length==0||args[0].equals("copy")){
                copy(temp.resolve("copy"));
                damagedCopy(temp.resolve("damaged-copy"));
            }
            if(args.length==0){
                reject(temp.resolve("other-primary"),"other-primary");
                reject(temp.resolve("unknown-previous"),"unknown-previous");
                reject(temp.resolve("without-pending-level"),"without-pending-level");
                reject(temp.resolve("damaged-without-pending"),"damaged-without-pending");
                reject(temp.resolve("damaged-unknown-previous"),"damaged-unknown-previous");
                reject(temp.resolve("damaged-invalid-previous"),"damaged-invalid-previous");
                reject(temp.resolve("readable-wrong-root"),"readable-wrong-root");
                reject(temp.resolve("depth-budget"),"depth-budget");
                damagedWithoutJournal(temp.resolve("damaged-without-journal"));
                deniedPrimary(temp.resolve("denied-primary"));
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
        System.out.println("RescueLevelReplacementCutTest: native missing/damaged primary, exact backup hash, pending metadata, marked startup/private copy and conservative denial controls");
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

    private static void damagedWithoutJournal(Path parent)throws Exception{
        var f=fixture(parent,true);var damaged=Arrays.copyOf(f.next,12);
        Files.write(f.world.resolve("level.dat"),damaged,StandardOpenOption.CREATE_NEW);Files.delete(f.rescue.resolve(NAME));
        refuses(()->{try(var ignored=SavedWorldStart.openWithRescueJournal(f.world,f.rescue,"world",16L<<20)){}});
        check(Arrays.equals(damaged,Files.readAllBytes(f.world.resolve("level.dat"))),"no-journal startup modified primary");
        check(Arrays.equals(f.old,Files.readAllBytes(f.world.resolve("level.dat_old"))),"no-journal startup modified backup");
        check(Arrays.equals(f.raw,Files.readAllBytes(f.world.resolve(REGION).resolve(AT.regionFilename()))),"no-journal startup modified region");
        try(var entries=Files.list(f.rescue)){check(entries.count()==0,"damaged primary became a fresh journal identity");}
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
