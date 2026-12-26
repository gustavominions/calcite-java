package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** Current FULL ordinary named storage, native literal name and existing plain slots. */
public final class StockNamedStoragePendingTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos A=new ChunkPos(138,138),B=new ChunkPos(145,138),C=new ChunkPos(150,138);
    private static final int SY=4,Y=72;
    private static final IntTag MARKER=new IntTag(503);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final TicketedStockChunks.Generate NO_GENERATION=p->{throw new AssertionError("unexpected generation");};
    private static final BlockPos EDIT=new BlockPos(A.x()*16+1,Y,A.z()*16+9);
    private record Case(String id,String block,CompoundTag input,CompoundTag loaded){}
    private static List<Case> cases()throws IOException{
        var result=new ArrayList<Case>();
        try(var in=new BufferedReader(new InputStreamReader(Objects.requireNonNull(StockNamedStoragePendingTest.class
                .getResourceAsStream("/calcite/runtime/stock-named-storage-pending-26.4.1.tsv")),StandardCharsets.UTF_8))){
            for(String line;(line=in.readLine())!=null;){
                if(line.startsWith("#")||line.isBlank())continue;
                var cols=line.split("\\|",4);assert cols.length==4;
                result.add(new Case(cols[0],cols[1],compound(cols[2]),compound(cols[3])));
            }
        }
        assert result.size()==10;return List.copyOf(result);
    }
    private static CompoundTag compound(String snbt){
        var read=CommandSnbtPrefix.read(snbt,0).orElseThrow();assert read.translation()==null&&read.end()==snbt.length();
        return (CompoundTag)read.value();
    }
    private static int x(int n){return 1+2*(n%8);}
    private static int z(int n){return 1+2*(n/8);}
    private static int block(String name){return REG.blockStates().decode(new StringTag(name));}
    private static int state(String name){return block(name);}
    private static Tag i(int v){return new IntTag(v);}
    private static Tag b(int v){return new ByteTag((byte)v);}
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable r){r.run();}public void shutdown(){}public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return false;}
    }
    private static CompoundTag packed(ChunkPos at,Case c,int x,int z){
        var f=new LinkedHashMap<>(c.input().children());f.put("id",new StringTag(c.id()));
        f.put("x",i(at.x()*16+x));f.put("y",i(Y));f.put("z",i(at.z()*16+z));f.put("keepPacked",b(1));
        return new CompoundTag(f);
    }
    private static CompoundTag set(CompoundTag row,String key,Tag value){
        var f=new LinkedHashMap<>(row.children());f.put(key,value);return new CompoundTag(f);
    }
    private static CompoundTag loaded(ChunkPos at,Case c,int x,int z){
        var f=new LinkedHashMap<>(c.loaded().children());
        f.put("components",new CompoundTag(Map.of()));f.put("id",new StringTag(c.id()));
        f.put("x",i(at.x()*16+x));f.put("y",i(Y));f.put("z",i(at.z()*16+z));f.put("keepPacked",b(0));
        return new CompoundTag(f);
    }
    private static ChunkNbtDocument body(ChunkPos at,RuntimePalette palette,List<Tag> rows){
        var section=ChunkSectionNbt.create(SY).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),palette);
        var tags=new LinkedHashMap<>(section.tag().children());tags.put("fixture:section",MARKER);
        var doc=ChunkNbtDocument.createFull(at,-4).withSection(new ChunkSectionNbt(new CompoundTag(tags)));
        var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",b(1));f.put("fixture:root",MARKER);
        f.put("block_entities",new ListTag(rows.isEmpty()?0:10,rows));return doc.withTag(new CompoundTag(f));
    }
    private static RuntimePalette palette(){
        return new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
    }
    private static ChunkNbtDocument known(ChunkPos at,List<Case> cases){
        var palette=palette();var rows=new ArrayList<Tag>();
        for(int n=0;n<cases.size();n++){palette.set(x(n),8,z(n),state(cases.get(n).block()));rows.add(packed(at,cases.get(n),x(n),z(n)));}
        palette.set(1,8,9,block("minecraft:stone"));return body(at,palette,rows);
    }
    private static ChunkNbtDocument controls(List<Case> cases){
        var palette=palette();for(int n=0;n<16;n++)palette.set(x(n),8,z(n),block("minecraft:chest"));
        palette.set(x(0),8,z(0),block("minecraft:stone"));palette.set(x(12),8,z(12),block("minecraft:hopper"));
        var named=cases.get(0);var rows=new ArrayList<Tag>();
        rows.add(packed(B,named,x(0),z(0)));
        rows.add(packed(B,named,x(1),z(1)));rows.add(packed(B,named,x(1),z(1)));
        rows.add(set(packed(B,named,x(2),z(2)),"CustomName",compound("{text:literal,color:red}")));
        rows.add(set(packed(B,named,x(3),z(3)),"CustomName",i(1)));
        rows.add(set(packed(B,named,x(4),z(4)),"CustomName",new StringTag("x".repeat(1025))));
        rows.add(set(packed(B,named,x(5),z(5)),"LootTable",new StringTag("minecraft:chests/simple_dungeon")));
        rows.add(set(packed(B,named,x(6),z(6)),"lock",new CompoundTag(Map.of())));
        rows.add(set(packed(B,named,x(7),z(7)),"fixture:extra",MARKER));
        rows.add(set(packed(B,named,x(8),z(8)),"Items",new ListTag(10,List.of(compound("{Slot:0b,id:stone,components:{}}")))));
        rows.add(set(packed(B,named,x(9),z(9)),"Items",new ListTag(10,List.of(compound("{Slot:0b,id:unknown_item}")))));
        rows.add(set(packed(B,named,x(10),z(10)),"keepPacked",i(1)));
        rows.add(set(packed(B,named,x(11),z(11)),"x",new LongTag(B.x()*16+x(11))));
        rows.add(packed(B,named,x(12),z(12))); // actual owner mismatch
        rows.add(set(packed(B,named,x(13),z(13)),"components",new CompoundTag(Map.of("fixture:unknown",MARKER))));
        rows.add(set(packed(B,named,x(14),z(14)),"LootTableSeed",new LongTag(1)));
        rows.add(set(packed(B,named,x(15),z(15)),"CustomName",compound("{translate:unknown}")));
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
    private static void verify(ChunkNbtDocument doc,List<Case> cases,String edit,boolean pending){
        assert MARKER.equals(doc.tag().children().get("fixture:root"));
        assert MARKER.equals(doc.section(SY).orElseThrow().tag().children().get("fixture:section"));
        var rows=((ListTag)doc.tag().children().get("block_entities")).elements();assert rows.size()==cases.size();
        var palette=doc.section(SY).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()).orElseThrow();
        for(int n=0;n<cases.size();n++){
            var c=cases.get(n);var actual=(CompoundTag)rows.get(n);
            var want=pending?packed(A,c,x(n),z(n)):loaded(A,c,x(n),z(n));
            assert actual.equals(want):"pending named storage "+n+": "+actual;
            assert palette.get(x(n),8,z(n))==state(c.block());
        }
        assert SavedPendingBlockEntity.waiting(doc)==pending;
        assert palette.get(1,8,9)==block(edit);
    }
    private static void verifyPacket(ChunkPacket packet,List<Case> cases){
        assert packet.blockEntities().size()==cases.size():packet.blockEntities();
        for(int n=0;n<cases.size();n++)assert packet.blockEntities().get(n).equals(
                FreshStockLighting.project(A,loaded(A,cases.get(n),x(n),z(n))).orElseThrow()):"projection "+n;
    }
    private static void verifyStorage(List<Case> cases,ChunkNbtDocument doc,LivePlayWorld world)throws IOException{
        var rows=((ListTag)doc.tag().children().get("block_entities")).elements();
        for(int n=0;n<cases.size();n++){
            var c=cases.get(n);var f=((CompoundTag)rows.get(n)).children();var p=new BlockPos(A.x()*16+x(n),Y,A.z()*16+z(n));
            assert f.get("CustomName") instanceof StringTag&&f.get("CustomName").equals(c.loaded().children().get("CustomName"));
            var kind=switch(c.id()){
                case "minecraft:chest","minecraft:trapped_chest" -> StockStorageMenu.Kind.CHEST;
                case "minecraft:barrel" -> StockStorageMenu.Kind.BARREL;
                case "minecraft:dispenser" -> StockStorageMenu.Kind.DISPENSER;
                case "minecraft:dropper" -> StockStorageMenu.Kind.DROPPER;
                case "minecraft:hopper" -> StockStorageMenu.Kind.HOPPER;
                case "minecraft:shulker_box" -> StockStorageMenu.Kind.SHULKER;
                default -> throw new AssertionError(c.id());
            };
            var slots=new calcite.wire.ScalarItemStacks.Stack[kind.size];
            if(f.get("Items") instanceof ListTag items)
                for(var raw:items.elements()){
                    var item=(CompoundTag)raw;int slot=Byte.toUnsignedInt(((ByteTag)item.children().get("Slot")).value());
                    slots[slot]=StockItemData.fromSavedPlay(item).stack();
                }
            var menu=new StockStorageMenu(world,List.of(p),kind,null);
            for(int slot=0;slot<slots.length;slot++)assert Objects.equals(menu.slot(slot),slots[slot]);
            // The existing saved-item name codec consumes the literal field
            // without executing loot, opening a menu or changing its title.
            var read=StockItemData.fromSavedPlay(new CompoundTag(Map.of("id",new StringTag(c.block()),"count",i(1),
                    "components",new CompoundTag(Map.of("minecraft:custom_name",f.get("CustomName"))))));
            assert read.status()==StockItemData.Read.DecodedStatus.OK&&read.stack()!=null;
            assert read.stack().patch().stream().anyMatch(change->change.component()==calcite.wire.ScalarItemStacks.Component.CUSTOM_NAME);
        }
    }
    private static ChunkNbtDocument foreign(ChunkNbtDocument doc){
        var f=new LinkedHashMap<>(doc.tag().children());f.put("fixture:foreign",i(7));return doc.withTag(new CompoundTag(f));
    }
    public static void main(String[] args)throws Exception{
        var cases=cases();var tmp=Files.createTempDirectory("stock-named-storage-pending");
        try{
            var root=Files.createDirectory(tmp.resolve("world"));var logs=Files.createDirectory(tmp.resolve("logs"));
            SavedWorldStartTest.setUp(root);var folder=root.resolve("dimensions/minecraft/overworld/region");
            var original=known(A,cases);var untouched=controls(cases);var stale=known(C,cases);write(folder,original);write(folder,untouched);write(folder,stale);
            var around=new ArrayList<TicketSavedData.Restored>();
            for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
                var at=new ChunkPos(A.x()+dx,A.z()+dz);if(!at.equals(A))write(folder,body(at,palette(),List.of()));
                around.add(new TicketSavedData.Restored(at,new Ticket(Type.PREGEN,33)));
            }
            var path=folder.resolve(A.regionFilename());var log=logs.resolve("journal-1.bin");byte[] before,after,afterB;var changed=foreign(stale);
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                var initial=Files.readAllBytes(path);var oldLog=Files.readAllBytes(log);
                var preview=SavedChunkFeed.decodeStock(original,BOUNDS);var loaded=storage.load(A).orElseThrow();
                assert Arrays.equals(loaded.document().bytes(),original.bytes())&&Arrays.equals(preview.originalDocument().bytes(),original.bytes());
                verifyPacket(loaded.packet(),cases);assert Arrays.equals(untouched.bytes(),storage.load(B).orElseThrow().document().bytes());
                assert Arrays.equals(initial,Files.readAllBytes(path))&&Arrays.equals(oldLog,Files.readAllBytes(log));
                var proto=new LinkedHashMap<>(original.tag().children());proto.put("status",new StringTag("minecraft:spawn"));
                assert SavedPendingBlockEntity.afterMarks(original.withTag(new CompoundTag(proto)),preview.world()).isEmpty();
                assert SavedPendingBlockEntity.afterMarks(original.withTag(set(original.tag(),"DataVersion",i(1))),preview.world()).isEmpty();
                var graph=new ChunkDistanceManager();
                try(var chunks=new TicketedStockChunks(graph,storage,NO_GENERATION,new Immediate(),true,TICKS,()->1360L,BOUNDS,p->{},e->{})){
                    graph.addTicket(C.pack(),new Ticket(Type.PREGEN,33));while(graph.update()){}
                    assert chunks.advance(C,true)&&chunks.ready(C).isEmpty();graph.removeTicket(C.pack(),Type.PREGEN,33);while(graph.update()){}chunks.reap();
                    assert Arrays.equals(stale.bytes(),raw(folder,C))&&Arrays.equals(oldLog,Files.readAllBytes(log));
                }
                var source=storage.load(C).orElseThrow().document();
                var planned=SavedPendingBlockEntity.afterMarks(source,SavedChunkFeed.decodeStock(source,BOUNDS).world()).orElseThrow();
                write(folder,changed);
                try{storage.save(C,source,planned,new java.util.concurrent.atomic.AtomicBoolean(true));throw new AssertionError("stale named storage plan saved");}
                catch(IOException expected){assert expected.getMessage().contains("changed after loading"):expected;}
                assert Arrays.equals(changed.bytes(),raw(folder,C))&&Arrays.equals(oldLog,Files.readAllBytes(log));
                before=Files.readAllBytes(path);var time=new AtomicLong(1360);
                try(var level=new TicketedStockLevel(1,1,storage,NO_GENERATION,new Immediate(),true,TICKS,time::get,BOUNDS)){
                    owner.rescueTick(1360);level.restoreTickets(around);
                    level.restoreTickets(List.of(new TicketSavedData.Restored(B,new Ticket(Type.PREGEN,33))));
                    TicketedStockReadinessTest.install(level,A);assert !level.blocksTicking(A)&&!level.entitiesTicking(A);
                    var full=level.full(A).orElseThrow();verify(full.document(),cases,"minecraft:stone",true);verifyPacket(full.packet(),cases);
                    byte[] first=full.packet().encode();
                    for(var ticket:around)if(!ticket.position().equals(A))TicketedStockReadinessTest.install(level,ticket.position());
                    // Ordinary halo light completion may already persist this column;
                    // the pending rows must nevertheless remain exactly the raw typed rows.
                    var preBody=ChunkNbtDocument.read(raw(folder,A));verify(preBody,cases,"minecraft:stone",true);
                    assert preBody.tag().children().get("block_entities").equals(original.tag().children().get("block_entities"));
                    assert !level.blocksTicking(A);
                    first=level.full(A).orElseThrow().packet().encode();
                    time.set(1361);owner.rescueTick(1361);
                    level.restoreTickets(List.of(new TicketSavedData.Restored(A,new Ticket(Type.FORCED,32))));
                    level.promoteWaitingBodies();level.settleBetweenTicks();assert level.blocksTicking(A)&&!level.entitiesTicking(A);
                    var active=level.full(A).orElseThrow();verify(active.document(),cases,"minecraft:stone",false);verifyPacket(active.packet(),cases);
                    assert Arrays.equals(first,active.packet().encode()); // preview already had the exact typed public view
                    var committed=ChunkNbtDocument.read(raw(folder,A));verify(committed,cases,"minecraft:stone",false);
                    assert committed.tag().children().get("LastUpdate").equals(new LongTag(1361));
                    StockRegionPassTest.verifyCheckpoint(log,List.of(committed));
                    TicketedStockReadinessTest.install(level,B);assert !level.blocksTicking(B);
                    afterB=raw(folder,B);var control=ChunkNbtDocument.read(afterB);
                    assert control.tag().children().get("block_entities").equals(untouched.tag().children().get("block_entities"));
                    assert SavedPendingBlockEntity.afterMarks(control,SavedChunkFeed.decodeStock(control,BOUNDS).world()).isEmpty();
                    var live=new LivePlayWorld(level,true,published->{});verifyStorage(cases,committed,live);
                    time.set(1362);owner.rescueTick(1362);assert live.replace(EDIT,block("minecraft:glass")).isPresent();
                    var edited=ChunkNbtDocument.read(raw(folder,A));verify(edited,cases,"minecraft:glass",false);
                    after=edited.bytes();StockRegionPassTest.verifyCheckpoint(log,List.of(edited));
                }
                assert Arrays.equals(afterB,raw(folder,B))&&Arrays.equals(changed.bytes(),raw(folder,C));
            }
            Files.write(path,before);
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                assert Arrays.equals(after,raw(folder,A))&&Arrays.equals(afterB,raw(folder,B))&&Arrays.equals(changed.bytes(),raw(folder,C));
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                var preview=storage.load(A).orElseThrow();verify(preview.document(),cases,"minecraft:glass",false);verifyPacket(preview.packet(),cases);
                var oldLog=Files.readAllBytes(log);
                try(var level=new TicketedStockLevel(1,1,storage,NO_GENERATION,new Immediate(),true,TICKS,()->1363L,BOUNDS)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(A,new Ticket(Type.PREGEN,33))));
                    TicketedStockReadinessTest.install(level,A);assert !level.blocksTicking(A);
                    verifyPacket(level.full(A).orElseThrow().packet(),cases);verifyStorage(cases,level.full(A).orElseThrow().document(),new LivePlayWorld(level,true,published->{}));
                }
                assert Arrays.equals(after,raw(folder,A))&&Arrays.equals(oldLog,Files.readAllBytes(log));
            }
            System.out.println("stock typed pending named storage: 10 native plain names/slots, 17 untouched controls, read-only menu slots/packet and actual block-body/journal/cold; no new opening, title or loot execution");
        }finally{try(var walk=Files.walk(tmp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
