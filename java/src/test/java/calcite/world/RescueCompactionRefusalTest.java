package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermission;
import java.util.*;

/** CAL-2891/D2576: a refused optional journal creation must not undo a durable batch. */
public final class RescueCompactionRefusalTest {
    private static final String KEY="data/fixture/command_storage.dat";
    private static CompoundTag value(int n){return new CompoundTag(Map.of("value",new IntTag(n)));}

    public static void main(String[] args)throws Exception{
        String missing=run();
        if(missing!=null)calcite.test.StandaloneSkip.missing(missing);
    }

    private static String run()throws Exception{
        var root=Files.createTempDirectory("calcite-compaction-refusal");
        try{
            if(!Files.getFileStore(root).supportsFileAttributeView("posix")){
                return "RescueCompactionRefusalTest: directory permission fault unsupported";
            }
            var probe=Files.createDirectory(root.resolve("probe"));
            var mode=Files.getPosixFilePermissions(probe);
            try{
                denyCreate(probe);
                if(Files.isWritable(probe)){
                    return "RescueCompactionRefusalTest: privileged user cannot deny journal creation";
                }
            }finally{Files.setPosixFilePermissions(probe,mode);}
            actualOwner(root.resolve("actual"));
            ambiguousNewer(root.resolve("ambiguous"));
            System.out.println("RescueCompactionRefusalTest: two writes with refused optional rotation, resumed compaction, exact cold recovery and ambiguous newer journal fence");
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        return null;
    }

    private static void denyCreate(Path directory)throws IOException{
        Files.setPosixFilePermissions(directory,Set.of(PosixFilePermission.OWNER_READ,PosixFilePermission.OWNER_EXECUTE));
    }

    private static RescueJournalFrames.Read journal(Path path)throws IOException{
        var parsed=RescueJournalFrames.read(Files.readAllBytes(path));
        assert parsed.header()!=null&&parsed.problem()==null&&parsed.torn()==0;
        return parsed;
    }

    private static List<String> names(Path folder)throws IOException{
        try(var listed=Files.list(folder)){
            return listed.map(p->p.getFileName().toString()).filter(n->n.matches("journal-[0-9]+\\.bin")).sorted().toList();
        }
    }

    private static void actualOwner(Path folder)throws Exception{
        Files.createDirectory(folder);
        var worldPath=Files.createDirectory(folder.resolve("world"));
        var journals=Files.createDirectory(folder.resolve("journal"));
        SavedWorldStartTest.setUp(worldPath);
        var one=journals.resolve("journal-1.bin");
        var two=journals.resolve("journal-2.bin");
        var mode=Files.getPosixFilePermissions(journals);
        byte[] expected;
        // Every changed batch crosses the small threshold, so each real save attempts compaction.
        try(var owner=SavedWorldStart.openWithRescueJournal(worldPath,journals,"world",1L)){
            var storage=owner.stockCommandStorage(worldPath);
            try{
                denyCreate(journals);
                owner.rescueTick(71);
                storage.write("fixture","counter",value(1));
                assert storage.read("fixture","counter").equals(value(1));
                var first=journal(one);
                assert first.batches().size()==1&&first.batches().getFirst().tick()==71;
                assert Arrays.equals(first.batches().getFirst().records().getFirst().payload(),Files.readAllBytes(worldPath.resolve(KEY)));
                byte[] before=Files.readAllBytes(one);
                owner.rescueTick(72);
                storage.write("fixture","counter",value(2));
                assert storage.read("fixture","counter").equals(value(2));
                var next=journal(one);
                assert next.batches().size()==2&&next.batches().getLast().tick()==72;
                assert Arrays.equals(before,Arrays.copyOf(Files.readAllBytes(one),before.length));
                assert Arrays.equals(next.batches().getLast().records().getFirst().payload(),Files.readAllBytes(worldPath.resolve(KEY)));
                assert names(journals).equals(List.of("journal-1.bin"));
            }finally{Files.setPosixFilePermissions(journals,mode);}
            owner.rescueTick(73);
            storage.write("fixture","counter",value(3));
            assert storage.read("fixture","counter").equals(value(3));
            // Existing active journal is retired only after a complete synced successor.
            assert names(journals).equals(List.of("journal-2.bin"));
            var resumed=journal(two);
            assert resumed.batches().size()==1&&resumed.batches().getFirst().tick()==73;
            expected=Files.readAllBytes(worldPath.resolve(KEY));
            assert resumed.batches().getFirst().records().size()==1;
            assert Arrays.equals(resumed.batches().getFirst().records().getFirst().payload(),expected);
        }
        // Prove the newest real command-storage record survived a cold start.
        Files.delete(worldPath.resolve(KEY));
        try(var owner=SavedWorldStart.openWithRescueJournal(worldPath,journals,"world",1L)){
            assert Arrays.equals(expected,Files.readAllBytes(worldPath.resolve(KEY)));
            assert owner.stockCommandStorage(worldPath).read("fixture","counter").equals(value(3));
        }
    }

    private static void ambiguousNewer(Path folder)throws Exception{
        Files.createDirectory(folder);
        var header=new RescueJournalFrames.Header("world",ChunkNbtDocument.DATA_VERSION_26_4_1,
                "00000000000000000000000000000099","0".repeat(64),1L);
        var mode=Files.getPosixFilePermissions(folder);
        var one=folder.resolve("journal-1.bin");
        var unexpected=folder.resolve("journal-2.bin");
        var entry=new RescueJournalRotation.Entry(new RescueJournalFrames.Record(1,10L,"data/fixture/saved.dat",new byte[]{1}),0,false);
        try(var rotation=RescueJournalRotation.open(folder,"journal",1L,()->header)){
            // A newer journal naming event not owned by this active handle makes
            // continued appends into the older ordinal unsafe.
            try(var newer=RescueJournalFile.create(unexpected,header)){}
            var before=Files.readAllBytes(unexpected);
            try{
                denyCreate(folder);
                try{rotation.append(10L,List.of(entry));throw new AssertionError("ambiguous newer journal admitted");}
                catch(IOException refused){}
                assert Arrays.equals(before,Files.readAllBytes(unexpected));
                assert journal(one).batches().size()==1;
                try{rotation.append(11L,List.of(entry));throw new AssertionError("uncertain writer reused");}
                catch(IOException refused){assert refused.getMessage().contains("fenced");}
            }finally{Files.setPosixFilePermissions(folder,mode);}
        }
    }
}
