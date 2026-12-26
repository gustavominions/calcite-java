package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets.*;
import calcite.game.FlowingFluid.Direction;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** Native saved lectern Page clamp for already canonical supported books and its existing analog owner. */
public final class StockLecternLoadedPageTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos A=new ChunkPos(138,138),B=new ChunkPos(145,138),C=new ChunkPos(150,138);
    private static final int SY=4,Y=72;
    private static final IntTag MARKER=new IntTag(461);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final TicketedStockChunks.Generate NO_GENERATION=p->{throw new AssertionError("unexpected generation");};
    private static final BlockPos EDIT=new BlockPos(A.x()*16+1,Y,A.z()*16+7);
    private static final String WRITABLE="minecraft:writable_book_content",WRITTEN="minecraft:written_book_content";
    private static int block(String name){return REG.blockStates().decode(new StringTag(name));}
    private static int lectern(boolean book){
        return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:lectern"),
                "properties",new CompoundTag(Map.of("has_book",new StringTag(Boolean.toString(book)),"powered",new StringTag("false"))))));
    }
    private static Map<String,Tag> fields(Object... pairs){
        var f=new LinkedHashMap<String,Tag>();for(int i=0;i<pairs.length;i+=2)f.put((String)pairs[i],(Tag)pairs[i+1]);return f;
    }
    private static Tag i(int v){return new IntTag(v);}
    private static Tag b(int v){return new ByteTag((byte)v);}
    private static CompoundTag book(String id,CompoundTag components){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:"+id));f.put("count",i(1));
        if(components!=null)f.put("components",components);
        return new CompoundTag(f);
    }
    private static ListTag pages(int n,boolean canonical){
        var rows=new ArrayList<Tag>();for(int i=0;i<n;i++){
            Tag text=new StringTag("fixture page "+i);rows.add(canonical?new CompoundTag(Map.of("raw",text)):text);
        }
        return new ListTag(n==0?0:canonical?10:8,rows);
    }
    private static final CompoundTag WRITABLE_FIVE=book("writable_book",new CompoundTag(Map.of(WRITABLE,
            new CompoundTag(Map.of("pages",pages(5,true))))));
    private static final CompoundTag WRITTEN_THREE=book("written_book",new CompoundTag(Map.of(WRITTEN,
            new CompoundTag(fields("title",new CompoundTag(Map.of("raw",new StringTag("fixture title"))),
                    "author",new StringTag("fixture author"),"pages",pages(3,true))))));
    private static final CompoundTag EMPTY=book("writable_book",null);
    private static final CompoundTag REMOVED=book("writable_book",new CompoundTag(Map.of("!"+WRITABLE,new CompoundTag(Map.of()))));
    private record Case(CompoundTag book,Tag page,Tag expected,int signal){}
    private static final List<Case> CASES=List.of(
            new Case(WRITABLE_FIVE,new ShortTag((short)2),i(2),8),
            new Case(WRITABLE_FIVE,new LongTag(4294967300L),i(4),15),
            new Case(WRITABLE_FIVE,new FloatTag(-1.25f),i(0),1),
            new Case(WRITABLE_FIVE,new DoubleTag(99.75),i(4),15),
            new Case(WRITABLE_FIVE,null,i(0),1),
            new Case(WRITTEN_THREE,new FloatTag(1.9f),i(1),8),
            new Case(WRITTEN_THREE,new ShortTag((short)-1),i(0),1),
            new Case(EMPTY,i(99),i(0),15),
            new Case(REMOVED,i(3),i(0),14),
            new Case(null,new LongTag(77),null,0),
            new Case(null,null,null,0),
            new Case(WRITABLE_FIVE,i(3),i(3),11));
    private static int x(int n){return 1+2*(n%8);}
    private static int z(int n){return 1+2*(n/8);}
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable r){r.run();}public void shutdown(){}public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return false;}
    }
    private static CompoundTag row(ChunkPos at,int x,int z,Tag book,Tag page){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:lectern"));
        f.put("x",i(at.x()*16+x));f.put("y",i(Y));f.put("z",i(at.z()*16+z));f.put("keepPacked",b(0));
        f.put("fixture:row",MARKER);if(book!=null)f.put("Book",book);if(page!=null)f.put("Page",page);
        return new CompoundTag(f);
    }
    private static CompoundTag set(CompoundTag row,String key,Tag value){
        var f=new LinkedHashMap<>(row.children());f.put(key,value);return new CompoundTag(f);
    }
    private static ChunkNbtDocument body(ChunkPos at,RuntimePalette palette,List<Tag> rows){
        var section=ChunkSectionNbt.create(SY).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),palette);
        var tags=new LinkedHashMap<>(section.tag().children());tags.put("fixture:section",MARKER);
        var doc=ChunkNbtDocument.createFull(at,-4).withSection(new ChunkSectionNbt(new CompoundTag(tags)));
        var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",b(1));f.put("fixture:root",MARKER);
        f.put("block_entities",new ListTag(10,rows));return doc.withTag(new CompoundTag(f));
    }
    private static ChunkNbtDocument known(ChunkPos at){
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
        var rows=new ArrayList<Tag>();for(int n=0;n<CASES.size();n++){
            var c=CASES.get(n);palette.set(x(n),8,z(n),lectern(c.book()!=null));rows.add(row(at,x(n),z(n),c.book(),c.page()));
        }
        palette.set(1,8,7,block("minecraft:stone"));return body(at,palette,rows);
    }
    private static ChunkNbtDocument controls(){
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
        for(int x=1;x<=15;x+=2){palette.set(x,8,1,lectern(true));palette.set(x,8,3,lectern(true));}
        palette.set(1,8,1,block("minecraft:stone"));palette.set(9,8,1,lectern(false));
        var rows=new ArrayList<Tag>();var alias=new ShortTag((short)2);
        rows.add(row(B,1,1,WRITABLE_FIVE,alias));
        rows.add(row(B,3,1,WRITABLE_FIVE,alias));rows.add(row(B,3,1,WRITTEN_THREE,alias));
        rows.add(set(row(B,5,1,WRITABLE_FIVE,alias),"keepPacked",b(1)));
        rows.add(row(B,7,1,null,alias)); // has_book state mismatch
        rows.add(row(B,9,1,WRITABLE_FIVE,alias)); // has_book false
        rows.add(row(B,11,1,WRITABLE_FIVE,new StringTag("wrong")));
        rows.add(row(B,13,1,WRITABLE_FIVE,new DoubleTag(Double.NaN)));
        rows.add(row(B,15,1,new StringTag("wrong book"),alias));
        rows.add(row(B,1,3,book("stone",null),alias));
        rows.add(row(B,3,3,book("writable_book",new CompoundTag(Map.of(WRITABLE,new CompoundTag(Map.of("pages",pages(5,false)))))),alias));
        rows.add(row(B,5,3,book("written_book",new CompoundTag(Map.of(WRITTEN,new CompoundTag(Map.of("pages",pages(3,true)))))),alias));
        rows.add(row(B,7,3,book("writable_book",new CompoundTag(Map.of("fixture:unknown_component",MARKER))),alias));
        rows.add(set(row(B,9,3,WRITABLE_FIVE,alias),"x",new LongTag(B.x()*16+9)));
        rows.add(set(row(B,11,3,WRITABLE_FIVE,alias),"components",new CompoundTag(Map.of("fixture:block",MARKER))));
        rows.add(set(row(B,13,3,WRITABLE_FIVE,alias),"LootTable",new StringTag("qa:container")));
        rows.add(set(row(B,15,3,WRITABLE_FIVE,alias),"id",new StringTag("minecraft:comparator")));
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
    private static void verify(ChunkNbtDocument doc,String edit)throws IOException{
        assert MARKER.equals(doc.tag().children().get("fixture:root"));
        assert MARKER.equals(doc.section(SY).orElseThrow().tag().children().get("fixture:section"));
        var rows=((ListTag)doc.tag().children().get("block_entities")).elements();assert rows.size()==CASES.size();
        var palette=doc.section(SY).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()).orElseThrow();
        for(int n=0;n<CASES.size();n++){
            var c=CASES.get(n);var actual=(CompoundTag)rows.get(n);var want=row(A,x(n),z(n),c.book(),c.expected());
            assert actual.equals(want):"lectern "+n+": "+actual;
            assert new ArrayList<>(actual.children().keySet()).equals(new ArrayList<>(want.children().keySet())):actual;
            if(c.book()!=null)assert Arrays.equals(NbtCodec.writeNetwork(actual.children().get("Book")),
                    NbtCodec.writeNetwork(c.book())):"book bytes "+n;
            assert palette.get(x(n),8,z(n))==lectern(c.book()!=null);
        }
        assert palette.get(1,8,7)==block(edit);
    }
    private static int kind(String name){return REG.blockType(REG.blockStates().decode(new StringTag(name)));}
    private static void signals(LivePlayWorld world)throws IOException{
        var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int limit){throw new AssertionError("unexpected fluid");}
            public void event(BlockPos p,int id,int data){}
            public void sound(BlockPos p,String id){}
            public void blockChanged(BlockPos p){}
        },new Random(7),1,2,false,false,false);
        var blocks=new LiveBlockUpdates(world,StockLecternLoadedPageTest::kind,fluids,64);
        var analog=new LiveAnalogOutputs(world,blocks::name,blocks::prop,blocks::conductor);
        for(int n=0;n<CASES.size();n++){
            var p=new BlockPos(A.x()*16+x(n),Y,A.z()*16+z(n));int s=world.state(p).orElseThrow();
            assert analog.output(p,s,Direction.NORTH).orElseThrow()==CASES.get(n).signal():"lectern signal "+n;
            assert blocks.weak(s,p,Direction.NORTH,true)==0&&blocks.strong(s,p,Direction.UP,true)==0;
        }
    }
    private static ChunkNbtDocument foreign(ChunkNbtDocument doc){
        var f=new LinkedHashMap<>(doc.tag().children());f.put("fixture:foreign",i(7));return doc.withTag(new CompoundTag(f));
    }
    public static void main(String[] args)throws Exception{
        var tmp=Files.createTempDirectory("stock-lectern-loaded-page");
        try{
            var root=Files.createDirectory(tmp.resolve("world"));var logs=Files.createDirectory(tmp.resolve("logs"));
            SavedWorldStartTest.setUp(root);var folder=root.resolve("dimensions/minecraft/overworld/region");
            var original=known(A);var untouched=controls();var stale=known(C);write(folder,original);write(folder,untouched);write(folder,stale);
            var path=folder.resolve(A.regionFilename());var log=logs.resolve("journal-1.bin");byte[] before,after,afterB;var changed=foreign(stale);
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
                try(var chunks=new TicketedStockChunks(graph,storage,NO_GENERATION,new Immediate(),true,TICKS,()->1310L,BOUNDS,p->{},e->{})){
                    graph.addTicket(C.pack(),new Ticket(Type.PREGEN,33));while(graph.update()){}
                    assert chunks.advance(C,true)&&chunks.ready(C).isEmpty();graph.removeTicket(C.pack(),Type.PREGEN,33);while(graph.update()){}chunks.reap();
                    assert Arrays.equals(stale.bytes(),raw(folder,C))&&Arrays.equals(oldLog,Files.readAllBytes(log));
                }
                var source=storage.load(C).orElseThrow().document();
                var planned=SavedPendingBlockEntity.normalizeActive(source,SavedChunkFeed.decodeStock(source,BOUNDS).world()).orElseThrow();
                write(folder,changed);
                try{storage.save(C,source,planned,new java.util.concurrent.atomic.AtomicBoolean(true));throw new AssertionError("stale lectern page plan saved");}
                catch(IOException expected){assert expected.getMessage().contains("changed after loading"):expected;}
                assert Arrays.equals(changed.bytes(),raw(folder,C))&&Arrays.equals(oldLog,Files.readAllBytes(log));
                before=Files.readAllBytes(path);var time=new AtomicLong(1310);
                try(var level=new TicketedStockLevel(1,1,storage,NO_GENERATION,new Immediate(),true,TICKS,time::get,BOUNDS)){
                    owner.rescueTick(1310);level.restoreTickets(List.of(new TicketSavedData.Restored(A,new Ticket(Type.PREGEN,33)),
                            new TicketSavedData.Restored(B,new Ticket(Type.PREGEN,33))));
                    TicketedStockReadinessTest.install(level,A);assert !level.blocksTicking(A)&&!level.entitiesTicking(A);
                    var active=level.full(A).orElseThrow();verify(active.document(),"minecraft:stone");
                    var committed=ChunkNbtDocument.read(raw(folder,A));verify(committed,"minecraft:stone");
                    assert loaded.packet().blockEntities().equals(active.packet().blockEntities());
                    assert committed.tag().children().get("LastUpdate").equals(new LongTag(1310));
                    StockRegionPassTest.verifyCheckpoint(log,List.of(committed));
                    TicketedStockReadinessTest.install(level,B);assert !level.blocksTicking(B);
                    afterB=raw(folder,B);
                    assert ChunkNbtDocument.read(afterB).tag().children().get("block_entities").equals(untouched.tag().children().get("block_entities"));
                    var live=new LivePlayWorld(level,true,published->{});signals(live);
                    assert Arrays.equals(committed.bytes(),raw(folder,A));
                    time.set(1311);owner.rescueTick(1311);assert live.replace(EDIT,block("minecraft:glass")).isPresent();
                    var edited=ChunkNbtDocument.read(raw(folder,A));verify(edited,"minecraft:glass");
                    after=edited.bytes();StockRegionPassTest.verifyCheckpoint(log,List.of(edited));
                }
                assert Arrays.equals(afterB,raw(folder,B))&&Arrays.equals(changed.bytes(),raw(folder,C));
            }
            Files.write(path,before);
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                assert Arrays.equals(after,raw(folder,A))&&Arrays.equals(afterB,raw(folder,B))&&Arrays.equals(changed.bytes(),raw(folder,C));
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                verify(storage.load(A).orElseThrow().document(),"minecraft:glass");var oldLog=Files.readAllBytes(log);
                try(var level=new TicketedStockLevel(1,1,storage,NO_GENERATION,new Immediate(),true,TICKS,()->1312L,BOUNDS)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(A,new Ticket(Type.PREGEN,33))));
                    TicketedStockReadinessTest.install(level,A);assert !level.blocksTicking(A);
                    signals(new LivePlayWorld(level,true,published->{}));
                }
                assert Arrays.equals(after,raw(folder,A))&&Arrays.equals(oldLog,Files.readAllBytes(log));
            }
            System.out.println("stock lectern loaded page: 12 native canonical book/page cases, 17 preserved controls, exact book bytes and live analog, stable packet, physical withdrawal/stale/journal/cold; no book interaction");
        }finally{try(var walk=Files.walk(tmp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
