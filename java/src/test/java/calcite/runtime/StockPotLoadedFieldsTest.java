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

/** Native plain single-item and four-side stock pot fields, in the real FULL owner. */
public final class StockPotLoadedFieldsTest {
    private static final String DIM="minecraft:overworld",POT="minecraft:decorated_pot";
    private static final ChunkPos A=new ChunkPos(138,138),B=new ChunkPos(145,138),C=new ChunkPos(150,138);
    private static final int SY=4,Y=72;
    private static final IntTag MARKER=new IntTag(479);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final TicketedStockChunks.Generate NO_GENERATION=p->{throw new AssertionError("unexpected generation");};
    private static final BlockPos EDIT=new BlockPos(A.x()*16+1,Y,A.z()*16+7);
    private static int block(String name){return REG.blockStates().decode(new StringTag(name));}
    private static int pot(int n){
        return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag(POT),"properties",
                new CompoundTag(Map.of("facing",new StringTag(List.of("north","south","east","west").get(n%4)),
                        "cracked",new StringTag("false"),"waterlogged",new StringTag("false"))))));
    }
    private static Map<String,Tag> fields(Object... pairs){
        var f=new LinkedHashMap<String,Tag>();for(int i=0;i<pairs.length;i+=2)f.put((String)pairs[i],(Tag)pairs[i+1]);return f;
    }
    private static Tag i(int v){return new IntTag(v);}
    private static Tag b(int v){return new ByteTag((byte)v);}
    private static CompoundTag item(String id,Tag count){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag(id));if(count!=null)f.put("count",count);return new CompoundTag(f);
    }
    private static CompoundTag canonical(String id,int count){return new CompoundTag(fields("count",i(count),"id",new StringTag("minecraft:"+id)));}
    private static CompoundTag template(String id){return new CompoundTag(Map.of("id",new StringTag("minecraft:"+id)));}
    private static final CompoundTag SHERD_ALIASES=new CompoundTag(fields(
            "right",new StringTag("minecraft:archer_pottery_sherd"),"back",new StringTag("brick"),
            "front",new CompoundTag(fields("id",new StringTag("minecraft:blade_pottery_sherd"))),
            "left",item("angler_pottery_sherd",new ShortTag((short)1))));
    private static final CompoundTag SHERDS=new CompoundTag(fields("right",template("archer_pottery_sherd"),"back",template("brick"),
            "front",template("blade_pottery_sherd"),"left",template("angler_pottery_sherd")));
    private record Case(Tag item,Tag sherds,Tag expectedItem,Tag expectedSherds,int strength){}
    private static final List<Case> CASES=List.of(
            new Case(item("stone",new LongTag(32)),SHERD_ALIASES,canonical("stone",32),SHERDS,8),
            new Case(item("apple",null),null,canonical("apple",1),null,1),
            new Case(item("coal",new DoubleTag(7.9)),SHERDS,canonical("coal",7),SHERDS,2),
            new Case(item("diamond",b(1)),null,canonical("diamond",1),null,1),
            new Case(null,SHERD_ALIASES,null,SHERDS,0),
            new Case(canonical("stone",16),SHERDS,canonical("stone",16),SHERDS,4),
            new Case(null,null,null,null,0),
            new Case(item("minecraft:stick",new LongTag(4294967328L)),null,canonical("stick",32),null,8),
            new Case(item("minecraft:stone",new FloatTag(64.99f)),null,canonical("stone",64),null,15),
            new Case(item("minecraft:stone",new ShortTag((short)16)),SHERD_ALIASES,canonical("stone",16),SHERDS,4),
            new Case(null,new CompoundTag(Map.of()),null,null,0));
    private static int x(int n){return 1+2*(n%8);}
    private static int z(int n){return 1+2*(n/8);}
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable r){r.run();}public void shutdown(){}public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return false;}
    }
    private static CompoundTag row(ChunkPos at,int x,int z,Tag item,Tag sherds){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag(POT));
        f.put("x",i(at.x()*16+x));f.put("y",i(Y));f.put("z",i(at.z()*16+z));f.put("keepPacked",b(0));
        f.put("fixture:row",MARKER);if(item!=null)f.put("item",item);if(sherds!=null)f.put("sherds",sherds);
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
            var c=CASES.get(n);palette.set(x(n),8,z(n),pot(n));rows.add(row(at,x(n),z(n),c.item(),c.sherds()));
        }
        palette.set(1,8,7,block("minecraft:stone"));return body(at,palette,rows);
    }
    private static ChunkNbtDocument controls(){
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
        for(int x=1;x<=15;x+=2){palette.set(x,8,1,pot(x));palette.set(x,8,3,pot(x+1));}
        palette.set(1,8,1,block("minecraft:stone"));
        var rows=new ArrayList<Tag>();var alias=CASES.getFirst().item();
        rows.add(row(B,1,1,alias,SHERD_ALIASES));
        rows.add(row(B,3,1,alias,SHERD_ALIASES));rows.add(row(B,3,1,null,null));
        rows.add(set(row(B,5,1,alias,SHERD_ALIASES),"keepPacked",b(1)));
        rows.add(set(row(B,7,1,alias,SHERD_ALIASES),"LootTable",new StringTag("qa:container")));
        rows.add(set(row(B,9,1,alias,SHERD_ALIASES),"lock",new CompoundTag(Map.of("items",new StringTag("minecraft:stone")))));
        rows.add(row(B,11,1,alias,new CompoundTag(Map.of("back",new StringTag("brick")))));
        rows.add(row(B,13,1,alias,set(SHERD_ALIASES,"back",new StringTag("stone"))));
        rows.add(row(B,15,1,alias,set(SHERD_ALIASES,"back",item("brick",i(2)))));
        rows.add(row(B,1,3,item("stone",i(0)),SHERD_ALIASES));
        rows.add(row(B,3,3,item("air",i(1)),SHERD_ALIASES));
        rows.add(row(B,5,3,item("fixture:unknown",i(1)),SHERD_ALIASES));
        rows.add(row(B,7,3,set(item("stone",i(1)),"components",new CompoundTag(Map.of("fixture:item",MARKER))),SHERD_ALIASES));
        rows.add(row(B,9,3,alias,set(SHERD_ALIASES,"right",set(template("archer_pottery_sherd"),"components",new CompoundTag(Map.of("fixture:item",MARKER))))));
        rows.add(set(row(B,11,3,alias,SHERD_ALIASES),"Items",new ListTag(0,List.of())));
        rows.add(set(row(B,13,3,alias,SHERD_ALIASES),"x",new LongTag(B.x()*16+13)));
        rows.add(set(row(B,15,3,alias,SHERD_ALIASES),"components",new CompoundTag(Map.of("fixture:block",MARKER))));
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
            var c=CASES.get(n);var actual=(CompoundTag)rows.get(n);
            var want=row(A,x(n),z(n),c.expectedItem(),c.expectedSherds());assert actual.equals(want):"pot "+n+": "+actual;
            assert new ArrayList<>(actual.children().keySet()).equals(new ArrayList<>(want.children().keySet()));
            if(c.expectedSherds() instanceof CompoundTag expected)
                assert new ArrayList<>(((CompoundTag)actual.children().get("sherds")).children().keySet()).equals(new ArrayList<>(expected.children().keySet()));
            assert palette.get(x(n),8,z(n))==pot(n);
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
        var blocks=new LiveBlockUpdates(world,StockPotLoadedFieldsTest::kind,fluids,64);
        var analog=new LiveAnalogOutputs(world,blocks::name,blocks::prop,blocks::conductor);
        for(int n=0;n<CASES.size();n++){
            var p=new BlockPos(A.x()*16+x(n),Y,A.z()*16+z(n));int s=world.state(p).orElseThrow();
            assert analog.output(p,s,Direction.NORTH).orElseThrow()==CASES.get(n).strength():"pot analog "+n;
        }
    }
    private static ChunkNbtDocument foreign(ChunkNbtDocument doc){
        var f=new LinkedHashMap<>(doc.tag().children());f.put("fixture:foreign",i(7));return doc.withTag(new CompoundTag(f));
    }
    public static void main(String[] args)throws Exception{
        var tmp=Files.createTempDirectory("stock-pot-loaded-fields");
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
                try(var chunks=new TicketedStockChunks(graph,storage,NO_GENERATION,new Immediate(),true,TICKS,()->1330L,BOUNDS,p->{},e->{})){
                    graph.addTicket(C.pack(),new Ticket(Type.PREGEN,33));while(graph.update()){}
                    assert chunks.advance(C,true)&&chunks.ready(C).isEmpty();graph.removeTicket(C.pack(),Type.PREGEN,33);while(graph.update()){}chunks.reap();
                    assert Arrays.equals(stale.bytes(),raw(folder,C))&&Arrays.equals(oldLog,Files.readAllBytes(log));
                }
                var source=storage.load(C).orElseThrow().document();
                var planned=SavedPendingBlockEntity.normalizeActive(source,SavedChunkFeed.decodeStock(source,BOUNDS).world()).orElseThrow();
                write(folder,changed);
                try{storage.save(C,source,planned,new java.util.concurrent.atomic.AtomicBoolean(true));throw new AssertionError("stale pot plan saved");}
                catch(IOException expected){assert expected.getMessage().contains("changed after loading"):expected;}
                assert Arrays.equals(changed.bytes(),raw(folder,C))&&Arrays.equals(oldLog,Files.readAllBytes(log));
                before=Files.readAllBytes(path);var time=new AtomicLong(1330);
                try(var level=new TicketedStockLevel(1,1,storage,NO_GENERATION,new Immediate(),true,TICKS,time::get,BOUNDS)){
                    owner.rescueTick(1330);level.restoreTickets(List.of(new TicketSavedData.Restored(A,new Ticket(Type.PREGEN,33)),
                            new TicketSavedData.Restored(B,new Ticket(Type.PREGEN,33))));
                    TicketedStockReadinessTest.install(level,A);assert !level.blocksTicking(A)&&!level.entitiesTicking(A);
                    var active=level.full(A).orElseThrow();verify(active.document(),"minecraft:stone");verifyPacket(active.packet(),active.document());
                    var committed=ChunkNbtDocument.read(raw(folder,A));verify(committed,"minecraft:stone");
                    assert !loaded.packet().blockEntities().equals(active.packet().blockEntities());
                    assert loaded.packet().blockEntities().get(5).equals(active.packet().blockEntities().get(5));
                    assert loaded.packet().blockEntities().get(6).equals(active.packet().blockEntities().get(6));
                    assert committed.tag().children().get("LastUpdate").equals(new LongTag(1330));
                    StockRegionPassTest.verifyCheckpoint(log,List.of(committed));
                    TicketedStockReadinessTest.install(level,B);assert !level.blocksTicking(B);
                    afterB=raw(folder,B);
                    assert ChunkNbtDocument.read(afterB).tag().children().get("block_entities").equals(untouched.tag().children().get("block_entities"));
                    var live=new LivePlayWorld(level,true,published->{});signals(live);
                    assert Arrays.equals(committed.bytes(),raw(folder,A));
                    time.set(1331);owner.rescueTick(1331);assert live.replace(EDIT,block("minecraft:glass")).isPresent();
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
                try(var level=new TicketedStockLevel(1,1,storage,NO_GENERATION,new Immediate(),true,TICKS,()->1332L,BOUNDS)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(A,new Ticket(Type.PREGEN,33))));
                    TicketedStockReadinessTest.install(level,A);assert !level.blocksTicking(A);
                    signals(new LivePlayWorld(level,true,published->{}));
                    verifyPacket(level.full(A).orElseThrow().packet(),level.full(A).orElseThrow().document());
                }
                assert Arrays.equals(after,raw(folder,A))&&Arrays.equals(oldLog,Files.readAllBytes(log));
            }
            System.out.println("stock pot loaded fields: 11 native plain item/four-side cases, 17 preserved controls, real analog and ordered existing packet, withdrawal/stale/journal/cold; no pot interaction or drops");
        }finally{try(var walk=Files.walk(tmp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
