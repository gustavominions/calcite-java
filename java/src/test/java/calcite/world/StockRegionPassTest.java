package calcite.world;

import calcite.runtime.TicketedStockChunks.Storage;
import calcite.runtime.TicketedStockChunks.Storage.SaveRequest;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** A stock region save receipt writes nothing before acceptance. Its journal
 * contains the exact ordered physical after-images, even on a cold restart. */
public final class StockRegionPassTest {
    private static final String FOLDER="dimensions/minecraft/overworld/region";
    private static final ChunkPos A=new ChunkPos(0,0), B=new ChunkPos(1,0), C=new ChunkPos(2,0);
    private static ChunkNbtDocument time(ChunkNbtDocument source,long tick){
        var fields=new LinkedHashMap<>(source.tag().children());
        fields.put("LastUpdate",new LongTag(tick));fields.put("InhabitedTime",new LongTag(tick+1000));
        return source.withTag(new CompoundTag(fields));
    }
    private static SaveRequest edit(Storage disk,ChunkPos pos,long tick)throws Exception{
        var doc=disk.load(pos).orElseThrow().document();
        return new SaveRequest(pos,doc,time(doc,tick),new AtomicBoolean(true));
    }
    private static byte[] read(Path folder,ChunkPos pos)throws IOException{
        try(var f=AnvilRegionFile.openReadOnly(folder,pos.regionX(),pos.regionZ())){return f.read(pos).orElseThrow();}
    }
    private static Storage storage(SavedWorldStart owner,Path root)throws IOException{
        var settings=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(
                root.resolve("data/minecraft/world_gen_settings.dat"))).tag();
        return owner.openStockChunkStorage("minecraft:overworld",(CompoundTag)settings.children().get("data"),
                SavedChunkTicks.stockOwner(),FreshStockLighting::project);
    }
    @FunctionalInterface private interface Checked {void run()throws Exception;}
    private static void refused(Checked operation)throws Exception{
        try{operation.run();throw new AssertionError("stale receipt accepted");}
        catch(IOException|IllegalStateException expected){}
    }
    private static void images(Path log,long tick,SaveRequest... edits)throws IOException{
        var decoded=RescueJournalFrames.read(Files.readAllBytes(log));assert decoded.torn()==0&&decoded.problem()==null;
        var frame=decoded.batches().getLast();assert frame.records().size()==edits.length&&frame.tick()==tick;
        for(int i=0;i<edits.length;i++){
            var edit=edits[i];var at=edit.position();var row=frame.records().get(i);
            assert row.key().equals(FOLDER+"/c."+at.x()+"."+at.z()+".chunk");
            assert row.tick()==((LongTag)edit.updated().tag().children().get("LastUpdate")).value();
            byte[] bytes=row.payload();assert ByteBuffer.wrap(bytes).getInt()==bytes.length-4&&bytes[4]==2;
            assert Arrays.equals(AnvilCompression.DEFLATE.decompress(Arrays.copyOfRange(bytes,5,bytes.length)),edit.updated().bytes());
        }
    }
    // The simulation-level test drives this via MultiDimension.checkpointChunks, not the stage API.
    public static void verifyCheckpoint(Path log,List<ChunkNbtDocument> documents)throws Exception{
        var file=RescueJournalFrames.read(Files.readAllBytes(log));assert file.problem()==null&&file.torn()==0;
        int matched=0;
        for(var batch:file.batches()){
            if(batch.records().size()!=documents.size())continue;
            int i=0;
            for(var document:documents){
                var pos=document.position();var r=batch.records().get(i);
                if(!r.key().equals(FOLDER+"/c."+pos.x()+"."+pos.z()+".chunk"))break;
                var packed=r.payload();
                if(!Arrays.equals(AnvilCompression.DEFLATE.decompress(Arrays.copyOfRange(packed,5,packed.length)),document.bytes()))break;
                i++;
            }
            if(i==documents.size())matched++;
        }
        assert matched==1:"expected one multi-slot owner journal frame, saw "+matched;
    }
    public static void main(String[] args)throws Exception{
        var tmp=Files.createTempDirectory("stock-region-pass");
        try{
            var root=Files.createDirectory(tmp.resolve("world"));var logs=Files.createDirectory(tmp.resolve("logs"));
            SavedWorldStartTest.setUp(root);var folder=root.resolve(FOLDER);var path=folder.resolve(A.regionFilename());
            var log=logs.resolve("journal-1.bin");byte[] oldRegion=Files.readAllBytes(path),unchanged=read(folder,C);
            SaveRequest a,b;Storage.RegionWrite closed;
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20);
                var lane=Executors.newSingleThreadExecutor()){
                var disk=storage(owner,root);a=edit(disk,A,17);b=edit(disk,B,19);var cut=new ArrayList<>(List.of(b,a));
                var preLog=Files.readAllBytes(log);owner.rescueTick(29);
                var inactive=disk.stageOrdinaryRegion(cut).orElseThrow();
                assert !owner.checkpointDrainedRescue();
                assert Arrays.equals(oldRegion,Files.readAllBytes(path))&&Arrays.equals(preLog,Files.readAllBytes(log));
                refused(()->disk.stageOrdinaryRegion(cut));
                a.permit().set(false);refused(inactive::publish);
                assert Arrays.equals(oldRegion,Files.readAllBytes(path))&&Arrays.equals(preLog,Files.readAllBytes(log));
                a.permit().set(true);
                var stale=disk.stageOrdinaryRegion(cut).orElseThrow();
                try(var region=AnvilRegionFile.open(folder,0,0,true)){
                    time(a.expected(),155).writeTo(region,AnvilCompression.DEFLATE,7);
                }
                var changed=Files.readAllBytes(path);refused(stale::publish);
                assert Arrays.equals(changed,Files.readAllBytes(path))&&Arrays.equals(preLog,Files.readAllBytes(log));
                Files.write(path,oldRegion); // simulate restoring the original disk cut
                var skipped=disk.stageOrdinaryRegion(cut).orElseThrow();skipped.close();refused(skipped::publish);
                refused(()->disk.stageOrdinaryRegion(List.of(a,a)));
                var other=edit(disk,new ChunkPos(-1,0),11);refused(()->disk.stageOrdinaryRegion(List.of(a,other)));
                var fields=new LinkedHashMap<>(a.expected().tag().children());fields.put("test_extra",new IntTag(4));
                var coupled=new SaveRequest(A,a.expected(),a.expected().withTag(new CompoundTag(fields)),a.permit());
                assert disk.stageOrdinaryRegion(List.of(b,coupled)).isEmpty();
                var superseded=disk.stageOrdinaryRegion(cut).orElseThrow();var c=edit(disk,C,71);
                disk.save(C,c.expected(),c.updated(),c.permit());unchanged=c.updated().bytes();
                var afterC=Files.readAllBytes(log);refused(superseded::publish);
                assert Arrays.equals(a.expected().bytes(),read(folder,A))&&Arrays.equals(b.expected().bytes(),read(folder,B))
                        &&Arrays.equals(afterC,Files.readAllBytes(log));
                var ready=disk.stageOrdinaryRegion(cut).orElseThrow();cut.clear();owner.rescueTick(57);
                lane.submit(()->{ready.publish();return null;}).get();refused(ready::publish);
                assert Arrays.equals(read(folder,A),a.updated().bytes())&&Arrays.equals(read(folder,B),b.updated().bytes())
                        &&Arrays.equals(read(folder,C),unchanged);
                images(log,29,b,a);
                closed=disk.stageOrdinaryRegion(List.of(edit(disk,A,91),edit(disk,B,95))).orElseThrow();
            }
            var kept=Files.readAllBytes(log);var saved=Files.readAllBytes(path);refused(closed::publish);closed.close();
            assert Arrays.equals(kept,Files.readAllBytes(log))&&Arrays.equals(saved,Files.readAllBytes(path));
            Files.write(path,oldRegion); // successful journal, but restore pre-header image before reopening
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var disk=storage(owner,root);
                assert Arrays.equals(disk.load(A).orElseThrow().document().bytes(),a.updated().bytes());
                assert Arrays.equals(disk.load(B).orElseThrow().document().bytes(),b.updated().bytes());
                assert Arrays.equals(disk.load(C).orElseThrow().document().bytes(),unchanged);
            }
            System.out.println("stock region pass: ordered worker commit, stale permit/disk/epoch/lease cuts, untouched journal on refusal, cold three-slot replay");
        }finally{try(var walk=Files.walk(tmp)){for(var path:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
    }
}
