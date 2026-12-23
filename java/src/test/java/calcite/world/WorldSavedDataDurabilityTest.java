package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermission;
import java.util.*;

public final class WorldSavedDataDurabilityTest {
    private static final FileTime STAMP=FileTime.fromMillis(1_650_000_000_000L);
    private static final String FIRST="fixture:first",SECOND="fixture:second";
    private static final SavedScheduledFunctions.Callback CALL=new SavedScheduledFunctions.Callback(
            SavedScheduledFunctions.Kind.FUNCTION,"fixture:run");
    private static final String KEY="data/minecraft/scheduled_events.dat";

    public static void main(String[] args)throws Exception{
        var scratch=Files.createTempDirectory("calcite-world-saved-data-fence");
        try{
            var world=Files.createDirectory(scratch.resolve("world"));
            var logs=Files.createDirectory(scratch.resolve("rescue"));
            SavedWorldStartTest.setUp(world);
            var path=world.resolve(KEY);
            try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
                var schedule=owner.prepareStockFunctionSchedule();
                schedule.events().schedule(FIRST,73,CALL);
                owner.rescueTick(70);
                schedule.checkpoint();
                assert schedule.events().ids().equals(Set.of(FIRST))&&!schedule.events().dirty();
            }
            byte[] first=Files.readAllBytes(path);
            try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
                var schedule=owner.prepareStockFunctionSchedule();
                Files.setLastModifiedTime(path,STAMP);
                // A dirty queue with an identical packed image must not be written again.
                schedule.events().remove("fixture:missing");
                schedule.checkpoint();
                assert Files.getLastModifiedTime(path).equals(STAMP):"unchanged saved data was rewritten";
                assert Arrays.equals(first,Files.readAllBytes(path));
                assert read(logs).batches().isEmpty():"identical saved data entered journal";
                assert !schedule.events().dirty();
                readOnly(owner,schedule,path,logs,first);
            }
            byte[] changed;
            try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
                var schedule=owner.prepareStockFunctionSchedule();
                schedule.events().schedule(SECOND,90,CALL);
                owner.rescueTick(88);schedule.checkpoint();
                changed=Files.readAllBytes(path);
                assert !Arrays.equals(changed,first);
                var journal=read(logs);
                assert journal.batches().size()==1;
                var record=journal.batches().getFirst().records().getFirst();
                assert record.key().equals(KEY)&&record.tick()==88&&Arrays.equals(record.payload(),changed);
            }
            Files.delete(path);
            try(var recovered=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
                var schedule=recovered.prepareStockFunctionSchedule();
                assert schedule.events().ids().equals(Set.of(FIRST,SECOND));
                assert Arrays.equals(changed,Files.readAllBytes(path));
            }
            staleWitness(world.resolve("data/minecraft/fixture.dat"));
            mapNoOp(world.resolve("data/minecraft/maps/last_id.dat"));
            System.out.println("WorldSavedDataDurabilityTest: actual scheduled queue no-op, read-only refusal, exact journal and cold restore; stale witness preserves primary");
        }finally{try(var files=Files.walk(scratch)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }

    private static void readOnly(SavedWorldStart owner,SavedWorldStart.StockFunctionSchedule schedule,Path path,
                                 Path logs,byte[] first)throws IOException {
        if(!Files.getFileStore(path).supportsFileAttributeView("posix"))return;
        var permissions=Files.getPosixFilePermissions(path);
        try{
            Files.setPosixFilePermissions(path,Set.of(PosixFilePermission.OWNER_READ));
            if(Files.isWritable(path))return;
            schedule.events().remove("fixture:missing");
            try{schedule.checkpoint();throw new AssertionError("read-only no-op accepted");}
            catch(IOException expected){}
            schedule.events().schedule(SECOND,90,CALL);
            try{schedule.checkpoint();throw new AssertionError("read-only changed saved data accepted");}
            catch(IOException expected){}
            assert read(logs).batches().isEmpty();
            assert Arrays.equals(first,Files.readAllBytes(path));
            System.out.println("actual read-only saved-data refusal verified");
        }finally{Files.setPosixFilePermissions(path,permissions);}
    }

    private static void staleWitness(Path file)throws Exception{
        var first=new CompoundTag(Map.of("counter",new IntTag(1)));
        var target=WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(file),first,ignored->{});
        var external=AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",new CompoundTag(Map.of("counter",new IntTag(9))))))));
        var intended=new CompoundTag(Map.of("counter",new IntTag(2)));
        try{
            WorldTimeFiles.writeSavedData(target,intended,stages->{
                assert stages.size()==1&&stages.getFirst().target().equals(file);
                Files.write(file,external);
            });
            throw new AssertionError("saved data changed during witness was overwritten");
        }catch(IOException expected){assert Arrays.equals(external,Files.readAllBytes(file));}
        try(var entries=Files.list(file.getParent())){
            assert entries.noneMatch(p->p.getFileName().toString().startsWith(".calcite-time-"));
        }
    }

    private static void mapNoOp(Path target)throws IOException{
        var data=new CompoundTag(Map.of("map",new IntTag(17)));
        assert Files.notExists(target);
        var image=WorldTimeFiles.writeMapData(WorldTimeFiles.Image.capture(target),data);
        Files.setLastModifiedTime(target,STAMP);
        assert image.equals(WorldTimeFiles.writeMapData(image,data));
        assert Files.getLastModifiedTime(target).equals(STAMP);
        assert Arrays.equals(image.bytes(),Files.readAllBytes(target));
        var decoded=(CompoundTag)WorldTimeFiles.document(image).tag();
        assert decoded.children().get("data").equals(data);
    }

    private static RescueJournalFrames.Read read(Path logs)throws IOException{
        var journal=RescueJournalFrames.read(Files.readAllBytes(logs.resolve("journal-1.bin")));
        assert journal.problem()==null&&journal.torn()==0;
        return journal;
    }
}
