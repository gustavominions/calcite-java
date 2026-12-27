package calcite.world;

import calcite.runtime.TicketedStockChunks;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermission;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** D2680 / CAL-3207: a possibly unsynced save requires a new cold storage owner. */
public final class TerrainFailureColdRestartTest {
    private static final ChunkPos AT=new ChunkPos(0,0),NEIGHBOR=new ChunkPos(1,0);
    private static final String DIM="minecraft:overworld", FOLDER="dimensions/minecraft/overworld/region";
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final String KEY=FOLDER+"/c.0.0.chunk";

    public static void main(String[] args)throws Exception{
        String missing=run();
        if(missing!=null)calcite.test.StandaloneSkip.missing(missing);
    }

    private static String run()throws Exception{
        var scratch=Files.createTempDirectory("terrain-failure-cold-restart");
        try{
            var root=Files.createDirectory(scratch.resolve("world"));
            var journals=Files.createDirectory(scratch.resolve("journal"));
            var folder=root.resolve(FOLDER);
            SavedWorldStartTest.setUp(root);
            if(!Files.getFileStore(folder).supportsFileAttributeView("posix")){
                return "TerrainFailureColdRestartTest: directory permission fault unsupported";
            }
            var mode=Files.getPosixFilePermissions(folder);
            try{
                denyDirectoryRead(folder);
                if(Files.isReadable(folder)){
                    return "TerrainFailureColdRestartTest: privileged user cannot deny directory force";
                }
            }finally{Files.setPosixFilePermissions(folder,mode);}
            var log=journals.resolve("journal-1.bin");
            var side=folder.resolve(AT.externalFilename());
            byte[] original=read(folder,AT), neighbor=read(folder,NEIGHBOR), wanted, held;
            var owner=SavedWorldStart.openWithRescueJournal(root,journals,"world",16L<<20);
            try{
                var disk=storage(owner,root);
                var before=disk.load(AT).orElseThrow().document();
                var fields=new LinkedHashMap<>(before.tag().children());
                fields.put("LastUpdate",new LongTag(12346));
                // A valid opaque saved field larger than the inline region bound after compression.
                var random=new Random(3207);
                var payload=new ArrayList<Tag>();
                for(int i=0;i<20;i++){
                    var bytes=new byte[55_000];random.nextBytes(bytes);payload.add(new ByteArrayTag(bytes));
                }
                fields.put("fixture:opaque",new ListTag(7,payload));
                var updated=before.withTag(new CompoundTag(fields));
                wanted=updated.bytes();
                byte[] encoded=AnvilCompression.DEFLATE.compress(wanted);
                assert encoded.length>=256*AnvilRegionFile.SECTOR_BYTES;
                owner.rescueTick(12346L);
                try{
                    denyDirectoryRead(folder);
                    try{
                        disk.save(AT,before,updated,new AtomicBoolean(true));
                        throw new AssertionError("unsynced terrain save accepted");
                    }catch(SavedWorldStart.SaveWriteUncertain expected){
                        assert expected.part()==SavedWorldStart.SaveWriteUncertain.Part.TERRAIN;
                        assert expected.getCause() instanceof AccessDeniedException:expected;
                    }
                    // The external rename and durable journal happened; only directory force failed.
                    assert Arrays.equals(encoded,Files.readAllBytes(side));
                    assert Arrays.equals(wanted,read(folder,AT));
                    held=Files.readAllBytes(log);
                }finally{Files.setPosixFilePermissions(folder,mode);}
                var replay=RescueJournalFrames.read(held);
                assert replay.problem()==null&&replay.torn()==0&&replay.batches().size()==1;
                var rec=replay.batches().getFirst().records().getFirst();
                assert rec.key().equals(KEY)&&rec.tick()==12346L;
                assert Arrays.equals(AnvilCompression.DEFLATE.decompress(Arrays.copyOfRange(rec.payload(),5,rec.payload().length)),wanted);
                try{owner.checkpointDrainedRescue();throw new AssertionError("failed save retired journal");}
                catch(IOException expected){assert expected.getMessage().contains("fenced");}
                try{disk.load(AT);throw new AssertionError("failed owner resumed after disk permission restored");}
                catch(IOException expected){assert expected.getMessage().contains("fenced");}
                assert Arrays.equals(held,Files.readAllBytes(log))&&Arrays.equals(neighbor,read(folder,NEIGHBOR));
            }finally{
                try{owner.close();throw new AssertionError("failed terrain owner reported a clean stop");}
                catch(IOException expected){assert expected.getMessage().contains("journal retained");}
            }

            // Model what a failing sync can leave after power loss: the header/sidecar name
            // survived, but the old body is visible. Journal must restore its newer record.
            Files.write(side,AnvilCompression.DEFLATE.compress(original));
            assert Arrays.equals(original,read(folder,AT));
            assert Arrays.equals(held,Files.readAllBytes(log));
            try(var restarted=SavedWorldStart.openWithRescueJournal(root,journals,"world",16L<<20)){
                assert Arrays.equals(wanted,read(folder,AT));
                assert Arrays.equals(neighbor,read(folder,NEIGHBOR));
                var disk=storage(restarted,root);
                assert Arrays.equals(wanted,disk.load(AT).orElseThrow().document().bytes());
            }
            assert RescueJournalFrames.read(Files.readAllBytes(log)).batches().isEmpty();
            System.out.println("TerrainFailureColdRestartTest: real directory-sync refusal, sticky live-world fence, retained journal and cold replay of "+wanted.length+" exact terrain bytes; neighbor unchanged");
        }finally{try(var paths=Files.walk(scratch)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        return null;
    }

    private static void denyDirectoryRead(Path directory)throws IOException{
        Files.setPosixFilePermissions(directory,Set.of(PosixFilePermission.OWNER_WRITE,PosixFilePermission.OWNER_EXECUTE));
    }

    private static TicketedStockChunks.Storage storage(SavedWorldStart owner,Path root)throws IOException{
        var settings=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(
                root.resolve("data/minecraft/world_gen_settings.dat"))).tag();
        return owner.openStockChunkStorage(DIM,(CompoundTag)settings.children().get("data"),TICKS,FreshStockLighting::project);
    }

    private static byte[] read(Path folder,ChunkPos at)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){
            return file.read(at).orElseThrow();
        }
    }
}
