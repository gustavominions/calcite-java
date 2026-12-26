package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** Native four-slot current campfire save and its actual stock FULL Items update projection. */
public final class StockCampfireLoadedFieldsTest {
    private static final String DIM="minecraft:overworld",ID="minecraft:campfire";
    private static final ChunkPos A=new ChunkPos(138,138),B=new ChunkPos(145,138),C=new ChunkPos(150,138);
    private static final int SY=4,Y=72;
    private static final IntTag MARKER=new IntTag(417);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final TicketedStockChunks.Generate NO_GENERATION=p->{throw new AssertionError("unexpected generation");};
    private static final ListTag EMPTY=new ListTag(0,List.of());
    private static final BlockPos EDIT=new BlockPos(A.x()*16+1,Y,A.z()*16+7);
    private static int block(String name){return REG.blockStates().decode(new StringTag(name));}
    private static int campfire(String name){
        return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),
                "properties",new CompoundTag(Map.of("lit",new StringTag("false"))))));
    }
    private static CompoundTag stack(Tag slot,String id,Tag count){
        var f=new LinkedHashMap<String,Tag>();if(slot!=null)f.put("Slot",slot);
        if(count!=null)f.put("count",count);f.put("id",new StringTag(id));return new CompoundTag(f);
    }
    private static CompoundTag canonical(int slot,String id,int count){
        return stack(new ByteTag((byte)slot),"minecraft:"+id,new IntTag(count));
    }
    private static ListTag items(CompoundTag...stacks){return new ListTag(stacks.length==0?0:10,List.of(stacks));}
    private static IntArrayTag a(int...v){return new IntArrayTag(v);}
    private static final IntArrayTag ZEROS=a(0,0,0,0);
    private static final ListTag ALIASES=items(stack(new LongTag(3),"beef",new IntTag(2)),
            stack(new FloatTag(1.9f),"cod",new IntTag(1)),stack(new ByteTag((byte)1),"porkchop",new IntTag(1)),
            stack(null,"potato",null),stack(new ByteTag((byte)4),"salmon",new IntTag(7)),stack(new ByteTag((byte)-1),"beef",null));
    private static final ListTag ALIASES_NATIVE=items(canonical(0,"potato",1),canonical(1,"porkchop",1),canonical(3,"beef",2));
    private static final ListTag SINGLE=items(canonical(2,"cod",1));
    private record Case(String block,Tag items,Tag time,Tag total,Tag wantItems,Tag wantTime,Tag wantTotal){}
    private static final List<Case> CASES=List.of(
            new Case("campfire",ALIASES,a(5,-1),a(70,80,90,100,110),ALIASES_NATIVE,a(5,-1,0,0),a(70,80,90,100)),
            new Case("soul_campfire",null,null,null,EMPTY,ZEROS,ZEROS),
            new Case("campfire",EMPTY,a(),a(),EMPTY,ZEROS,ZEROS),
            new Case("soul_campfire",SINGLE,a(1,2,3,4),a(10,20,30,40),SINGLE,a(1,2,3,4),a(10,20,30,40)),
            new Case("campfire",items(stack(new ByteTag((byte)4),"beef",null)),a(Integer.MIN_VALUE,7,Integer.MAX_VALUE,1,2),null,
                    EMPTY,a(Integer.MIN_VALUE,7,Integer.MAX_VALUE,1),ZEROS),
            new Case("soul_campfire",items(stack(new LongTag(2),"cod",new IntTag(1))),null,a(3),SINGLE,ZEROS,a(3,0,0,0)),
            new Case("campfire",SINGLE,a(1,2,3),a(4,5,6,7,8),SINGLE,a(1,2,3,0),a(4,5,6,7)),
            new Case("soul_campfire",items(stack(new ByteTag((byte)-1),"beef",null)),a(1),a(2),EMPTY,a(1,0,0,0),a(2,0,0,0)));
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable r){r.run();}public void shutdown(){}public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return false;}
    }
    private static CompoundTag row(ChunkPos at,int x,int z,Tag items,Tag time,Tag total){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag(ID));
        f.put("x",new IntTag(at.x()*16+x));f.put("y",new IntTag(Y));f.put("z",new IntTag(at.z()*16+z));
        f.put("keepPacked",new ByteTag((byte)0));f.put("fixture:row",MARKER);
        if(items!=null)f.put("Items",items);if(time!=null)f.put("CookingTimes",time);if(total!=null)f.put("CookingTotalTimes",total);
        return new CompoundTag(f);
    }
    private static CompoundTag set(CompoundTag row,String key,Tag value){
        var f=new LinkedHashMap<>(row.children());f.put(key,value);return new CompoundTag(f);
    }
    private static ChunkNbtDocument body(ChunkPos at,RuntimePalette palette,List<Tag> rows){
        var section=ChunkSectionNbt.create(SY).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),palette);
        var tags=new LinkedHashMap<>(section.tag().children());tags.put("fixture:section",MARKER);
        var doc=ChunkNbtDocument.createFull(at,-4).withSection(new ChunkSectionNbt(new CompoundTag(tags)));
        var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));f.put("fixture:root",MARKER);
        f.put("block_entities",new ListTag(10,rows));return doc.withTag(new CompoundTag(f));
    }
    private static ChunkNbtDocument known(ChunkPos at){
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
        var rows=new ArrayList<Tag>();
        for(int i=0;i<CASES.size();i++){
            var c=CASES.get(i);int x=1+2*i;
            palette.set(x,8,1,campfire(c.block()));rows.add(row(at,x,1,c.items(),c.time(),c.total()));
        }
        palette.set(1,8,7,block("minecraft:stone"));
        // Preserve unrelated registered block entity's position and projection order.
        palette.set(5,8,7,block("minecraft:barrel"));
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:barrel"));
        f.put("x",new IntTag(at.x()*16+5));f.put("y",new IntTag(Y));f.put("z",new IntTag(at.z()*16+7));f.put("Items",EMPTY);
        rows.add(3,new CompoundTag(f));
        return body(at,palette,rows);
    }
    private static ChunkNbtDocument controls(){
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
        for(int x=1;x<=13;x+=2){palette.set(x,8,1,campfire("campfire"));palette.set(x,8,3,campfire("soul_campfire"));}
        palette.set(1,8,1,block("minecraft:stone"));
        var rows=new ArrayList<Tag>();
        rows.add(row(B,1,1,ALIASES,a(1),a(2))); // not a block-entity owner
        rows.add(row(B,3,1,ALIASES,a(1),a(2)));rows.add(row(B,3,1,EMPTY,a(3),a(4))); // duplicate
        rows.add(set(row(B,5,1,ALIASES,a(1),a(2)),"keepPacked",new ByteTag((byte)1)));
        rows.add(set(row(B,7,1,ALIASES,a(1),a(2)),"LootTable",new StringTag("qa:container")));
        rows.add(row(B,9,1,ALIASES,new StringTag("wrong"),a(2)));
        rows.add(row(B,11,1,ALIASES,a(1),new ListTag(3,List.of(new IntTag(2)))));
        rows.add(row(B,13,1,new StringTag("wrong Items"),a(1),a(2)));
        rows.add(row(B,1,3,items(stack(new ByteTag((byte)1),"fixture:unknown",new IntTag(2))),a(1),a(2)));
        rows.add(row(B,3,3,items(set(canonical(1,"beef",1),"components",new CompoundTag(Map.of("fixture:item",MARKER)))),a(1),a(2)));
        rows.add(set(row(B,5,3,ALIASES,a(1),a(2)),"x",new LongTag(B.x()*16+5)));
        rows.add(set(row(B,7,3,ALIASES,a(1),a(2)),"components",new CompoundTag(Map.of("fixture:block",MARKER))));
        rows.add(set(row(B,9,3,ALIASES,a(1),a(2)),"id",new StringTag("minecraft:barrel")));
        rows.add(set(row(B,11,3,ALIASES,a(1),a(2)),"CustomName",new StringTag("opaque")));
        rows.add(set(row(B,13,3,ALIASES,a(1),a(2)),"lock",new CompoundTag(Map.of("items",new StringTag("minecraft:stone")))));
        return body(B,palette,rows);
    }
    private static byte[] raw(Path folder,ChunkPos at)throws IOException{
        try(var region=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){return region.read(at).orElseThrow();}
    }
    private static void write(Path folder,ChunkNbtDocument doc)throws IOException{
        var at=doc.position();try(var region=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){
            doc.writeTo(region,AnvilCompression.DEFLATE,1);
        }
    }
    private static void verify(ChunkNbtDocument doc,String edit){
        assert MARKER.equals(doc.tag().children().get("fixture:root"));
        assert MARKER.equals(doc.section(SY).orElseThrow().tag().children().get("fixture:section"));
        var rows=((ListTag)doc.tag().children().get("block_entities")).elements();
        assert rows.size()==CASES.size()+1;
        var palette=doc.section(SY).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()).orElseThrow();
        for(int i=0;i<CASES.size();i++){
            var c=CASES.get(i);int x=1+2*i;
            var actual=(CompoundTag)rows.get(i<3?i:i+1);var want=row(A,x,1,c.wantItems(),c.wantTime(),c.wantTotal());
            assert actual.equals(want):"campfire "+i+": "+actual;
            // Preserve the source field order; append only fields that had been omitted.
            var order=new ArrayList<>(row(A,x,1,c.items(),c.time(),c.total()).children().keySet());
            for(String key:List.of("Items","CookingTimes","CookingTotalTimes"))if(!order.contains(key))order.add(key);
            assert new ArrayList<>(actual.children().keySet()).equals(order):actual;
            assert palette.get(x,8,1)==campfire(c.block());
        }
        var other=(CompoundTag)rows.get(3);assert new StringTag("minecraft:barrel").equals(other.children().get("id"));
        assert palette.get(1,8,7)==block(edit);
    }
    private static void verifyPacket(ChunkPacket packet,ChunkNbtDocument doc){
        var rows=((ListTag)doc.tag().children().get("block_entities")).elements();
        assert packet.blockEntities().size()==rows.size();
        for(int i=0;i<rows.size();i++){
            var want=FreshStockLighting.project(doc.position(),(CompoundTag)rows.get(i)).orElseThrow();
            assert packet.blockEntities().get(i).equals(want):"packet "+i+": "+packet.blockEntities().get(i);
        }
    }
    private static void add(ChunkDistanceManager graph,ChunkPos p){
        graph.addTicket(p.pack(),new Ticket(Type.PREGEN,33));while(graph.update()){}
    }
    private static void withdraw(ChunkDistanceManager graph,ChunkPos p){
        graph.removeTicket(p.pack(),Type.PREGEN,33);while(graph.update()){}
    }
    private static ChunkNbtDocument foreign(ChunkNbtDocument doc){
        var f=new LinkedHashMap<>(doc.tag().children());f.put("fixture:foreign",new IntTag(7));return doc.withTag(new CompoundTag(f));
    }
    public static void main(String[] args)throws Exception{
        var tmp=Files.createTempDirectory("stock-campfire-loaded-fields");
        try{
            var root=Files.createDirectory(tmp.resolve("world"));var logs=Files.createDirectory(tmp.resolve("logs"));
            SavedWorldStartTest.setUp(root);var folder=root.resolve("dimensions/minecraft/overworld/region");
            var original=known(A);var untouched=controls();var stale=known(C);write(folder,original);write(folder,untouched);write(folder,stale);
            var path=folder.resolve(A.regionFilename());var log=logs.resolve("journal-1.bin");
            byte[] before,after,afterB;var changed=foreign(stale);
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                var initial=Files.readAllBytes(path);var oldLog=Files.readAllBytes(log);
                var preview=SavedChunkFeed.decodeStock(original,BOUNDS);var loaded=storage.load(A).orElseThrow();
                assert Arrays.equals(loaded.document().bytes(),original.bytes())&&Arrays.equals(preview.originalDocument().bytes(),original.bytes());
                assert Arrays.equals(untouched.bytes(),storage.load(B).orElseThrow().document().bytes());
                assert Arrays.equals(initial,Files.readAllBytes(path))&&Arrays.equals(oldLog,Files.readAllBytes(log));
                var proto=new LinkedHashMap<>(original.tag().children());proto.put("status",new StringTag("minecraft:spawn"));
                assert SavedPendingBlockEntity.normalizeActive(original.withTag(new CompoundTag(proto)),preview.world()).isEmpty();
                var graph=new ChunkDistanceManager();
                try(var chunks=new TicketedStockChunks(graph,storage,NO_GENERATION,new Immediate(),true,TICKS,()->1280L,BOUNDS,p->{},e->{})){
                    add(graph,C);assert chunks.advance(C,true)&&chunks.ready(C).isEmpty();withdraw(graph,C);chunks.reap();
                    assert Arrays.equals(stale.bytes(),raw(folder,C))&&Arrays.equals(oldLog,Files.readAllBytes(log));
                }
                var source=storage.load(C).orElseThrow().document();
                var planned=SavedPendingBlockEntity.normalizeActive(source,SavedChunkFeed.decodeStock(source,BOUNDS).world()).orElseThrow();
                write(folder,changed);
                try{storage.save(C,source,planned,new java.util.concurrent.atomic.AtomicBoolean(true));throw new AssertionError("stale campfire plan saved");}
                catch(IOException expected){assert expected.getMessage().contains("changed after loading"):expected;}
                assert Arrays.equals(changed.bytes(),raw(folder,C))&&Arrays.equals(oldLog,Files.readAllBytes(log));
                before=Files.readAllBytes(path);var time=new AtomicLong(1280);
                try(var level=new TicketedStockLevel(1,1,storage,NO_GENERATION,new Immediate(),true,TICKS,time::get,BOUNDS)){
                    owner.rescueTick(1280);
                    level.restoreTickets(List.of(new TicketSavedData.Restored(A,new Ticket(Type.PREGEN,33)),
                            new TicketSavedData.Restored(B,new Ticket(Type.PREGEN,33))));
                    TicketedStockReadinessTest.install(level,A);assert !level.blocksTicking(A)&&!level.entitiesTicking(A);
                    var active=level.full(A).orElseThrow();verify(active.document(),"minecraft:stone");verifyPacket(active.packet(),active.document());
                    var committed=ChunkNbtDocument.read(raw(folder,A));verify(committed,"minecraft:stone");
                    assert !loaded.packet().blockEntities().equals(active.packet().blockEntities());
                    assert loaded.packet().blockEntities().get(3).equals(active.packet().blockEntities().get(3));
                    assert committed.tag().children().get("LastUpdate").equals(new LongTag(1280));
                    StockRegionPassTest.verifyCheckpoint(log,List.of(committed));
                    TicketedStockReadinessTest.install(level,B);assert !level.blocksTicking(B);
                    afterB=raw(folder,B);
                    assert ChunkNbtDocument.read(afterB).tag().children().get("block_entities").equals(untouched.tag().children().get("block_entities"));
                    var live=new LivePlayWorld(level,true,published->{});
                    time.set(1281);owner.rescueTick(1281);assert live.replace(EDIT,block("minecraft:glass")).isPresent();
                    var edited=ChunkNbtDocument.read(raw(folder,A));verify(edited,"minecraft:glass");
                    assert edited.tag().children().get("LastUpdate").equals(new LongTag(1281));
                    after=edited.bytes();StockRegionPassTest.verifyCheckpoint(log,List.of(edited));
                }
                assert Arrays.equals(afterB,raw(folder,B))&&Arrays.equals(changed.bytes(),raw(folder,C));
            }
            Files.write(path,before);
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                assert Arrays.equals(after,raw(folder,A))&&Arrays.equals(afterB,raw(folder,B))&&Arrays.equals(changed.bytes(),raw(folder,C));
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                var preview=storage.load(A).orElseThrow();verify(preview.document(),"minecraft:glass");verifyPacket(preview.packet(),preview.document());
                var oldLog=Files.readAllBytes(log);
                try(var level=new TicketedStockLevel(1,1,storage,NO_GENERATION,new Immediate(),true,TICKS,()->1282L,BOUNDS)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(A,new Ticket(Type.PREGEN,33))));
                    TicketedStockReadinessTest.install(level,A);assert !level.blocksTicking(A);
                    verifyPacket(level.full(A).orElseThrow().packet(),level.full(A).orElseThrow().document());
                }
                assert Arrays.equals(after,raw(folder,A))&&Arrays.equals(oldLog,Files.readAllBytes(log));
            }
            System.out.println("stock campfire loaded fields: 8 matching stock campfire/soul cases, 15 untouched controls, four-slot arrays and native Items, actual ordered public packet and FULL journal/cold proof; no cooking activation");
        }finally{try(var walk=Files.walk(tmp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
