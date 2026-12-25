package calcite.world;

import calcite.runtime.TicketedStockChunks;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.LongTag;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** A retained journal must describe the current drained owner, not an older valid disk image. */
public final class RescueCheckpointImageTest {
    private static final ChunkPos AT=new ChunkPos(0,0), NEIGHBOR=new ChunkPos(1,0);
    private static final String DIM="minecraft:overworld", FOLDER="dimensions/minecraft/overworld/region";
    private static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
    public static void main(String[] args)throws Exception{
        var scratch=Files.createTempDirectory("rescue-checkpoint-image");
        try{
            var root=Files.createDirectory(scratch.resolve("world"));
            var journals=Files.createDirectory(scratch.resolve("journals"));
            SavedWorldStartTest.setUp(root);
            var folder=root.resolve(FOLDER);var path=folder.resolve(AT.regionFilename());
            byte[] neighbor=read(folder,NEIGHBOR),wanted;
            try(var owner=SavedWorldStart.openWithRescueJournal(root,journals,"world",1)){
                var settings=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(
                        root.resolve("data/minecraft/world_gen_settings.dat"))).tag();
                var disk=owner.openStockChunkStorage(DIM,(CompoundTag)settings.children().get("data"),
                        SavedChunkTicks.stockOwner(),FreshStockLighting::project);
                var before=disk.load(AT).orElseThrow().document();
                var first=timed(before,1000);
                disk.save(AT,before,first,new AtomicBoolean(true));
                byte[] oldLog=Files.readAllBytes(journals.resolve("journal-2.bin"));
                byte[] oldRegion=Files.readAllBytes(path);
                // Find a different legitimate time whose ordinary deflate stream has the same size.
                // No fabricated journal record: the owner generates and syncs both journal images.
                int length=AnvilCompression.DEFLATE.compress(first.bytes()).length;
                ChunkNbtDocument second=null;
                for(long tick=1001;tick<1200;tick++){
                    var candidate=timed(first,tick);
                    if(AnvilCompression.DEFLATE.compress(candidate.bytes()).length==length){second=candidate;break;}
                }
                check(second!=null,"no same-length successor");
                var prior=disk.load(AT).orElseThrow().document();
                disk.save(AT,prior,second,new AtomicBoolean(true));
                var active=journals.resolve("journal-3.bin");
                byte[] newLog=Files.readAllBytes(active),newRegion=Files.readAllBytes(path);
                check(oldLog.length==newLog.length,"compaction images differ in extent");
                check(!Arrays.equals(oldLog,newLog),"expected distinct journal images");
                wanted=second.bytes();
                check(Arrays.equals(wanted,read(folder,AT)),"second save was not published");

                // Model stale durable bytes from an earlier valid generation, with the same length.
                // The world and journal are disposable; never modify an actual player's save.
                Files.write(active,oldLog);
                Files.write(path,oldRegion);
                refuses(owner,"old exact journal image");
                check(Arrays.equals(oldLog,Files.readAllBytes(active))&&Arrays.equals(oldRegion,Files.readAllBytes(path)),
                        "refusal changed stale bytes");
                // Model a stale complete body while the current (same-width) header is visible.
                // All old frame CRCs remain valid and world still matches the older record.
                int headerSize=RescueJournalWriter.start(RescueJournalFrames.read(newLog).header()).length;
                check(headerSize==RescueJournalWriter.start(RescueJournalFrames.read(oldLog).header()).length,
                        "header extent changed");
                byte[] mixed=oldLog.clone();
                System.arraycopy(newLog,0,mixed,0,headerSize);
                Files.write(active,mixed);
                var decoded=RescueJournalFrames.read(mixed);
                check(decoded.problem()==null&&decoded.torn()==0,"stale body must be valid");
                refuses(owner,"old valid body under current header");
                check(Arrays.equals(mixed,Files.readAllBytes(active))&&Arrays.equals(oldRegion,Files.readAllBytes(path)),
                        "refusal changed stale body or world");

                // Restore both captured correct images and verify ordinary checkpoint remains usable.
                Files.write(active,newLog);
                Files.write(path,newRegion);
                check(owner.checkpointDrainedRescue(),"unchanged current checkpoint refused");
                check(!Files.exists(active),"healthy journal not retired");
                check(Arrays.equals(wanted,read(folder,AT))&&Arrays.equals(neighbor,read(folder,NEIGHBOR)),
                        "healthy checkpoint changed terrain");
            }
            try(var reopened=SavedWorldStart.openWithRescueJournal(root,journals,"world",1)){
                check(Arrays.equals(wanted,read(folder,AT))&&Arrays.equals(neighbor,read(folder,NEIGHBOR)),
                        "terrain or neighbor changed on reopen");
            }
            System.out.println("RescueCheckpointImageTest: 2 valid stale-image refusals, normal exact retirement and real cold reopen");
        }finally{try(var walk=Files.walk(scratch)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    private static ChunkNbtDocument timed(ChunkNbtDocument source,long tick){
        var fields=new LinkedHashMap<>(source.tag().children());fields.put("LastUpdate",new LongTag(tick));
        return source.withTag(new CompoundTag(fields));
    }
    private static byte[] read(Path folder,ChunkPos at)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){
            return file.read(at).orElseThrow();
        }
    }
    private static void refuses(SavedWorldStart owner,String label)throws IOException{
        try{if(owner.checkpointDrainedRescue())throw new AssertionError(label+" was retired as current");}
        catch(IOException expected){
            check(expected.getMessage().contains("journal"),"wrong refusal: "+expected);
            return;
        }
        throw new AssertionError(label+" did not identify the changed journal");
    }
}
