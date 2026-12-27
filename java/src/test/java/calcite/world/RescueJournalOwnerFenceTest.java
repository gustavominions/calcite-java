package calcite.world;

import calcite.runtime.TicketedStockChunks;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.LongTag;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermission;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** A journal failure after a durable append retains a pending save, even before Anvil publication. */
public final class RescueJournalOwnerFenceTest {
    private static final ChunkPos AT=new ChunkPos(0,0),NEIGHBOR=new ChunkPos(1,0);
    private static final String DIM="minecraft:overworld",FOLDER="dimensions/minecraft/overworld/region";
    private static final String KEY=FOLDER+"/c.0.0.chunk";
    public static void main(String[] args)throws Exception{
        String missing=run();
        if(missing!=null)calcite.test.StandaloneSkip.missing(missing);
    }

    private static String run()throws Exception{
        var scratch=Files.createTempDirectory("rescue-journal-owner-fence");
        try{
            var root=Files.createDirectory(scratch.resolve("world"));
            var journals=Files.createDirectory(scratch.resolve("journal"));
            SavedWorldStartTest.setUp(root);
            var folder=root.resolve(FOLDER);
            if(!Files.getFileStore(journals).supportsFileAttributeView("posix")){
                return "RescueJournalOwnerFenceTest: POSIX list refusal unavailable";
            }
            var mode=Files.getPosixFilePermissions(journals);
            try{
                noRead(journals);
                if(Files.isReadable(journals)){
                    return "RescueJournalOwnerFenceTest: privileged user cannot deny directory listing";
                }
            }finally{Files.setPosixFilePermissions(journals,mode);}
            byte[] original=read(folder,AT),neighbor=read(folder,NEIGHBOR),wanted,logBytes;
            var log=journals.resolve("journal-1.bin");
            var owner=SavedWorldStart.openWithRescueJournal(root,journals,"world",1L);
            boolean fencedRead=false,fencedNewOwner=false,fencedClose=false;
            try{
                var disk=storage(owner,root);
                var prior=disk.load(AT).orElseThrow().document();
                var changed=new LinkedHashMap<>(prior.tag().children());
                changed.put("LastUpdate",new LongTag(12345L));
                var next=prior.withTag(new CompoundTag(changed));wanted=next.bytes();
                owner.rescueTick(12345L);
                // The already-open journal can append+force. The next directory traversal,
                // needed to compact it, is the real refused filesystem operation.
                try{
                    noRead(journals);
                    try{disk.save(AT,prior,next,new AtomicBoolean(true));throw new AssertionError("failed storage save accepted");}
                    catch(AccessDeniedException expected){}
                    logBytes=Files.readAllBytes(log);
                }finally{Files.setPosixFilePermissions(journals,mode);}
                var parsed=RescueJournalFrames.read(logBytes);
                assert parsed.problem()==null&&parsed.torn()==0&&parsed.batches().size()==1;
                var rec=parsed.batches().getFirst().records().getFirst();
                assert rec.key().equals(KEY)&&rec.tick()==12345L;
                assert Arrays.equals(wanted,AnvilCompression.DEFLATE.decompress(
                        Arrays.copyOfRange(rec.payload(),5,rec.payload().length)));
                assert Arrays.equals(original,read(folder,AT))&&Arrays.equals(neighbor,read(folder,NEIGHBOR));
                assert Files.notExists(journals.resolve("journal-2.bin"));
                try{disk.load(AT);}
                catch(IOException expected){assert expected.getMessage().contains("fenced");fencedRead=true;}
                try{owner.stockCommandStorage(root);}
                catch(IOException expected){assert expected.getMessage().contains("fenced");fencedNewOwner=true;}
                try{owner.checkpointDrainedRescue();throw new AssertionError("failed journal pruned");}
                catch(IOException expected){assert expected.getMessage().contains("fenced");}
                assert Arrays.equals(logBytes,Files.readAllBytes(log));
            }finally{
                try{owner.close();}
                catch(IOException expected){assert expected.getMessage().contains("journal retained");fencedClose=true;}
            }

            // Only a new cold owner can resolve the earlier complete pending journal batch.
            assert Arrays.equals(original,read(folder,AT))&&Arrays.equals(logBytes,Files.readAllBytes(log));
            try(var restarted=SavedWorldStart.openWithRescueJournal(root,journals,"world",1L)){
                assert Arrays.equals(wanted,read(folder,AT))&&Arrays.equals(neighbor,read(folder,NEIGHBOR));
                var disk=storage(restarted,root);
                assert Arrays.equals(wanted,disk.load(AT).orElseThrow().document().bytes());
            }
            if(!fencedRead||!fencedNewOwner||!fencedClose)throw new AssertionError(
                    "failed journal reused/cleanly closed: terrain read="+fencedRead+", command owner="+fencedNewOwner+", close="+fencedClose);
            System.out.println("RescueJournalOwnerFenceTest: actual post-append list refusal; old terrain preserved, sticky owner fence and exact cold replay");
        }finally{try(var walk=Files.walk(scratch)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        return null;
    }
    private static void noRead(Path path)throws IOException{
        Files.setPosixFilePermissions(path,Set.of(PosixFilePermission.OWNER_WRITE,PosixFilePermission.OWNER_EXECUTE));
    }
    private static TicketedStockChunks.Storage storage(SavedWorldStart owner,Path root)throws IOException{
        var settings=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(
                root.resolve("data/minecraft/world_gen_settings.dat"))).tag();
        return owner.openStockChunkStorage(DIM,(CompoundTag)settings.children().get("data"),SavedChunkTicks.stockOwner(),FreshStockLighting::project);
    }
    private static byte[] read(Path folder,ChunkPos at)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){
            return file.read(at).orElseThrow();
        }
    }
}
