package calcite.world;

import calcite.wire.NbtCodec.*;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermission;
import java.util.*;

/** CAL-3121: preserve a previously named stock journal if its next optional header is held. */
public final class RescueHeldLevelCompactionTest {
    private static final String KEY="data/fixture/command_storage.dat";
    private static final String LOG="journal-1.bin";
    private record World(Path world,Path logs,Path level) {}

    public static void main(String[] args)throws Exception{
        String missing=run();
        if(missing!=null)calcite.test.StandaloneSkip.missing(missing);
    }

    private static String run()throws Exception{
        Path root=Files.createTempDirectory("calcite-held-level-compaction");
        try{
            if(!Files.getFileStore(root).supportsFileAttributeView("posix")){
                return "RescueHeldLevelCompactionTest: physical POSIX hold unavailable";
            }
            Path probe=Files.write(root.resolve("probe"),new byte[]{1});
            Set<PosixFilePermission> permissions=Files.getPosixFilePermissions(probe);
            try {
                hold(probe);
                if(Files.isReadable(probe)){
                    return "RescueHeldLevelCompactionTest: privileged user cannot deny input read";
                }
            }finally{Files.setPosixFilePermissions(probe,permissions);}
            heldAndResume(fixture(root.resolve("resume")),true);
            heldAndResume(fixture(root.resolve("crash")),false);
            refuseUnknown(fixture(root.resolve("missing")),false);
            refuseUnknown(fixture(root.resolve("ambiguous")),true);
            System.out.println("RescueHeldLevelCompactionTest: named journal retained across six actual saves, two cold recoveries and two sticky fences");
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        return null;
    }

    private static World fixture(Path root)throws Exception{
        Files.createDirectory(root);
        Path world=Files.createDirectory(root.resolve("world")),logs=Files.createDirectory(root.resolve("journal"));
        SavedWorldStartTest.setUp(world);
        return new World(world,logs,world.resolve("level.dat"));
    }
    private static void hold(Path level)throws IOException{
        Files.setPosixFilePermissions(level,Set.of(PosixFilePermission.OWNER_WRITE));
    }
    private static CompoundTag value(int i){
        return new CompoundTag(Map.of("value",new IntTag(i)));
    }
    private static RescueJournalFrames.Read read(Path path)throws IOException{
        var parsed=RescueJournalFrames.read(Files.readAllBytes(path));
        require(parsed.header()!=null&&parsed.problem()==null&&parsed.torn()==0,"journal not complete");
        return parsed;
    }
    private static List<String> names(Path logs)throws IOException{
        try(var files=Files.list(logs)){return files.map(p->p.getFileName().toString()).sorted().toList();}
    }

    private static void heldAndResume(World f,boolean compact)throws Exception{
        byte[] expected;
        int n=compact?4:3;
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",1L)){
            Path log=f.logs.resolve(LOG);
            String originalHash=SavedWorldWritePlan.digest(Files.readAllBytes(f.level));
            byte[] original=Files.readAllBytes(log);
            var mode=Files.getPosixFilePermissions(f.level);
            var storage=owner.stockCommandStorage(f.world);
            try{
                hold(f.level);
                for(int i=1;i<=3;i++){
                    owner.rescueTick(70+i);
                    storage.write("fixture","counter",value(i));
                    require(storage.read("fixture","counter").equals(value(i)),"actual save refused");
                    byte[] current=Files.readAllBytes(log);
                    require(Arrays.equals(original,Arrays.copyOf(current,original.length)),"prior journal prefix changed");
                    var parsed=read(log);
                    require(parsed.header().levelHash().equals(originalHash),"identity changed while held");
                    require(parsed.batches().size()==i,"batch lost");
                    var last=parsed.batches().getLast();
                    require(last.tick()==70+i && last.records().size()==1
                            &&Arrays.equals(last.records().getFirst().payload(),Files.readAllBytes(f.world.resolve(KEY))),
                            "durable journal and written target differ");
                    require(names(f.logs).equals(List.of(LOG)),"unnamed or replacement journal appeared");
                    original=current;
                }
            }finally{Files.setPosixFilePermissions(f.level,mode);}
            if(compact){
                owner.rescueTick(74);
                storage.write("fixture","counter",value(n));
                require(names(f.logs).equals(List.of("journal-2.bin")),"compaction did not resume");
                var next=read(f.logs.resolve("journal-2.bin"));
                require(next.header().levelHash().equals(originalHash)&&next.batches().size()==1
                        &&next.batches().getFirst().records().size()==1
                        &&next.batches().getFirst().tick()==74,"compacted header or latest batch changed");
            }
            expected=Files.readAllBytes(f.world.resolve(KEY));
        }
        // Simulate the ordinary missing-target recovery cut. No forged journal.
        Files.delete(f.world.resolve(KEY));
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",1L)){
            require(Arrays.equals(expected,Files.readAllBytes(f.world.resolve(KEY))),"cold recovery lost latest value");
            require(owner.stockCommandStorage(f.world).read("fixture","counter").equals(value(n)),"cold owner differs");
        }
    }

    private static void refuseUnknown(World f,boolean ambiguous)throws Exception{
        var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",1L);
        Path log=f.logs.resolve(LOG),other=f.logs.resolve("journal-2.bin"),moved=f.world.resolve("moved");
        var mode=Files.getPosixFilePermissions(f.level);
        byte[] prefix=Files.readAllBytes(log);
        try{
            var storage=owner.stockCommandStorage(f.world);
            if(ambiguous){
                Files.copy(log,other);
                hold(f.level);
            }else{
                Files.move(f.level,moved);
            }
            try{
                storage.write("fixture","counter",value(1));
                throw new AssertionError("unexpected level or newer journal admitted");
            }catch(IOException expected){}
            require(Files.notExists(f.world.resolve(KEY)),"refused append reached physical target");
            require(read(log).batches().size()==1,"durable pending batch lost on refusal");
            if(ambiguous)require(Arrays.equals(prefix,Files.readAllBytes(other)),"newer unknown journal changed");
            try{owner.stockCommandStorage(f.world);throw new AssertionError("held writer reused");}
            catch(IOException expected){require(expected.getMessage().contains("fenced"),"wrong refusal");}
        }finally{
            if(ambiguous)Files.setPosixFilePermissions(f.level,mode);
            else if(Files.exists(moved))Files.move(moved,f.level);
            try{owner.close();throw new AssertionError("fenced writer cleanly closed");}
            catch(IOException expected){}
        }
    }

    private static void require(boolean success,String why){if(!success)throw new AssertionError(why);}
}
