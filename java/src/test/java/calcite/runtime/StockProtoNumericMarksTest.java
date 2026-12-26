package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Current native numeric short postprocess marks on actual existing LIGHT/SPAWN promotion. */
public final class StockProtoNumericMarksTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos A=new ChunkPos(138,138),B=new ChunkPos(145,138);
    private static final int X=A.x()*16,Z=A.z()*16,FLOATING=0x666,HELD=0x869;
    private static final IntTag EXTRA=new IntTag(371);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final TicketedStockChunks.Generate NO_GENERATION=pos->{throw new AssertionError("saved column generated: "+pos);};
    private static int block(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static final class Immediate extends AbstractExecutorService{
        private boolean shutdown;
        public void execute(Runnable r){if(shutdown)throw new RejectedExecutionException();r.run();}
        public void shutdown(){shutdown=true;}
        public List<Runnable> shutdownNow(){shutdown=true;return List.of();}
        public boolean isShutdown(){return shutdown;}
        public boolean isTerminated(){return shutdown;}
        public boolean awaitTermination(long t,TimeUnit u){return shutdown;}
    }
    private static ListTag offsets(int type,Tag...items){return new ListTag(type,List.of(items));}
    private static ListTag marks(boolean canonical){
        var rows=new ArrayList<Tag>(Collections.nCopies(24,new ListTag(0,List.of())));
        rows.set(4,offsets(2,new ShortTag((short)0x321)));
        rows.set(5,canonical?offsets(2,new ShortTag((short)0x12)):offsets(1,new ByteTag((byte)0x12)));
        rows.set(6,canonical?offsets(2,new ShortTag((short)0x345)):offsets(6,new DoubleTag(0x345+0.99)));
        rows.set(7,canonical?offsets(2,new ShortTag((short)0x456)):offsets(4,new LongTag(0x456+65536L*65537)));
        rows.set(8,canonical?offsets(2,new ShortTag((short)FLOATING),new ShortTag((short)FLOATING),new ShortTag((short)HELD)):
                offsets(3,new IntTag(FLOATING),new IntTag(65536+FLOATING),new IntTag(HELD)));
        rows.set(9,canonical?offsets(2,new ShortTag((short)0x678)):offsets(5,new FloatTag(0x678+0.75f)));
        return new ListTag(9,rows);
    }
    private static ListTag oneBad(ListTag row){
        var rows=new ArrayList<>(marks(false).elements());rows.set(9,row);return new ListTag(9,rows);
    }
    private static ChunkNbtDocument body(ChunkPos at,String status,boolean populated){
        var doc=ChunkNbtDocument.createFull(at,-4);
        if(populated){
            int[] stoneOffsets={0x321,0x12,0x345,0x456,0x678};int[] sections={0,1,2,3,5};
            for(int i=0;i<sections.length;i++){
                var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
                int p=stoneOffsets[i];
                palette.set(p&15,p>>4&15,p>>8&15,block("stone"));
                doc=doc.withSection(ChunkSectionNbt.create(sections[i]).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),palette));
            }
            var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
            palette.set(6,6,6,block("torch"));palette.set(9,6,8,block("torch"));palette.set(9,5,8,block("stone"));
            var section=ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),palette);
            var tags=new LinkedHashMap<>(section.tag().children());tags.put("fixture:section",EXTRA);
            doc=doc.withSection(new ChunkSectionNbt(new CompoundTag(tags)));
        }
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("status",new StringTag("minecraft:"+status));
        fields.put("isLightOn",new ByteTag((byte)1));fields.put("fixture:root",EXTRA);
        if(populated)fields.put("PostProcessing",marks(false));
        return doc.withTag(new CompoundTag(fields));
    }
    private static ChunkNbtDocument setMarks(ChunkNbtDocument doc,Tag value){
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("PostProcessing",value);return doc.withTag(new CompoundTag(fields));
    }
    private static byte[] read(Path folder,ChunkPos at)throws IOException{
        try(var region=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){return region.read(at).orElseThrow();}
    }
    private static void put(Path folder,ChunkNbtDocument doc)throws IOException{
        var at=doc.position();try(var region=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){
            doc.writeTo(region,AnvilCompression.DEFLATE,1);
        }
    }
    private static void marked(ChunkNbtDocument doc){
        assert doc.status().orElseThrow().equals("minecraft:full");
        assert doc.tag().children().get("PostProcessing").equals(marks(true)):doc.tag().children().get("PostProcessing");
        assert doc.tag().children().get("fixture:root").equals(EXTRA);
        assert doc.section(4).orElseThrow().tag().children().get("fixture:section").equals(EXTRA);
        var palette=doc.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()).orElseThrow();
        assert palette.get(6,6,6)==block("torch")&&palette.get(9,6,8)==block("torch");
    }
    private static void cleared(ChunkNbtDocument doc){
        assert doc.status().orElseThrow().equals("minecraft:full")&&!SavedPostProcessing.hasMarks(doc);
        assert ((ListTag)doc.tag().children().get("PostProcessing")).elements().size()==24;
        assert doc.tag().children().get("fixture:root").equals(EXTRA);
        assert doc.section(4).orElseThrow().tag().children().get("fixture:section").equals(EXTRA);
        var palette=doc.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()).orElseThrow();
        assert palette.get(6,6,6)==block("air")&&palette.get(9,6,8)==block("torch");
    }
    private static void refusal(TicketedStockChunks.Storage storage,Path folder,ChunkNbtDocument invalid)throws Exception{
        var at=invalid.position();
        assert storage.borderProbe().orElseThrow().inspect(at)==TicketedStockChunks.BorderSlot.OCCUPIED:at;
        try{
            var read=storage.readForTicket(at,new AtomicBoolean(true),NO_GENERATION,null);
            throw new AssertionError("unsupported saved mark admitted: "+at+" "+read);
        }catch(IOException expected){}
        assert Arrays.equals(read(folder,at),invalid.bytes());
    }
    public static void main(String[] args)throws Exception{
        var scratch=Files.createTempDirectory("stock-proto-short-marks");
        try{
            var root=Files.createDirectory(scratch.resolve("world"));var logs=Files.createDirectory(scratch.resolve("logs"));
            SavedWorldStartTest.setUp(root);var folder=root.resolve("dimensions/minecraft/overworld/region");
            var spawn=body(A,"spawn",true);var initialFields=new LinkedHashMap<>(spawn.tag().children());
            initialFields.remove("isLightOn"); // force the actual existing halo light step
            var initialA=spawn.withTag(new CompoundTag(initialFields));var initialB=body(B,"light",true);
            put(folder,initialA);put(folder,initialB);
            var tickets=new ArrayList<TicketSavedData.Restored>();
            for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++){
                var at=new ChunkPos(A.x()+x,A.z()+z);
                if(!at.equals(A))put(folder,body(at,"full",false));
                tickets.add(new TicketSavedData.Restored(at,new Ticket(Type.PREGEN,33)));
            }
            var invalid=new ArrayList<ChunkNbtDocument>();
            int id=146;
            invalid.add(setMarks(body(new ChunkPos(id++,138),"spawn",true),oneBad(offsets(3,new IntTag(4096)))));
            invalid.add(setMarks(body(new ChunkPos(id++,138),"spawn",true),oneBad(offsets(4,new LongTag(65535)))));
            invalid.add(setMarks(body(new ChunkPos(id++,138),"spawn",true),oneBad(offsets(5,new FloatTag(Float.NaN)))));
            invalid.add(setMarks(body(new ChunkPos(id++,138),"spawn",true),oneBad(offsets(8,new StringTag("not a short")))));
            var tooMany=new ArrayList<>(marks(false).elements());tooMany.add(new ListTag(0,List.of()));
            invalid.add(setMarks(body(new ChunkPos(id++,138),"spawn",true),new ListTag(9,tooMany)));
            // Numeric marks do not expand the delayed decoration/feature path.
            var features=body(new ChunkPos(id++,138),"features",true);
            var unlitFields=new LinkedHashMap<>(features.tag().children());unlitFields.remove("isLightOn");
            invalid.add(features.withTag(new CompoundTag(unlitFields)));
            // Native short conversion does not authorize unsupported live shape work.
            var wet=body(new ChunkPos(id,138),"spawn",true);
            var section=wet.section(5).orElseThrow();var palette=section.palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()).orElseThrow();
            palette.set(8,7,6,block("water"));
            invalid.add(wet.withSection(section.withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),palette)));
            for(var doc:invalid)put(folder,doc);
            var region=folder.resolve(A.regionFilename());byte[] before,afterA,afterB;
            Map<ChunkPos,byte[]> afterSlots=new LinkedHashMap<>();
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                var preLog=Files.readAllBytes(logs.resolve("journal-1.bin"));
                var border=storage.borderProbe().orElseThrow().inspect(A);
                assert border instanceof TicketedStockChunks.SavedSpawn:"numeric saved SPAWN remained occupied";
                var held=(TicketedStockChunks.SavedSpawn)border;
                assert Arrays.equals(held.document().bytes(),initialA.bytes());
                var heldB=(TicketedStockChunks.SavedBorder)storage.borderProbe().orElseThrow().inspect(B);
                assert Arrays.equals(heldB.document().bytes(),initialB.bytes());
                assert Arrays.equals(initialA.bytes(),read(folder,A))&&Arrays.equals(initialB.bytes(),read(folder,B));
                var revoked=(TicketedStockChunks.SavedRead.Loaded)storage.readForTicket(A,new AtomicBoolean(false),NO_GENERATION,held);
                assert revoked.body().isEmpty();
                for(var doc:invalid)refusal(storage,folder,doc);
                // A held level-34 source is not authority over a different
                // physical before-image at real level-33 promotion.
                var changed=setMarks(initialA,oneBad(offsets(3,new IntTag(-1))));put(folder,changed);
                try{storage.readForTicket(A,new AtomicBoolean(true),NO_GENERATION,held);throw new AssertionError("stale held source published");}
                catch(IOException expected){}
                assert Arrays.equals(changed.bytes(),read(folder,A));
                put(folder,initialA);
                before=Files.readAllBytes(region);assert Arrays.equals(preLog,Files.readAllBytes(logs.resolve("journal-1.bin")));
                owner.rescueTick(100);
                var promoted=(TicketedStockChunks.SavedRead.Loaded)storage.readForTicket(A,new AtomicBoolean(true),NO_GENERATION,held);
                var provisional=promoted.body().orElseThrow().document();marked(provisional);
                assert !provisional.tag().children().containsKey("isLightOn");
                assert Arrays.equals(initialA.bytes(),read(folder,A))&&Arrays.equals(preLog,Files.readAllBytes(logs.resolve("journal-1.bin")));
                assert SavedPostProcessing.prepare(initialA,SavedChunkFeed.decodeStockForLighting(provisional,BOUNDS).world()).isEmpty():
                        "strict raw numeric mark decoder was widened";
                owner.rescueTick(101);
                var light=(TicketedStockChunks.SavedRead.Loaded)storage.readForTicket(B,new AtomicBoolean(true),NO_GENERATION,heldB);
                var committedB=ChunkNbtDocument.read(read(folder,B));marked(committedB);marked(light.body().orElseThrow().document());
                StockRegionPassTest.verifyCheckpoint(logs.resolve("journal-1.bin"),List.of(committedB));
                afterB=committedB.bytes();
                try(var level=new TicketedStockLevel(1,1,storage,NO_GENERATION,new Immediate(),true,TICKS,()->102L,BOUNDS)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(A,new Ticket(Type.PREGEN,33))));
                    TicketedStockReadinessTest.install(level,A);
                    level.restoreTickets(tickets);
                    for(var ticket:tickets)if(!level.available(ticket.position())){
                        level.startWork(ticket.position(),true);level.startWork(ticket.position(),false);
                        assert level.available(ticket.position()):ticket.position();
                    }
                    assert level.available(A)&&!level.blocksTicking(A);
                    assert level.light(new BlockPos(X+6,70,Z+6),false)==14;
                    assert level.light(new BlockPos(X+9,70,Z+8),false)==14;
                    assert level.block(new BlockPos(X+6,70,Z+6)).orElseThrow()==block("torch");
                    assert level.block(new BlockPos(X+9,70,Z+8)).orElseThrow()==block("torch");
                    var actualFull=ChunkNbtDocument.read(read(folder,A));marked(actualFull);
                    assert new ByteTag((byte)1).equals(actualFull.tag().children().get("isLightOn"));
                    StockRegionPassTest.verifyCheckpoint(logs.resolve("journal-1.bin"),List.of(actualFull));
                    owner.rescueTick(102);
                    level.restoreTickets(List.of(new TicketSavedData.Restored(A,new Ticket(Type.ENDER_PEARL,32))));
                    assert level.blocksTicking(A);
                    var consumed=ChunkNbtDocument.read(read(folder,A));cleared(consumed);
                    assert level.block(new BlockPos(X+6,70,Z+6)).orElseThrow()==block("air");
                    assert level.block(new BlockPos(X+9,70,Z+8)).orElseThrow()==block("torch");
                    assert level.light(new BlockPos(X+6,70,Z+6),false)==9:level.light(new BlockPos(X+6,70,Z+6),false);
                    assert level.light(new BlockPos(X+9,70,Z+8),false)==14;
                    afterA=consumed.bytes();
                    StockRegionPassTest.verifyCheckpoint(logs.resolve("journal-1.bin"),List.of(consumed));
                }
                for(var ticket:tickets)afterSlots.put(ticket.position(),read(folder,ticket.position()));
                for(var doc:invalid)assert Arrays.equals(doc.bytes(),read(folder,doc.position()));
                assert Arrays.equals(afterB,read(folder,B));
            }
            Files.write(region,before); // actual cold header rollback, recovery replays canonical promotion/edit
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                assert Arrays.equals(afterA,read(folder,A))&&Arrays.equals(afterB,read(folder,B));
                cleared(storage.load(A).orElseThrow().document());marked(storage.load(B).orElseThrow().document());
                for(var row:afterSlots.entrySet())assert Arrays.equals(row.getValue(),read(folder,row.getKey()));
                for(var doc:invalid)assert Arrays.equals(doc.bytes(),read(folder,doc.position()));
            }
            System.out.println("stock LIGHT/SPAWN native short marks: six numeric types incl wrap/floor and duplicate; raw border receipt and revoked/stale/7 strict refusals; actual promotion+shape/light+clear journal and cold replay");
        }finally{try(var paths=Files.walk(scratch)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
