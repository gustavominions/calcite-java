package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A native written-past mark cannot be ignored by an ordinary Java recovery. */
public final class RescueNativePastMarkGuardTest {
    private static final String ID="0011",LOG="journal-7.bin",REGION="dimensions/minecraft/overworld/region";
    private static final ChunkPos AT=new ChunkPos(0,0),OTHER=new ChunkPos(1,0);
    private static final FileTime MADE=FileTime.fromMillis(99_000);
    private record Fixture(Path world,Path rescue,byte[] journal,byte[] saved,byte[] stale,byte[] region,byte[] neighbor,byte[] level) {
        Path file(){return world.resolve(REGION).resolve(AT.regionFilename());}
        Path log(){return rescue.resolve(LOG);}
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("rescue-native-past-");
        try{
            if(args.length!=0&&args[0].equals("baseline")){
                var f=fixture(root.resolve("regression"));
                mark(f.world,"rescue-past-"+ID+"-100");
                var preview=OfflineWorldRecovery.preview(f.world,f.rescue,"world");
                check(preview.records()==1,"baseline fixture is not an older replay");
                start(f);
                try(var region=AnvilRegionFile.openReadOnly(f.world.resolve(REGION),0,0)){
                    check(Arrays.equals(f.stale,region.readJournalRecord(AT).orElseThrow()),"baseline did not demonstrate stale overwrite");
                }
                System.out.println("Baseline ignored a native timed written-past mark and overwrote the strictly newer physical save");
                return;
            }
            refuse(root.resolve("100"),"100");
            retirement(root.resolve("retirement"));
            activeAttempt(root.resolve("active-attempt"));
            unrelated(root.resolve("unrelated"));
        }finally{
            try(var paths=Files.walk(root)){
                for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);
            }
        }
        System.out.println("RescueNativePastMarkGuardTest: ambiguous timed marks, active/retiring refusal, unrelated/inert mark control");
    }

    private static Fixture fixture(Path parent)throws Exception{
        Path world=Files.createDirectories(parent.resolve("world")),rescue=Files.createDirectory(parent.resolve("rescue"));
        SavedWorldStartTest.setUp(world);Files.createFile(world.resolve("session.lock"));
        Path folder=world.resolve(REGION);
        byte[] saved,stale,neighbor;
        try(var region=AnvilRegionFile.open(folder,0,0,true)){
            var doc=region.read(AT).orElseThrow();
            var fields=new LinkedHashMap<>(((CompoundTag)NbtCodec.readNamed(doc,NbtCodec.DEFAULT_LIMITS).tag()).children());
            fields.put("LastUpdate",new LongTag(50));fields.put("fixture:mark",new IntTag(50));
            // Native mark from second 100; current chunk was saved in second 101.
            byte[] after=NbtCodec.writeNamed(new Named("",new CompoundTag(fields)));
            region.write(AT,after,AnvilCompression.DEFLATE,101);
            saved=region.readJournalRecord(AT).orElseThrow();
            fields.put("LastUpdate",new LongTag(20));fields.put("fixture:mark",new IntTag(20));
            byte[] packed=AnvilCompression.DEFLATE.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(fields))));
            stale=ByteBuffer.allocate(packed.length+5).putInt(packed.length+1)
                    .put((byte)AnvilCompression.DEFLATE.id()).put(packed).array();
            neighbor=region.readJournalRecord(OTHER).orElseThrow();
            check(region.timestamp(AT)==101,"fixture newer physical timestamp");
        }
        byte[] level=Files.readAllBytes(world.resolve("level.dat"));
        var h=new RescueJournalFrames.Header("world",MinecraftProtocol.DATA_VERSION,ID,SavedWorldWritePlan.digest(level),0);
        try(var journal=RescueJournalFile.create(rescue.resolve(LOG),h)){
            journal.append(20,List.of(new RescueJournalFrames.Record(1,20,REGION+"/c.0.0.chunk",stale)));
        }
        return new Fixture(world,rescue,Files.readAllBytes(rescue.resolve(LOG)),saved,stale,
                Files.readAllBytes(folder.resolve(AT.regionFilename())),neighbor,level);
    }

    private static Path mark(Path world,String name)throws IOException{
        Path path=Files.createFile(world.resolve(name));
        Files.setLastModifiedTime(path,MADE);
        return path;
    }

    private static void refuse(Path parent,String suffix)throws Exception{
        var f=fixture(parent);
        Path marker=mark(f.world,"rescue-past-"+ID+"-"+suffix);
        // A valid second matching mark is not yet supported. Keep this guard
        // test for ambiguity rather than the newly admitted one-mark subset.
        mark(f.world,"rescue-past-"+ID+"-101");
        Path dest=parent.resolve("copy");
        reject(()->OfflineWorldRecovery.preview(f.world,f.rescue,"world"),"native written-past mark");
        reject(()->OfflineWorldRecovery.recover(f.world,f.rescue,dest,"world",120),"native written-past mark");
        check(Files.notExists(dest),"refused native marker made a recovery copy");
        reject(()->start(f),"native written-past mark");
        unchanged(f,marker);
        check(Arrays.equals(f.journal,Files.readAllBytes(f.log())),"guard lost original journal");
        try(var names=Files.list(f.rescue)){check(names.count()==1,"guard marked/archived a refused journal");}
    }

    private static void retirement(Path parent)throws Exception{
        var f=fixture(parent);Path marker=mark(f.world,"rescue-past-"+ID+"-all");
        try(var file=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=file.lock()){
            RescueRetirement.mark(f.rescue,"world",held,Map.of(LOG,f.journal));
        }
        Path retiring=f.rescue.resolve("retiring.bin");byte[] intent=Files.readAllBytes(retiring);
        reject(()->start(f),"native written-past mark with a pending retirement");
        unchanged(f,marker);
        check(Arrays.equals(f.journal,Files.readAllBytes(f.log())),"pending retirement discarded marked journal");
        check(Arrays.equals(intent,Files.readAllBytes(retiring)),"pending retirement marker changed");
    }

    private static void activeAttempt(Path parent)throws Exception{
        var f=fixture(parent);Path attempt;
        try(var file=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var held=file.lock()){
            attempt=NativeRecoveryAttempt.mark(f.world,f.rescue,"world",held,Map.of(LOG,f.journal));
        }
        check(attempt!=null,"active attempt missing");
        // Actual named journal moved to its durable attempt before the foreign native mark
        // is observed. Invalid cross-version resume must not archive it or apply old bytes.
        Path inside=attempt.resolve(LOG);
        Files.move(f.log(),inside,StandardCopyOption.ATOMIC_MOVE);
        RescueFilesystem.syncDirectory(attempt);RescueFilesystem.syncDirectory(f.rescue);
        byte[] intent=Files.readAllBytes(attempt.resolve("attempt.bin"));
        Path marker=mark(f.world,"rescue-past-"+ID+"-all");
        reject(()->start(f),"native written-past mark");
        unchanged(f,marker);
        check(Arrays.equals(intent,Files.readAllBytes(attempt.resolve("attempt.bin"))),"active attempt changed");
        check(Arrays.equals(f.journal,Files.readAllBytes(inside))&&Files.notExists(f.log()),"inside journal moved or lost");
        check(Files.notExists(attempt.resolve("replaced")),"refused replay began writes");
    }

    private static void unrelated(Path parent)throws Exception {
        var f=fixture(parent);
        var ignored=new java.util.ArrayList<Path>();
        for(String name:List.of("rescue-past-other-all","rescue-past-"+ID+"-100.part",
                "rescue-past-"+ID+"-999999999999999999999999999999",
                "rescue-past-"+ID+"-extra-all"))ignored.add(mark(f.world,name));
        var preview=OfflineWorldRecovery.preview(f.world,f.rescue,"world");
        check(preview.records()==1,"unrelated/inert mark blocked an ordinary known journal");
        start(f);
        try(var region=AnvilRegionFile.openReadOnly(f.world.resolve(REGION),0,0)){
            check(Arrays.equals(f.stale,region.readJournalRecord(AT).orElseThrow()),"ordinary journal did not recover");
            check(Arrays.equals(f.neighbor,region.readJournalRecord(OTHER).orElseThrow()),"ordinary neighbor changed");
        }
        for(var name:ignored)check(Files.size(name)==0&&Files.getLastModifiedTime(name).equals(MADE),"unrelated marker changed");
    }

    private static void unchanged(Fixture f,Path marker)throws IOException{
        check(Arrays.equals(f.region,Files.readAllBytes(f.file())),"native marker guard overwrote more recent region bytes");
        check(Arrays.equals(f.level,Files.readAllBytes(f.world.resolve("level.dat"))),"native marker guard changed level");
        check(Files.size(marker)==0&&Files.getLastModifiedTime(marker).equals(MADE),"native marker content/time changed");
        try(var region=AnvilRegionFile.openReadOnly(f.world.resolve(REGION),0,0)){
            check(Arrays.equals(f.saved,region.readJournalRecord(AT).orElseThrow())&&region.timestamp(AT)==101,"newer physical slot changed");
            check(Arrays.equals(f.neighbor,region.readJournalRecord(OTHER).orElseThrow()),"neighbor changed");
        }
    }

    private static void start(Fixture f)throws IOException{
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.rescue,"world",16L<<20)){}
    }
    @FunctionalInterface private interface Action{void run()throws Exception;}
    private static void reject(Action action,String message)throws Exception{
        try{action.run();}catch(IOException expected){
            check(expected.getMessage().contains(message),"wrong guard refusal "+expected);return;
        }
        throw new AssertionError("unsupported native marker accepted");
    }
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
}
