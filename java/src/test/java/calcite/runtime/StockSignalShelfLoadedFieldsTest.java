package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets.*;
import calcite.game.FlowingFluid.Direction;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** Native plain comparator/bookshelf/shelf fields in actual FULL and public stock projections. */
public final class StockSignalShelfLoadedFieldsTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos A=new ChunkPos(138,138),B=new ChunkPos(145,138),C=new ChunkPos(150,138);
    private static final int SY=4,Y=72;
    private static final IntTag MARKER=new IntTag(457);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final TicketedStockChunks.Generate NO_GENERATION=p->{throw new AssertionError("unexpected generation");};
    private static final ListTag EMPTY=new ListTag(0,List.of());
    private static final BlockPos EDIT=new BlockPos(A.x()*16+1,Y,A.z()*16+7);
    private static int block(String name){return REG.blockStates().decode(new StringTag(name));}
    private static int state(String name){
        var props=name.equals("comparator")?Map.<String,Tag>of("powered",new StringTag("true"),"facing",new StringTag("north")):Map.<String,Tag>of();
        return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(props))));
    }
    private static Map<String,Tag> fields(Object... pairs){
        var f=new LinkedHashMap<String,Tag>();for(int i=0;i<pairs.length;i+=2)f.put((String)pairs[i],(Tag)pairs[i+1]);return f;
    }
    private static Tag i(int v){return new IntTag(v);}
    private static Tag b(int v){return new ByteTag((byte)v);}
    private static CompoundTag stack(Tag slot,String id,Tag count){
        var f=new LinkedHashMap<String,Tag>();if(slot!=null)f.put("Slot",slot);
        if(count!=null)f.put("count",count);f.put("id",new StringTag(id));return new CompoundTag(f);
    }
    private static CompoundTag canonical(int slot,String id,int count){return stack(b(slot),"minecraft:"+id,i(count));}
    private static ListTag items(CompoundTag...stacks){return new ListTag(stacks.length==0?0:10,List.of(stacks));}
    private static final ListTag BOOK_ALIASES=items(stack(new LongTag(5),"book",i(1)),
            stack(new FloatTag(2.9f),"book",i(1)),stack(new ByteTag((byte)2),"writable_book",i(1)),
            stack(null,"book",null),stack(new ByteTag((byte)6),"book",i(1)),stack(new ByteTag((byte)-1),"book",null));
    private static final ListTag BOOK_NATIVE=items(canonical(0,"book",1),canonical(2,"writable_book",1),canonical(5,"book",1));
    private static final ListTag SHELF_ALIASES=items(stack(new LongTag(2),"stone",i(1)),
            stack(new FloatTag(1.9f),"apple",i(2)),stack(new ByteTag((byte)1),"stick",i(1)),
            stack(null,"coal",null),stack(new ByteTag((byte)3),"stone",i(5)),stack(new ByteTag((byte)-1),"stone",null));
    private static final ListTag SHELF_NATIVE=items(canonical(0,"coal",1),canonical(1,"stick",1),canonical(2,"stone",1));
    private record Case(String block,String id,Map<String,Tag> input,Map<String,Tag> expected){}
    private static final List<Case> CASES=List.of(
            new Case("comparator","comparator",fields("OutputSignal",new FloatTag(12.75f)),fields("OutputSignal",i(12))),
            new Case("comparator","comparator",fields("OutputSignal",new LongTag(4294967303L)),fields("OutputSignal",i(7))),
            new Case("comparator","comparator",Map.of(),fields("OutputSignal",i(0))),
            new Case("comparator","comparator",fields("OutputSignal",new DoubleTag(-1.25)),fields("OutputSignal",i(-2))),
            new Case("chiseled_bookshelf","chiseled_bookshelf",fields("Items",BOOK_ALIASES,"last_interacted_slot",new FloatTag(4.9f)),
                    fields("Items",BOOK_NATIVE,"last_interacted_slot",i(4))),
            new Case("chiseled_bookshelf","chiseled_bookshelf",Map.of(),fields("Items",EMPTY,"last_interacted_slot",i(-1))),
            new Case("chiseled_bookshelf","chiseled_bookshelf",fields("Items",items(stack(new LongTag(5),"book",i(1))),"last_interacted_slot",new LongTag(4294967301L)),
                    fields("Items",items(canonical(5,"book",1)),"last_interacted_slot",i(5))),
            new Case("oak_shelf","shelf",fields("Items",SHELF_ALIASES,"align_items_to_bottom",new LongTag(256)),
                    fields("Items",SHELF_NATIVE,"align_items_to_bottom",b(0))),
            new Case("spruce_shelf","shelf",fields("Items",EMPTY,"align_items_to_bottom",new FloatTag(256.1f)),
                    fields("Items",EMPTY,"align_items_to_bottom",b(1))),
            new Case("bamboo_shelf","shelf",fields("align_items_to_bottom",new DoubleTag(.75)),
                    fields("Items",EMPTY,"align_items_to_bottom",b(0))),
            new Case("cherry_shelf","shelf",fields("Items",items(stack(new LongTag(1),"stone",i(1))),"align_items_to_bottom",new DoubleTag(-.1)),
                    fields("Items",items(canonical(1,"stone",1)),"align_items_to_bottom",b(1))),
            new Case("dark_oak_shelf","shelf",Map.of(),fields("Items",EMPTY,"align_items_to_bottom",b(0))));
    private static int x(int n){return 1+2*(n%8);}
    private static int z(int n){return 1+2*(n/8);}
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable r){r.run();}public void shutdown(){}public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return false;}
    }
    private static CompoundTag row(ChunkPos at,String id,int x,int z,Map<String,Tag> data){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:"+id));
        f.put("x",i(at.x()*16+x));f.put("y",i(Y));f.put("z",i(at.z()*16+z));f.put("keepPacked",b(0));
        f.put("fixture:row",MARKER);f.putAll(data);return new CompoundTag(f);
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
            var c=CASES.get(n);palette.set(x(n),8,z(n),state(c.block()));rows.add(row(at,c.id(),x(n),z(n),c.input()));
        }
        palette.set(1,8,7,block("minecraft:stone"));return body(at,palette,rows);
    }
    private static ChunkNbtDocument controls(){
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
        for(int x=1;x<=15;x+=2){palette.set(x,8,1,state("comparator"));palette.set(x,8,3,state("oak_shelf"));}
        palette.set(1,8,1,block("minecraft:stone"));palette.set(15,8,3,state("chiseled_bookshelf"));
        var rows=new ArrayList<Tag>();var comp=CASES.getFirst().input();var shelf=CASES.get(7).input();var book=CASES.get(4).input();
        rows.add(row(B,"comparator",1,1,comp));
        rows.add(row(B,"comparator",3,1,comp));rows.add(row(B,"comparator",3,1,Map.of()));
        rows.add(set(row(B,"comparator",5,1,comp),"keepPacked",b(1)));
        rows.add(set(row(B,"comparator",7,1,comp),"OutputSignal",new StringTag("wrong")));
        rows.add(set(row(B,"comparator",9,1,comp),"OutputSignal",new DoubleTag(Double.NaN)));
        rows.add(set(row(B,"comparator",11,1,comp),"x",new LongTag(B.x()*16+11)));
        rows.add(set(row(B,"comparator",13,1,comp),"components",new CompoundTag(Map.of("fixture:block",MARKER))));
        rows.add(row(B,"shelf",15,1,shelf)); // wrong actual block
        rows.add(set(row(B,"shelf",1,3,shelf),"align_items_to_bottom",new StringTag("wrong")));
        rows.add(set(row(B,"shelf",3,3,shelf),"align_items_to_bottom",new FloatTag(Float.POSITIVE_INFINITY)));
        rows.add(set(row(B,"shelf",5,3,shelf),"Items",items(stack(b(1),"fixture:unknown",i(1)))));
        rows.add(set(row(B,"shelf",7,3,shelf),"Items",items(set(canonical(1,"stone",1),"components",new CompoundTag(Map.of("fixture:item",MARKER))))));
        rows.add(set(row(B,"shelf",9,3,shelf),"LootTable",new StringTag("qa:container")));
        rows.add(set(row(B,"shelf",11,3,shelf),"lock",new CompoundTag(Map.of("items",new StringTag("minecraft:stone")))));
        rows.add(row(B,"chiseled_bookshelf",13,3,book));
        rows.add(set(row(B,"chiseled_bookshelf",15,3,book),"last_interacted_slot",new StringTag("wrong")));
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
        var rows=((ListTag)doc.tag().children().get("block_entities")).elements();assert rows.size()==CASES.size();
        var palette=doc.section(SY).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()).orElseThrow();
        for(int n=0;n<CASES.size();n++){
            var c=CASES.get(n);var actual=(CompoundTag)rows.get(n);var want=row(A,c.id(),x(n),z(n),c.expected());
            assert actual.equals(want):"signal shelf "+n+": "+actual;
            var order=new ArrayList<>(row(A,c.id(),x(n),z(n),c.input()).children().keySet());
            for(String key:c.expected().keySet())if(!order.contains(key))order.add(key);
            assert new ArrayList<>(actual.children().keySet()).equals(order):actual;
            assert palette.get(x(n),8,z(n))==state(c.block());
        }
        assert palette.get(1,8,7)==block(edit);
    }
    private static void verifyPacket(ChunkPacket packet,ChunkNbtDocument doc){
        var rows=((ListTag)doc.tag().children().get("block_entities")).elements();
        assert packet.blockEntities().size()==rows.size();
        for(int n=0;n<rows.size();n++)assert packet.blockEntities().get(n).equals(
                FreshStockLighting.project(doc.position(),(CompoundTag)rows.get(n)).orElseThrow()):"projection "+n;
    }
    private static int kind(String name){return REG.blockType(REG.blockStates().decode(new StringTag(name)));}
    private static void signals(LivePlayWorld world)throws IOException{
        var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int limit){throw new AssertionError("unexpected fluid");}
            public void event(BlockPos p,int id,int data){}
            public void sound(BlockPos p,String id){}
            public void blockChanged(BlockPos p){}
        },new Random(7),1,2,false,false,false);
        var blocks=new LiveBlockUpdates(world,StockSignalShelfLoadedFieldsTest::kind,fluids,64);
        var analog=new LiveAnalogOutputs(world,blocks::name,blocks::prop,blocks::conductor);
        for(int n=0;n<3;n++){
            var p=new BlockPos(A.x()*16+x(n),Y,A.z()*16+z(n));int s=world.state(p).orElseThrow();
            int expected=((IntTag)CASES.get(n).expected().get("OutputSignal")).value();
            assert blocks.weak(s,p,Direction.NORTH,true)==expected&&blocks.strong(s,p,Direction.NORTH,true)==expected;
            assert blocks.weak(s,p,Direction.SOUTH,true)==0;
        }
        for(int n=4;n<=6;n++){
            var p=new BlockPos(A.x()*16+x(n),Y,A.z()*16+z(n));int s=world.state(p).orElseThrow();
            int expected=((IntTag)CASES.get(n).expected().get("last_interacted_slot")).value()+1;
            assert analog.output(p,s,Direction.NORTH).orElseThrow()==expected:"bookshelf signal "+n;
        }
    }
    private static ChunkNbtDocument foreign(ChunkNbtDocument doc){
        var f=new LinkedHashMap<>(doc.tag().children());f.put("fixture:foreign",i(7));return doc.withTag(new CompoundTag(f));
    }
    public static void main(String[] args)throws Exception{
        var tmp=Files.createTempDirectory("stock-signal-shelf-loaded-fields");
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
                try(var chunks=new TicketedStockChunks(graph,storage,NO_GENERATION,new Immediate(),true,TICKS,()->1300L,BOUNDS,p->{},e->{})){
                    graph.addTicket(C.pack(),new Ticket(Type.PREGEN,33));while(graph.update()){}
                    assert chunks.advance(C,true)&&chunks.ready(C).isEmpty();graph.removeTicket(C.pack(),Type.PREGEN,33);while(graph.update()){}chunks.reap();
                    assert Arrays.equals(stale.bytes(),raw(folder,C))&&Arrays.equals(oldLog,Files.readAllBytes(log));
                }
                var source=storage.load(C).orElseThrow().document();
                var planned=SavedPendingBlockEntity.normalizeActive(source,SavedChunkFeed.decodeStock(source,BOUNDS).world()).orElseThrow();
                write(folder,changed);
                try{storage.save(C,source,planned,new java.util.concurrent.atomic.AtomicBoolean(true));throw new AssertionError("stale signal shelf plan saved");}
                catch(IOException expected){assert expected.getMessage().contains("changed after loading"):expected;}
                assert Arrays.equals(changed.bytes(),raw(folder,C))&&Arrays.equals(oldLog,Files.readAllBytes(log));
                before=Files.readAllBytes(path);var time=new AtomicLong(1300);
                try(var level=new TicketedStockLevel(1,1,storage,NO_GENERATION,new Immediate(),true,TICKS,time::get,BOUNDS)){
                    owner.rescueTick(1300);level.restoreTickets(List.of(new TicketSavedData.Restored(A,new Ticket(Type.PREGEN,33)),
                            new TicketSavedData.Restored(B,new Ticket(Type.PREGEN,33))));
                    TicketedStockReadinessTest.install(level,A);assert !level.blocksTicking(A)&&!level.entitiesTicking(A);
                    var active=level.full(A).orElseThrow();verify(active.document(),"minecraft:stone");verifyPacket(active.packet(),active.document());
                    var committed=ChunkNbtDocument.read(raw(folder,A));verify(committed,"minecraft:stone");
                    assert !loaded.packet().blockEntities().equals(active.packet().blockEntities());
                    for(int n=0;n<7;n++)assert loaded.packet().blockEntities().get(n).equals(active.packet().blockEntities().get(n));
                    assert committed.tag().children().get("LastUpdate").equals(new LongTag(1300));
                    StockRegionPassTest.verifyCheckpoint(log,List.of(committed));
                    TicketedStockReadinessTest.install(level,B);assert !level.blocksTicking(B);
                    afterB=raw(folder,B);
                    assert ChunkNbtDocument.read(afterB).tag().children().get("block_entities").equals(untouched.tag().children().get("block_entities"));
                    var live=new LivePlayWorld(level,true,published->{});signals(live);
                    assert Arrays.equals(committed.bytes(),raw(folder,A));
                    time.set(1301);owner.rescueTick(1301);assert live.replace(EDIT,block("minecraft:glass")).isPresent();
                    var edited=ChunkNbtDocument.read(raw(folder,A));verify(edited,"minecraft:glass");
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
                try(var level=new TicketedStockLevel(1,1,storage,NO_GENERATION,new Immediate(),true,TICKS,()->1302L,BOUNDS)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(A,new Ticket(Type.PREGEN,33))));
                    TicketedStockReadinessTest.install(level,A);assert !level.blocksTicking(A);
                    signals(new LivePlayWorld(level,true,published->{}));
                    verifyPacket(level.full(A).orElseThrow().packet(),level.full(A).orElseThrow().document());
                }
                assert Arrays.equals(after,raw(folder,A))&&Arrays.equals(oldLog,Files.readAllBytes(log));
            }
            System.out.println("stock signal shelf loaded fields: 12 native comparator/bookshelf/wooden shelf cases, 17 untouched controls, six live redstone reads, stable private and refreshed public projections, physical withdrawal/stale/journal/cold; no interaction or activation");
        }finally{try(var walk=Files.walk(tmp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
