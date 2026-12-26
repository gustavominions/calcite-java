package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets.*;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.random.RandomGenerator;

/** Current FULL waiting catalyst: only empty or already supported no-spread cursors. */
public final class StockCatalystPendingTest {
    private static final String ID="minecraft:sculk_catalyst",DIM="minecraft:overworld";
    private static final ChunkPos A=new ChunkPos(138,138),B=new ChunkPos(145,138),C=new ChunkPos(150,138);
    private static final int SY=4,Y=72;
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final TicketedStockChunks.Generate NO_GENERATION=p->{throw new AssertionError("generation");};
    private static final BlockPos ACTIVE=pos(A,3),EXPIRED=pos(A,7);
    private static final ListTag EMPTY=new ListTag(0,List.of());
    private static CompoundTag input,loaded;
    private static ListTag ticked;
    private static BlockPos pos(ChunkPos at,int x){return new BlockPos(at.x()*16+x,Y,at.z()*16+1);}
    private static int state(String id){return REG.blockStates().decode(new StringTag(id));}
    private static CompoundTag compound(String snbt){
        var read=CommandSnbtPrefix.read(snbt,0).orElseThrow();assert read.end()==snbt.length()&&read.translation()==null;
        return(CompoundTag)read.value();
    }
    private static void nativeFields()throws IOException{
        try(var r=new BufferedReader(new InputStreamReader(Objects.requireNonNull(StockCatalystPendingTest.class
                .getResourceAsStream("/calcite/runtime/stock-catalyst-pending-26.4.1.tsv")),StandardCharsets.UTF_8))){
            var lines=r.lines().filter(s->!s.startsWith("#")&&!s.isBlank()).toList();
            assert lines.size()==3&&lines.getFirst().equals("fresh|"+ID+"|{cursors:[]}")&&lines.get(2).equals("loaded|"+ID+"|{}|{cursors:[]}");
            var row=lines.get(1).split("\\|",4);assert row[0].equals("loaded")&&row[1].equals(ID);
            input=compound(row[2]);loaded=compound(row[3]);var cursors=(ListTag)loaded.children().get("cursors");
            assert cursors.elements().size()==3;
            var next=new LinkedHashMap<>(((CompoundTag)cursors.elements().getFirst()).children());
            assert next.get("update_delay").equals(new IntTag(3));next.put("update_delay",new IntTag(2));
            ticked=new ListTag(10,List.of(new CompoundTag(next)));
        }
    }
    private static CompoundTag row(ChunkPos at,int x,String id,int packed,Tag cursors){
        var p=pos(at,x);var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag(id));f.put("x",new IntTag(p.x()));f.put("y",new IntTag(p.y()));f.put("z",new IntTag(p.z()));
        f.put("keepPacked",new ByteTag((byte)packed));if(packed==0)f.put("components",new CompoundTag(Map.of()));
        if(cursors!=null)f.put("cursors",cursors);
        return new CompoundTag(f);
    }
    private static CompoundTag set(CompoundTag row,String key,Tag value){
        var f=new LinkedHashMap<>(row.children());f.put(key,value);return new CompoundTag(f);
    }
    private static RuntimePalette palette(){return new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);}
    private static ChunkNbtDocument document(ChunkPos at,RuntimePalette palette,List<Tag> rows){
        var doc=ChunkNbtDocument.createFull(at,-4).withSection(ChunkSectionNbt.create(SY)
                .withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),palette).withLight(true,new NibbleLayer(15)));
        var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
        f.put("block_entities",new ListTag(rows.isEmpty()?0:10,rows));return doc.withTag(new CompoundTag(f));
    }
    private static ChunkNbtDocument known(ChunkPos at){
        var p=palette();for(int x=1;x<=7;x+=2)p.set(x,8,1,state(ID));
        return document(at,p,List.of(row(at,1,"DUMMY",1,null),row(at,3,ID,1,at.equals(A)?input.children().get("cursors"):EMPTY),row(at,5,ID,1,null)));
    }
    private static ChunkNbtDocument controls(){
        var p=palette();for(int x=1;x<=15;x+=2)p.set(x,8,1,state(ID));
        p.set(0,8,1,state(ID));p.set(2,8,1,state(ID));
        p.set(1,8,1,state("minecraft:stone"));
        var near=pos(B,3);var active=compound("{v:[{pos:[I;"+near.x()+","+near.y()+","+near.z()+"],charge:7}]}").children().get("v");
        var malformed=compound("{v:[{pos:[I;1,2,3],charge:1001,update_delay:3}]}").children().get("v");
        var unknown=compound("{v:[{pos:[I;1,2,3],charge:1,update_delay:3,unknown:1}]}").children().get("v");
        return document(B,p,List.of(row(B,1,ID,1,EMPTY),row(B,3,ID,1,active),
                row(B,5,ID,1,malformed),row(B,7,ID,1,unknown),
                set(row(B,9,ID,1,EMPTY),"Items",EMPTY),
                set(row(B,11,ID,1,EMPTY),"keepPacked",new IntTag(1)),
                row(B,13,ID,1,EMPTY),row(B,13,"DUMMY",1,null),
                set(row(B,15,"DUMMY",1,null),"cursors",EMPTY),
                row(B,0,ID,1,compound("{v:[{pos:[I;1,2,3],facings:[bad]}]}").children().get("v")),
                row(B,2,ID,1,new ListTag(10,Collections.nCopies(33,compound("{pos:[I;1,2,3]}"))))));
    }
    private static void write(Path folder,ChunkNbtDocument doc)throws IOException{
        var p=doc.position();try(var r=AnvilRegionFile.open(folder,p.regionX(),p.regionZ(),true)){doc.writeTo(r,AnvilCompression.DEFLATE,1);}
    }
    private static byte[] read(Path folder,ChunkPos p)throws IOException{
        try(var r=AnvilRegionFile.openReadOnly(folder,p.regionX(),p.regionZ())){return r.read(p).orElseThrow();}
    }
    private static void verify(ChunkNbtDocument doc,int phase){
        var rows=(ListTag)doc.tag().children().get("block_entities");boolean pending=phase==0;
        assert rows.elements().equals(List.of(row(A,1,pending?"DUMMY":ID,pending?1:0,pending?null:EMPTY),
                row(A,3,ID,pending?1:0,phase==0?input.children().get("cursors"):phase==1?loaded.children().get("cursors"):ticked),
                row(A,5,ID,pending?1:0,pending?null:EMPTY))):rows;
        assert SavedPendingBlockEntity.waiting(doc)==pending;
        var p=doc.section(SY).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()).orElseThrow();
        for(int x=1;x<=7;x+=2)assert p.get(x,8,1)==state(ID);
    }
    private static void verifyPacket(ChunkPacket packet){
        assert packet.blockEntities().equals(List.of(FreshStockLighting.project(A,row(A,1,ID,0,EMPTY)).orElseThrow(),
                FreshStockLighting.project(A,row(A,3,ID,0,loaded.children().get("cursors"))).orElseThrow(),
                FreshStockLighting.project(A,row(A,5,ID,0,EMPTY)).orElseThrow()));
    }
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable r){r.run();}public void shutdown(){}public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return false;}
    }
    private record Event(BlockPos pos,int id,int data){}
    public static void main(String[] args)throws Exception{
        nativeFields();var tmp=Files.createTempDirectory("stock-catalyst-pending");
        try{
            var root=Files.createDirectory(tmp.resolve("world"));var logs=Files.createDirectory(tmp.resolve("logs"));
            SavedWorldStartTest.setUp(root);var folder=root.resolve("dimensions/minecraft/overworld/region");
            var original=known(A);var untouched=controls();var stale=known(C);
            write(folder,original);write(folder,untouched);write(folder,stale);
            var around=new ArrayList<TicketSavedData.Restored>();
            for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
                var p=new ChunkPos(A.x()+dx,A.z()+dz);if(!p.equals(A))write(folder,document(p,palette(),List.of()));
                around.add(new TicketSavedData.Restored(p,new Ticket(Type.PREGEN,33)));
            }
            var region=folder.resolve(A.regionFilename());var log=logs.resolve("journal-1.bin");
            byte[] before,after,afterB;var foreign=stale.withTag(set(stale.tag(),"fixture:foreign",new IntTag(1)));
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                var initial=Files.readAllBytes(region);var oldLog=Files.readAllBytes(log);
                var preview=storage.load(A).orElseThrow();verify(preview.document(),0);verifyPacket(preview.packet());
                assert Arrays.equals(initial,Files.readAllBytes(region))&&Arrays.equals(oldLog,Files.readAllBytes(log));
                var body=SavedChunkFeed.decodeStock(original,BOUNDS).world();
                assert SavedPendingBlockEntity.afterMarks(original.withTag(set(original.tag(),"status",new StringTag("minecraft:spawn"))),body).isEmpty();
                assert SavedPendingBlockEntity.afterMarks(original.withTag(set(original.tag(),"DataVersion",new IntTag(1))),body).isEmpty();
                var graph=new ChunkDistanceManager();
                try(var chunks=new TicketedStockChunks(graph,storage,NO_GENERATION,new Immediate(),true,TICKS,()->1360L,BOUNDS,p->{},e->{})){
                    graph.addTicket(C.pack(),new Ticket(Type.PREGEN,33));while(graph.update()){}
                    assert chunks.advance(C,true)&&chunks.ready(C).isEmpty();graph.removeTicket(C.pack(),Type.PREGEN,33);while(graph.update()){}chunks.reap();
                    assert Arrays.equals(stale.bytes(),read(folder,C))&&Arrays.equals(oldLog,Files.readAllBytes(log));
                }
                var source=storage.load(C).orElseThrow().document();
                var planned=SavedPendingBlockEntity.afterMarks(source,SavedChunkFeed.decodeStock(source,BOUNDS).world()).orElseThrow();
                write(folder,foreign);
                try{storage.save(C,source,planned,new AtomicBoolean(true));throw new AssertionError("stale catalyst body saved");}
                catch(IOException expected){assert expected.getMessage().contains("changed after loading");}
                assert Arrays.equals(foreign.bytes(),read(folder,C))&&Arrays.equals(oldLog,Files.readAllBytes(log));
                before=Files.readAllBytes(region);var age=new AtomicLong(1360);
                try(var level=new TicketedStockLevel(1,1,storage,NO_GENERATION,new Immediate(),true,TICKS,age::get,BOUNDS)){
                    owner.rescueTick(1360);level.restoreTickets(around);
                    level.restoreTickets(List.of(new TicketSavedData.Restored(B,new Ticket(Type.PREGEN,33))));
                    for(var t:around)TicketedStockReadinessTest.install(level,t.position());
                    assert !level.blocksTicking(A);var full=level.full(A).orElseThrow();verify(full.document(),0);verifyPacket(full.packet());
                    verify(ChunkNbtDocument.read(read(folder,A)),0);byte[] packet=full.packet().encode();
                    var events=new ArrayList<Event>();
                    var world=new LivePlayWorld(level,true,pub->{if(pub.block()!=null)throw new AssertionError("no terrain spread");});
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                        public void event(BlockPos p,int id,int data){events.add(new Event(p,id,data));}
                        public void sound(BlockPos p,String id){throw new AssertionError();}
                        public void blockChanged(BlockPos p){throw new AssertionError();}
                    },new RandomGenerator(){public long nextLong(){throw new AssertionError("no cursor RNG");}},1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->REG.blockStates().decode(new StringTag(n)),fluids,64);
                    var catalyst=new LiveCatalystCursors(level,world,blocks,fluids);
                    catalyst.tick(Set.of(ACTIVE.chunk()));assert events.isEmpty();
                    age.set(1361);owner.rescueTick(1361);
                    level.restoreTickets(List.of(new TicketSavedData.Restored(A,new Ticket(Type.FORCED,32))));
                    level.promoteWaitingBodies();level.settleBetweenTicks();assert level.blocksTicking(A)&&!level.entitiesTicking(A);
                    var active=level.full(A).orElseThrow();verify(active.document(),1);verifyPacket(active.packet());
                    assert Arrays.equals(packet,active.packet().encode());
                    var durable=ChunkNbtDocument.read(read(folder,A));verify(durable,1);StockRegionPassTest.verifyCheckpoint(log,List.of(durable));
                    age.set(1362);owner.rescueTick(1362);catalyst.tick(Set.of(ACTIVE.chunk()));
                    assert events.equals(List.of(new Event(EXPIRED,3006,0))):events;
                    var done=ChunkNbtDocument.read(read(folder,A));verify(done,2);
                    assert done.tag().children().get("LastUpdate").equals(new LongTag(1362));
                    after=done.bytes();StockRegionPassTest.verifyCheckpoint(log,List.of(done));
                    TicketedStockReadinessTest.install(level,B);afterB=read(folder,B);
                    var control=ChunkNbtDocument.read(afterB);assert control.tag().children().get("block_entities").equals(untouched.tag().children().get("block_entities"));
                    assert SavedPendingBlockEntity.afterMarks(control,SavedChunkFeed.decodeStock(control,BOUNDS).world()).isEmpty();
                }
                assert Arrays.equals(afterB,read(folder,B))&&Arrays.equals(foreign.bytes(),read(folder,C));
            }
            Files.write(region,before);
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                assert Arrays.equals(after,read(folder,A))&&Arrays.equals(afterB,read(folder,B))&&Arrays.equals(foreign.bytes(),read(folder,C));
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                verify(storage.load(A).orElseThrow().document(),2);
                var oldLog=Files.readAllBytes(log);
                try(var level=new TicketedStockLevel(1,1,storage,NO_GENERATION,new Immediate(),true,TICKS,()->1363L,BOUNDS)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(A,new Ticket(Type.PREGEN,33))));
                    TicketedStockReadinessTest.install(level,A);assert !level.blocksTicking(A);verify(level.full(A).orElseThrow().document(),2);
                }
                assert Arrays.equals(after,read(folder,A))&&Arrays.equals(oldLog,Files.readAllBytes(log));
            }
            System.out.println("catalyst pending stock: 3 native fresh/loaded owners, 11 controls, existing delayed/expired/far turn, one local event and no RNG/terrain, exact journal/cold");
        }finally{try(var walk=Files.walk(tmp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
