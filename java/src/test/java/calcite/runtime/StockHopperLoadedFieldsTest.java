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

/** Native plain hopper loaded fields on the actual first FULL publication, without hopper ticks. */
public final class StockHopperLoadedFieldsTest {
    private static final String DIM="minecraft:overworld",HOPPER="minecraft:hopper";
    private static final ChunkPos A=new ChunkPos(138,138),B=new ChunkPos(145,138),C=new ChunkPos(150,138);
    private static final int SY=4,Y=72;
    private static final IntTag EXTRA=new IntTag(373);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final TicketedStockChunks.Generate NO_GENERATION=p->{throw new AssertionError("unexpected generation");};
    private static final BlockPos EDIT=new BlockPos(A.x()*16+8,Y,A.z()*16+9);
    private static final ListTag EMPTY=new ListTag(0,List.of());
    private static int block(String name){return REG.blockStates().decode(new StringTag(name));}
    private static int disabledHopper(){return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag(HOPPER),
            "properties",new CompoundTag(Map.of("enabled",new StringTag("false"),"facing",new StringTag("down"))))));}
    private static CompoundTag stack(Tag slot,String id,Tag count){
        var fields=new LinkedHashMap<String,Tag>();if(slot!=null)fields.put("Slot",slot);
        if(count!=null)fields.put("count",count);
        fields.put("id",new StringTag(id));return new CompoundTag(fields);
    }
    private static CompoundTag canonical(int slot,String id,int count){
        return stack(new ByteTag((byte)slot),"minecraft:"+id,new IntTag(count));
    }
    private static ListTag items(CompoundTag...stacks){return new ListTag(stacks.length==0?0:10,List.of(stacks));}
    private record Case(int x,int z,Tag inputItems,Tag inputCooldown,ListTag resultItems,int resultCooldown){}
    private static final ListTag ALIASES=items(stack(new LongTag(4),"stone",new IntTag(2)),
            stack(new FloatTag(1.9f),"dirt",new IntTag(1)),stack(new ByteTag((byte)1),"glass",new IntTag(3)),
            stack(null,"apple",null),stack(new ByteTag((byte)5),"stick",new IntTag(7)),stack(new ByteTag((byte)-1),"torch",null));
    private static final List<Case> CASES=List.of(
            new Case(1,1,ALIASES,new FloatTag(7.9f),items(canonical(0,"apple",1),canonical(1,"glass",3),canonical(4,"stone",2)),7),
            new Case(3,1,EMPTY,new DoubleTag(-2.25),EMPTY,-3),
            new Case(5,1,items(stack(new LongTag(258),"minecraft:stone",new IntTag(2))),new LongTag(4294967303L),
                    items(canonical(2,"stone",2)),7),
            new Case(7,1,EMPTY,new ByteTag((byte)6),EMPTY,6),
            new Case(9,1,EMPTY,new ShortTag((short)129),EMPTY,129),
            new Case(11,1,EMPTY,new IntTag(14),EMPTY,14),
            new Case(13,1,items(stack(null,"stone",null)),null,items(canonical(0,"stone",1)),-1),
            new Case(1,3,null,new IntTag(-1),EMPTY,-1),
            new Case(3,3,null,null,EMPTY,-1),
            new Case(5,3,new ListTag(10,List.of()),new IntTag(1),EMPTY,1));
    private static final class Immediate extends AbstractExecutorService{
        private boolean shutdown;
        public void execute(Runnable r){if(shutdown)throw new RejectedExecutionException();r.run();}
        public void shutdown(){shutdown=true;}
        public List<Runnable> shutdownNow(){shutdown=true;return List.of();}
        public boolean isShutdown(){return shutdown;}
        public boolean isTerminated(){return shutdown;}
        public boolean awaitTermination(long t,TimeUnit u){return shutdown;}
    }
    private static CompoundTag row(ChunkPos at,int x,int z,Tag items,Tag cooldown){
        var fields=new LinkedHashMap<String,Tag>();fields.put("id",new StringTag(HOPPER));
        fields.put("x",new IntTag(at.x()*16+x));fields.put("y",new IntTag(Y));fields.put("z",new IntTag(at.z()*16+z));
        fields.put("keepPacked",new ByteTag((byte)0));fields.put("fixture:row",EXTRA);
        if(items!=null)fields.put("Items",items);if(cooldown!=null)fields.put("TransferCooldown",cooldown);
        return new CompoundTag(fields);
    }
    private static CompoundTag set(CompoundTag row,String key,Tag value){
        var fields=new LinkedHashMap<>(row.children());fields.put(key,value);return new CompoundTag(fields);
    }
    private static ChunkNbtDocument body(ChunkPos at,RuntimePalette palette,List<Tag> rows){
        var section=ChunkSectionNbt.create(SY).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),palette);
        var tags=new LinkedHashMap<>(section.tag().children());tags.put("fixture:section",EXTRA);
        var doc=ChunkNbtDocument.createFull(at,-4).withSection(new ChunkSectionNbt(new CompoundTag(tags)));
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));fields.put("fixture:root",EXTRA);
        fields.put("block_entities",new ListTag(10,rows));return doc.withTag(new CompoundTag(fields));
    }
    private static ChunkNbtDocument known(ChunkPos at){
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
        var rows=new ArrayList<Tag>();for(var c:CASES){
            palette.set(c.x(),Y&15,c.z(),disabledHopper());rows.add(row(at,c.x(),c.z(),c.inputItems(),c.inputCooldown()));
        }
        palette.set(8,Y&15,9,block("minecraft:stone"));return body(at,palette,rows);
    }
    private static ChunkNbtDocument controls(){
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
        for(int x=1;x<=13;x+=2){palette.set(x,8,1,disabledHopper());palette.set(x,8,3,disabledHopper());}
        palette.set(1,8,1,block("minecraft:stone"));
        var rows=new ArrayList<Tag>();Tag noncanonical=new FloatTag(7.9f);
        rows.add(row(B,1,1,ALIASES,noncanonical)); // mismatched block
        rows.add(row(B,3,1,ALIASES,noncanonical));rows.add(row(B,3,1,EMPTY,new DoubleTag(-2.25))); // duplicate
        rows.add(set(row(B,5,1,ALIASES,noncanonical),"keepPacked",new ByteTag((byte)1)));
        rows.add(set(row(B,7,1,ALIASES,noncanonical),"LootTable",new StringTag("minecraft:chests/simple_dungeon")));
        rows.add(set(row(B,9,1,ALIASES,noncanonical),"lock",new CompoundTag(Map.of("items",new StringTag("minecraft:stone")))));
        rows.add(row(B,11,1,items(stack(new ByteTag((byte)1),"fixture:unknown",new IntTag(2))),noncanonical));
        rows.add(row(B,13,1,EMPTY,new StringTag("bad")));
        rows.add(row(B,1,3,new StringTag("invalid Items"),noncanonical));
        rows.add(row(B,3,3,items(set(canonical(1,"stone",2),"components",new CompoundTag(Map.of("fixture:item",EXTRA)))),noncanonical));
        rows.add(row(B,5,3,EMPTY,new FloatTag(Float.NaN)));
        rows.add(set(row(B,7,3,ALIASES,noncanonical),"x",new LongTag(B.x()*16+7)));
        rows.add(set(row(B,9,3,ALIASES,noncanonical),"CustomName",new StringTag("unsupported")));
        rows.add(set(row(B,11,3,ALIASES,noncanonical),"components",new CompoundTag(Map.of("fixture:block",EXTRA))));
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
    private static void verify(ChunkNbtDocument doc,ChunkPos at,String edit){
        assert EXTRA.equals(doc.tag().children().get("fixture:root"));
        assert EXTRA.equals(doc.section(SY).orElseThrow().tag().children().get("fixture:section"));
        var rows=((ListTag)doc.tag().children().get("block_entities")).elements();
        assert rows.size()==CASES.size();
        var palette=doc.section(SY).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()).orElseThrow();
        for(int i=0;i<rows.size();i++){
            var c=CASES.get(i);var actual=(CompoundTag)rows.get(i);
            var expect=set(set(row(at,c.x(),c.z(),c.inputItems(),c.inputCooldown()),"Items",c.resultItems()),"TransferCooldown",new IntTag(c.resultCooldown()));
            assert actual.equals(expect):actual;
            assert new ArrayList<>(actual.children().keySet()).equals(new ArrayList<>(expect.children().keySet()));
            assert palette.get(c.x(),8,c.z())==disabledHopper();
        }
        assert palette.get(8,8,9)==block(edit);
    }
    private static ChunkNbtDocument foreign(ChunkNbtDocument doc){
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("fixture:foreign",new IntTag(7));return doc.withTag(new CompoundTag(fields));
    }
    private static void add(ChunkDistanceManager graph,ChunkPos p){
        graph.addTicket(p.pack(),new Ticket(Type.PREGEN,33));while(graph.update()){}
    }
    private static void withdraw(ChunkDistanceManager graph,ChunkPos p){
        graph.removeTicket(p.pack(),Type.PREGEN,33);while(graph.update()){}
    }
    public static void main(String[] args)throws Exception{
        var tmp=Files.createTempDirectory("stock-hopper-loaded-fields");
        try{
            var root=Files.createDirectory(tmp.resolve("world"));var logs=Files.createDirectory(tmp.resolve("logs"));
            SavedWorldStartTest.setUp(root);var folder=root.resolve("dimensions/minecraft/overworld/region");
            var original=known(A);var untouched=controls();var stale=known(C);write(folder,original);write(folder,untouched);write(folder,stale);
            var path=folder.resolve(A.regionFilename());byte[] before,after,afterB;
            var changed=foreign(stale);
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                var initial=Files.readAllBytes(path);var oldLog=Files.readAllBytes(logs.resolve("journal-1.bin"));
                var preview=SavedChunkFeed.decodeStock(original,BOUNDS);
                var loaded=storage.load(A).orElseThrow(); // chunk parse by itself is read-only, not active HopperBlockEntity.loadAdditional
                assert Arrays.equals(loaded.document().bytes(),original.bytes())&&Arrays.equals(preview.originalDocument().bytes(),original.bytes());
                assert Arrays.equals(untouched.bytes(),storage.load(B).orElseThrow().document().bytes());
                assert Arrays.equals(initial,Files.readAllBytes(path))&&Arrays.equals(oldLog,Files.readAllBytes(logs.resolve("journal-1.bin")));
                var protoFields=new LinkedHashMap<>(original.tag().children());protoFields.put("status",new StringTag("minecraft:spawn"));
                assert SavedPendingBlockEntity.normalizeActive(original.withTag(new CompoundTag(protoFields)),preview.world()).isEmpty();
                assert !SavedPendingBlockEntity.waiting(untouched):"hopper support expanded pending markers";
                // Actual withdrawn FULL permit leaves the physical source unnormalized.
                var graph=new ChunkDistanceManager();
                try(var chunks=new TicketedStockChunks(graph,storage,NO_GENERATION,new Immediate(),true,TICKS,()->1250L,BOUNDS,p->{},e->{})){
                    add(graph,C);assert chunks.advance(C,true)&&chunks.ready(C).isEmpty();
                    withdraw(graph,C);chunks.reap();
                    assert Arrays.equals(stale.bytes(),raw(folder,C))&&Arrays.equals(oldLog,Files.readAllBytes(logs.resolve("journal-1.bin")));
                }
                // The actual storage CAS must refuse a detached active metadata
                // plan when its physical before-image has been replaced.
                var source=storage.load(C).orElseThrow().document();
                var planned=SavedPendingBlockEntity.normalizeActive(source,SavedChunkFeed.decodeStock(source,BOUNDS).world()).orElseThrow();
                write(folder,changed);
                try{storage.save(C,source,planned,new java.util.concurrent.atomic.AtomicBoolean(true));
                    throw new AssertionError("stale active hopper plan published");}
                catch(IOException expected){assert expected.getMessage().contains("changed after loading"):expected;}
                assert Arrays.equals(changed.bytes(),raw(folder,C))&&Arrays.equals(oldLog,Files.readAllBytes(logs.resolve("journal-1.bin")));
                before=Files.readAllBytes(path);
                var time=new AtomicLong(1250);
                try(var level=new TicketedStockLevel(1,1,storage,NO_GENERATION,new Immediate(),true,TICKS,time::get,BOUNDS)){
                    owner.rescueTick(1250);
                    level.restoreTickets(List.of(new TicketSavedData.Restored(A,new Ticket(Type.PREGEN,33)),
                            new TicketSavedData.Restored(B,new Ticket(Type.PREGEN,33))));
                    TicketedStockReadinessTest.install(level,A);
                    assert !level.blocksTicking(A)&&!level.entitiesTicking(A);
                    var active=level.full(A).orElseThrow();verify(active.document(),A,"minecraft:stone");
                    var committed=ChunkNbtDocument.read(raw(folder,A));verify(committed,A,"minecraft:stone");
                    assert committed.tag().children().get("LastUpdate").equals(new LongTag(1250));
                    assert loaded.packet().blockEntities().equals(active.packet().blockEntities()); // no inventory projection added
                    StockRegionPassTest.verifyCheckpoint(logs.resolve("journal-1.bin"),List.of(committed));
                    TicketedStockReadinessTest.install(level,B);
                    assert !level.blocksTicking(B);
                    afterB=raw(folder,B);
                    var controlBody=ChunkNbtDocument.read(afterB);
                    assert controlBody.tag().children().get("block_entities").equals(untouched.tag().children().get("block_entities"));
                    if(!Arrays.equals(untouched.bytes(),afterB))
                        StockRegionPassTest.verifyCheckpoint(logs.resolve("journal-1.bin"),List.of(controlBody));
                    var live=new LivePlayWorld(level,true,published->{});
                    for(var c:CASES){
                        var p=new BlockPos(A.x()*16+c.x(),Y,A.z()*16+c.z());
                        var row=live.blockEntity(p).orElseThrow().children();
                        assert c.resultItems().equals(row.get("Items"))&&new IntTag(c.resultCooldown()).equals(row.get("TransferCooldown"));
                    }
                    time.set(1251);owner.rescueTick(1251);
                    live.replace(EDIT,block("minecraft:glass"));
                    var edited=ChunkNbtDocument.read(raw(folder,A));verify(edited,A,"minecraft:glass");
                    assert edited.tag().children().get("LastUpdate").equals(new LongTag(1251));
                    after=edited.bytes();StockRegionPassTest.verifyCheckpoint(logs.resolve("journal-1.bin"),List.of(edited));
                }
                assert Arrays.equals(afterB,raw(folder,B))&&Arrays.equals(changed.bytes(),raw(folder,C));
            }
            Files.write(path,before);
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                assert Arrays.equals(after,raw(folder,A))&&Arrays.equals(afterB,raw(folder,B))&&Arrays.equals(changed.bytes(),raw(folder,C));
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                verify(storage.load(A).orElseThrow().document(),A,"minecraft:glass");
                var oldLog=Files.readAllBytes(logs.resolve("journal-1.bin"));
                try(var level=new TicketedStockLevel(1,1,storage,NO_GENERATION,new Immediate(),true,TICKS,()->1252L,BOUNDS)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(A,new Ticket(Type.PREGEN,33))));
                    TicketedStockReadinessTest.install(level,A);assert !level.blocksTicking(A);
                }
                assert Arrays.equals(after,raw(folder,A))&&Arrays.equals(oldLog,Files.readAllBytes(logs.resolve("journal-1.bin")));
            }
            System.out.println("stock hopper loaded fields: 10 native plain cases, 14 untouched controls, actual FULL pre-publication save and withdrawal/stale refusal, packet stable, ordinary edit + cold journal replay, no hopper ticking or transfers");
        }finally{try(var walk=Files.walk(tmp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
