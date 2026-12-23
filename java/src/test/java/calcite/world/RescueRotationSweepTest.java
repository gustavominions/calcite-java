package calcite.world;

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
import java.util.List;
import java.util.Map;

public final class RescueRotationSweepTest {
    private static final int VERSION = ChunkNbtDocument.DATA_VERSION_26_4_1;
    private static final String FOLDER="dimensions/fixture/deep/poi";
    private static final ChunkPos AT=new ChunkPos(-3,40),NEIGHBOR=new ChunkPos(-2,40);
    private static final boolean WINDOWS=System.getProperty("os.name","").startsWith("Windows");

    public static void main(String[] args)throws Exception{
        var scratch=Files.createTempDirectory("rescue-rotation-sweep");
        try{
            compaction(scratch.resolve("compaction"));
            blockedPrune(scratch.resolve("prune"));
            System.out.println("RescueRotationSweepTest: exact rotation/close/reopen and oldest-first failed retirement"
                    +(WINDOWS?" (Windows delete sharing)":" (directory-unlink fault; Windows not run)"));
        }finally{
            try(var files=Files.walk(scratch)){
                for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.delete(file);
            }
        }
    }

    private record Fixture(Path world,Path journals,Path poi,RescueJournalFrames.Header header){}

    private static Fixture fixture(Path directory)throws Exception{
        Files.createDirectories(directory);
        var world=Files.createDirectory(directory.resolve("world"));
        SavedWorldStartTest.setUp(world);
        var journals=Files.createDirectory(directory.resolve("journal"));
        var poi=Files.createDirectories(world.resolve(FOLDER));
        try(var region=AnvilRegionFile.open(poi,AT.regionX(),AT.regionZ(),true)){
            region.write(AT,raw(0),AnvilCompression.DEFLATE,1);
            region.write(NEIGHBOR,raw(3),AnvilCompression.DEFLATE,2);
        }
        return new Fixture(world,journals,poi,new RescueJournalFrames.Header("world",VERSION,
                "00000000000000000000000000000054",
                SavedWorldWritePlan.digest(Files.readAllBytes(world.resolve("level.dat"))),1));
    }

    private static void compaction(Path directory)throws Exception{
        var f=fixture(directory);
        var one=f.journals.resolve("journal-1.bin");
        var two=f.journals.resolve("journal-2.bin");
        var three=f.journals.resolve("journal-3.bin");
        FileChannel last;
        try(var rotation=RescueJournalRotation.open(f.journals,"journal",1,()->f.header)){
            var first=writer(rotation);
            assert rotation.append(10,List.of(entry(10,AT,1)));
            assert !first.isOpen() && Files.notExists(one);
            assert !heldByProcess(one);
            assert names(f.journals).equals(List.of("journal-2.bin"));
            var second=writer(rotation);
            assert rotation.append(11,List.of(entry(11,AT,2),entry(11,NEIGHBOR,4)));
            assert !second.isOpen() && Files.notExists(two);
            assert !heldByProcess(two);
            assert names(f.journals).equals(List.of("journal-3.bin"));
            last=writer(rotation);
            var retained=RescueJournalFrames.read(Files.readAllBytes(three));
            assert retained.problem()==null && retained.torn()==0 && retained.batches().size()==1;
            var records=retained.batches().getFirst().records();
            assert records.size()==2;
            assert records.get(0).key().equals(key(AT)) && Arrays.equals(records.get(0).payload(),frame(raw(2)));
            assert records.get(1).key().equals(key(NEIGHBOR)) && Arrays.equals(records.get(1).payload(),frame(raw(4)));
        }
        assert !last.isOpen() && !heldByProcess(three);
        restart(f);
        inspect(f,2,4);
    }

    private static void blockedPrune(Path directory)throws Exception{
        var f=fixture(directory);
        var one=f.journals.resolve("journal-1.bin");
        var two=f.journals.resolve("journal-2.bin");
        var three=f.journals.resolve("journal-3.bin");
        // Model a prior rotation interrupted after publishing the newer file.
        try(var old=RescueJournalFile.create(one,f.header)){
            old.append(10,List.of(entry(10,AT,1).record()));
        }
        byte[] oldImage=Files.readAllBytes(one);
        try(var rotation=RescueJournalRotation.open(f.journals,"journal",1<<20,()->f.header)){
            assert rotation.append(11,List.of(entry(11,AT,2)));
            var active=writer(rotation);
            byte[] newImage=Files.readAllBytes(two);
            // Full-save checkpoint now includes the latest POI bytes, so prune may omit
            // the key from journal-3. If it removes journal-2 while journal-1 survives,
            // a cold restart will resurrect the old record.
            try(var region=AnvilRegionFile.open(f.poi,AT.regionX(),AT.regionZ(),true)){
                region.write(AT,raw(2),AnvilCompression.DEFLATE,11);
            }
            if(WINDOWS){
                try(var blocked=FileChannel.open(one,StandardOpenOption.READ,
                        (java.nio.file.OpenOption)Class.forName("com.sun.nio.file.ExtendedOpenOption").getField("NOSHARE_DELETE").get(null))){
                    expectFailure(rotation);
                }
            }else{
                // POSIX permits unlinking an open file. A nonempty directory at the
                // same retirement path injects the unlink error without mocking I/O.
                // Restore the exact original journal afterward, before genuine recovery.
                var holding=f.journals.resolve("holding");
                Files.move(one,holding);
                Files.createDirectory(one);
                var nested=one.resolve("original");
                Files.move(holding,nested);
                try{expectFailure(rotation);}
                finally{
                    Files.move(nested,holding);
                    Files.delete(one);
                    Files.move(holding,one);
                }
            }
            assert !active.isOpen();
            assert Arrays.equals(oldImage,Files.readAllBytes(one));
            assert Arrays.equals(newImage,Files.readAllBytes(two)):"newer journal retired after oldest unlink failed";
            var empty=RescueJournalFrames.read(Files.readAllBytes(three));
            assert empty.problem()==null && empty.torn()==0 && empty.batches().isEmpty();
        }
        restart(f);
        inspect(f,2,3);
    }

    private static void expectFailure(RescueJournalRotation rotation)throws Exception{
        try{rotation.prune(1);throw new AssertionError("oldest retirement did not fail");}
        catch(IOException expected){}
        try{rotation.append(12,List.of(entry(12,AT,5)));throw new AssertionError("failed owner not fenced");}
        catch(IOException expected){assert expected.getMessage().contains("fenced");}
    }
    private static void restart(Fixture f)throws Exception{
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.journals,"world",1<<20)){
            assert owner.realms().stream().anyMatch(d->d.name().equals("fixture:deep"));
        }
        assert names(f.journals).equals(List.of("journal-1.bin"));
    }
    private static void inspect(Fixture f,int center,int neighbor)throws Exception{
        try(var region=AnvilRegionFile.openReadOnly(f.poi,AT.regionX(),AT.regionZ())){
            assert Arrays.equals(raw(center),region.read(AT).orElseThrow());
            assert Arrays.equals(raw(neighbor),region.read(NEIGHBOR).orElseThrow());
            if(neighbor==3)assert region.timestamp(NEIGHBOR)==2;
        }
    }
    private static List<String> names(Path journals)throws Exception{
        try(var files=Files.list(journals)){
            return files.map(p->p.getFileName().toString()).filter(n->n.matches("journal-[0-9]+\\.bin")).sorted().toList();
        }
    }
    private static FileChannel writer(RescueJournalRotation owner)throws Exception{
        var field=RescueJournalRotation.class.getDeclaredField("file");field.setAccessible(true);
        var channel=RescueJournalFile.class.getDeclaredField("channel");channel.setAccessible(true);
        return (FileChannel)channel.get(field.get(owner));
    }
    private static boolean heldByProcess(Path file)throws Exception{
        var descriptors=Path.of("/proc/self/fd");
        if(!Files.isDirectory(descriptors))return false;
        try(var entries=Files.list(descriptors)){
            for(var descriptor:entries.toList()){
                try{
                    String target=Files.readSymbolicLink(descriptor).toString();
                    if(target.equals(file.toString())||target.equals(file+" (deleted)"))return true;
                }catch(java.nio.file.NoSuchFileException ignored){}
            }
        }
        return false;
    }
    private static RescueJournalRotation.Entry entry(long tick,ChunkPos pos,int state)throws Exception{
        return new RescueJournalRotation.Entry(new RescueJournalFrames.Record(1,tick,key(pos),frame(raw(state))),0,false);
    }
    private static String key(ChunkPos pos){return FOLDER+"/c."+pos.x()+"."+pos.z()+".chunk";}
    private static byte[] frame(byte[] bytes)throws IOException{
        var packed=AnvilCompression.DEFLATE.compress(bytes);
        return ByteBuffer.allocate(packed.length+5).putInt(packed.length+1).put((byte)2).put(packed).array();
    }
    private static byte[] raw(int state)throws IOException{
        return NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of("DataVersion",new IntTag(VERSION),
                "Sections",new CompoundTag(Map.of("1",new CompoundTag(Map.of("Valid",new ByteTag((byte)1),
                "fixture:state",new IntTag(state)))))))));
    }
}
