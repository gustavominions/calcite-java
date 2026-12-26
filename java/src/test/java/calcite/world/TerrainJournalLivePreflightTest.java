package calcite.world;

import calcite.runtime.TicketedStockChunks.Storage;
import calcite.runtime.TicketedStockChunks.Storage.SaveRequest;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** No live writer may append a terrain after-image the native cold record
 * validator cannot accept. Test actual stock storage and Anvil files. */
public final class TerrainJournalLivePreflightTest {
    private static final String DIM="minecraft:overworld",FOLDER="dimensions/minecraft/overworld";
    private static final ChunkPos A=new ChunkPos(0,0),B=new ChunkPos(1,0),NEW=new ChunkPos(128,128);
    private static Storage storage(SavedWorldStart owner,Path root)throws IOException{
        var settings=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(
                root.resolve("data/minecraft/world_gen_settings.dat"))).tag();
        return owner.openStockChunkStorage(DIM,(CompoundTag)settings.children().get("data"),SavedChunkTicks.stockOwner(),FreshStockLighting::project);
    }
    private static ChunkNbtDocument timed(ChunkNbtDocument doc,Tag time){
        var fields=new LinkedHashMap<>(doc.tag().children());
        if(time==null)fields.remove("LastUpdate");else fields.put("LastUpdate",time);
        return doc.withTag(new CompoundTag(fields));
    }
    private static SaveRequest cut(ChunkNbtDocument doc,Tag time){
        return new SaveRequest(doc.position(),doc,timed(doc,time),new AtomicBoolean(true));
    }
    private static byte[] raw(Path region,ChunkPos at)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(region,at.regionX(),at.regionZ())){return file.read(at).orElseThrow();}
    }
    private static void unchanged(Path file,byte[] before)throws IOException{
        assert Arrays.equals(Files.readAllBytes(file),before):file;
    }
    @FunctionalInterface private interface Checked{void run()throws Exception;}
    private static void refusal(Checked call)throws Exception{
        try{call.run();throw new AssertionError("unjournalable terrain accepted");}
        catch(IOException expected){assert expected.getMessage().contains("LastUpdate"):expected;}
    }
    private static CompoundTag pig(){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:pig"),"UUID",new IntArrayTag(new int[]{1,2,3,4}),
                "Pos",new ListTag(6,List.of(new DoubleTag(NEW.x()*16+8.5),new DoubleTag(64),new DoubleTag(NEW.z()*16+8.5)))));
    }
    private static FreshStockLighting.Generated generated(Tag time,CompoundTag entity)throws IOException{
        var fields=new LinkedHashMap<>(ChunkNbtDocument.createFull(NEW,-4).tag().children());
        fields.put("isLightOn",new ByteTag((byte)1));var doc=timed(ChunkNbtDocument.createFull(NEW,-4).withTag(new CompoundTag(fields)),time);
        var decoded=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(-64,24,true));
        var full=new FreshStockLighting.Full(decoded.packet(),new SavedChunkTicks.Queues(List.of(),List.of()),doc);
        return new FreshStockLighting.Generated(full,doc,List.of(entity),Map.of());
    }
    public static void main(String[]args)throws Exception{
        var scratch=Files.createTempDirectory("terrain-journal-live-preflight");
        try{
            var root=Files.createDirectory(scratch.resolve("world"));var logs=Files.createDirectory(scratch.resolve("logs"));
            SavedWorldStartTest.setUp(root);
            var region=root.resolve(FOLDER+"/region");var entities=root.resolve(FOLDER+"/entities");
            var physical=region.resolve(A.regionFilename());var newTerrain=region.resolve(NEW.regionFilename());var newEntities=entities.resolve(NEW.regionFilename());
            var log=logs.resolve("journal-1.bin");byte[] oldRegion=Files.readAllBytes(physical);
            var entity=pig();byte[] wantedA,wantedB,wantedNew;
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var disk=storage(owner,root);owner.rescueTick(20);
                var a=disk.load(A).orElseThrow().document();var b=disk.load(B).orElseThrow().document();
                var oldLog=Files.readAllBytes(log);
                for(Tag value:Arrays.<Tag>asList(null,new IntTag(20),new DoubleTag(20))){
                    var bad=cut(a,value);
                    refusal(()->disk.save(A,bad.expected(),bad.updated(),bad.permit()));
                    unchanged(physical,oldRegion);unchanged(log,oldLog);
                }
                var validA=cut(a,new LongTag(21));var badB=cut(b,new IntTag(22));
                assert disk.stageOrdinaryRegion(List.of(validA,badB)).isEmpty();
                assert !disk.saveOrdinaryRegion(List.of(validA,badB));
                unchanged(physical,oldRegion);unchanged(log,oldLog);
                // A matching, valid retry is still eligible; the preflight
                // did not fence, modify a sidecar, or consume the owner.
                var validB=cut(b,new LongTag(22));
                assert disk.saveOrdinaryRegion(List.of(validB,validA));
                wantedA=validA.updated().bytes();wantedB=validB.updated().bytes();
                assert Arrays.equals(raw(region,A),wantedA)&&Arrays.equals(raw(region,B),wantedB);
                StockRegionPassTest.verifyCheckpoint(log,List.of(validB.updated(),validA.updated()));
                byte[] groupLog=Files.readAllBytes(log);
                var invalid=generated(new FloatTag(23),entity);
                refusal(()->disk.publishIfAbsent(NEW,invalid,new AtomicBoolean(true)));
                assert Files.notExists(newTerrain)&&Files.notExists(newEntities);
                unchanged(log,groupLog);
                var valid=generated(new LongTag(24),entity);
                assert disk.publishIfAbsent(NEW,valid,new AtomicBoolean(true)).isPresent();
                wantedNew=valid.document().bytes();assert Arrays.equals(raw(region,NEW),wantedNew);
                var paired=RescueJournalFrames.read(Files.readAllBytes(log));
                assert paired.problem()==null&&paired.torn()==0&&paired.batches().size()==2;
                var last=paired.batches().getLast().records();
                assert last.size()==2&&last.getFirst().key().equals(FOLDER+"/region/c.128.128.chunk")
                        &&last.getFirst().tick()==24&&last.getLast().key().equals(FOLDER+"/entities/c.128.128.chunk");
                assert owner.stockEntityStorage(DIM).read(NEW).entities().equals(List.of(entity));
            }
            // Fault cut: only the valid grouped and paired records survive.
            Files.write(physical,oldRegion);Files.delete(newTerrain);Files.delete(newEntities);
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                assert Arrays.equals(raw(region,A),wantedA)&&Arrays.equals(raw(region,B),wantedB)&&Arrays.equals(raw(region,NEW),wantedNew);
                storage(owner,root);
                assert owner.stockEntityStorage(DIM).read(NEW).entities().equals(List.of(entity));
            }
            // Nonjournaled raw API is not silently canonicalized by this guard.
            try(var owner=SavedWorldStart.open(root)){
                var disk=storage(owner,root);var before=disk.load(A).orElseThrow().document();var after=timed(before,new IntTag(88));
                disk.save(A,before,after,new AtomicBoolean(true));
                assert Arrays.equals(raw(region,A),after.bytes());
            }
            System.out.println("terrain journal live preflight: 3 clean typed refusals, grouped fallback, coupled generated retry, exact ordered frames and cold terrain/entity recovery");
        }finally{try(var walk=Files.walk(scratch)){for(var path:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
    }
}
