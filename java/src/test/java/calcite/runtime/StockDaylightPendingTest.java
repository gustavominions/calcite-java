package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets.*;
import calcite.game.FlowingFluid.Direction;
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

/** Existing daylight owner after current FULL pending body promotion. */
public final class StockDaylightPendingTest {
    private static final String ID="minecraft:daylight_detector",DIM="minecraft:overworld";
    private static final ChunkPos A=new ChunkPos(138,138),B=new ChunkPos(145,138),C=new ChunkPos(150,138);
    private static final int SY=4,Y=72;
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final TicketedStockChunks.Generate NO_GENERATION=p->{throw new AssertionError("generation");};
    private static final BlockPos DAY=pos(A,1),INVERTED=pos(A,3),NO_ENTITY=pos(A,5);
    private static BlockPos pos(ChunkPos at,int x){return new BlockPos(at.x()*16+x,Y,at.z()*16+1);}
    private static int state(String name){return REG.blockStates().decode(new StringTag(name));}
    private static int detector(int power,boolean inverted){
        return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag(ID),"properties",new CompoundTag(
                Map.of("power",new StringTag(""+power),"inverted",new StringTag(Boolean.toString(inverted)))))));
    }
    private static CompoundTag row(ChunkPos at,int x,String id,int packed){
        var p=pos(at,x);var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag(id));f.put("x",new IntTag(p.x()));f.put("y",new IntTag(p.y()));f.put("z",new IntTag(p.z()));
        f.put("keepPacked",new ByteTag((byte)packed));
        if(packed==0)f.put("components",new CompoundTag(Map.of()));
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
        var palette=palette();palette.set(1,8,1,detector(0,false));palette.set(3,8,1,detector(15,true));palette.set(5,8,1,detector(5,false));
        return document(at,palette,List.of(row(at,1,"DUMMY",1),row(at,3,ID,1)));
    }
    private static ChunkNbtDocument controls(){
        var palette=palette();for(int x=1;x<=15;x+=2)palette.set(x,8,1,detector(0,false));
        palette.set(1,8,1,state("minecraft:stone"));palette.set(3,8,1,state("minecraft:stone"));
        var rows=List.<Tag>of(row(B,1,"DUMMY",1),row(B,3,ID,1),
                set(row(B,5,ID,1),"fixture:extra",new IntTag(1)),
                set(row(B,7,ID,1),"Items",new ListTag(0,List.of())),
                set(row(B,9,ID,1),"keepPacked",new IntTag(1)),
                set(row(B,11,ID,1),"x",new LongTag(pos(B,11).x())),
                row(B,13,ID,1),row(B,13,"DUMMY",1),
                set(row(B,15,"DUMMY",1),"fixture:extra",new IntTag(1)));
        return document(B,palette,rows);
    }
    private static void write(Path folder,ChunkNbtDocument doc)throws IOException{
        var p=doc.position();try(var r=AnvilRegionFile.open(folder,p.regionX(),p.regionZ(),true)){doc.writeTo(r,AnvilCompression.DEFLATE,1);}
    }
    private static byte[] read(Path folder,ChunkPos p)throws IOException{
        try(var r=AnvilRegionFile.openReadOnly(folder,p.regionX(),p.regionZ())){return r.read(p).orElseThrow();}
    }
    private static void confirmNativeFields()throws IOException{
        try(var reader=new BufferedReader(new InputStreamReader(Objects.requireNonNull(StockDaylightPendingTest.class
                .getResourceAsStream("/calcite/runtime/stock-daylight-pending-26.4.1.tsv")),StandardCharsets.UTF_8))){
            var lines=reader.lines().filter(s->!s.startsWith("#")&&!s.isBlank()).toList();
            assert lines.equals(List.of("fresh|"+ID+"|{}","loaded|"+ID+"|{}"));
        }
    }
    private static void verifyRows(ChunkNbtDocument doc,boolean pending){
        var rows=(ListTag)doc.tag().children().get("block_entities");
        assert rows.elements().equals(List.of(row(A,1,pending?"DUMMY":ID,pending?1:0),row(A,3,ID,pending?1:0)));
        assert SavedPendingBlockEntity.waiting(doc)==pending;
    }
    private static void verifyPacket(ChunkPacket p){
        assert p.blockEntities().equals(List.of(FreshStockLighting.project(A,row(A,1,ID,0)).orElseThrow(),
                FreshStockLighting.project(A,row(A,3,ID,0)).orElseThrow()));
    }
    private static void verifyStates(ChunkNbtDocument doc,boolean ticked){
        var p=doc.section(SY).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()).orElseThrow();
        assert p.get(1,8,1)==detector(ticked?15:0,false);
        assert p.get(3,8,1)==detector(ticked?0:15,true);
        assert p.get(5,8,1)==detector(5,false);
    }
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable r){r.run();}
        public void shutdown(){}public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return false;}
    }
    private record Edit(BlockPos pos,int state,int flags){}
    private static LiveBlockUpdates updates(LivePlayWorld world)throws IOException{
        var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
            public void event(BlockPos p,int id,int data){throw new AssertionError();}
            public void sound(BlockPos p,String id){throw new AssertionError();}
            public void blockChanged(BlockPos p){throw new AssertionError();}
        },new RandomGenerator(){public long nextLong(){throw new AssertionError("daylight needs no RNG");}},1,2,false,false,false);
        return new LiveBlockUpdates(world,n->REG.blockStates().decode(new StringTag(n)),fluids,64);
    }
    public static void main(String[] args)throws Exception{
        confirmNativeFields();var tmp=Files.createTempDirectory("stock-daylight-pending");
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
                var preview=storage.load(A).orElseThrow();verifyRows(preview.document(),true);verifyPacket(preview.packet());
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
                try{storage.save(C,source,planned,new AtomicBoolean(true));throw new AssertionError("stale daylight body saved");}
                catch(IOException expected){assert expected.getMessage().contains("changed after loading");}
                assert Arrays.equals(foreign.bytes(),read(folder,C))&&Arrays.equals(oldLog,Files.readAllBytes(log));
                before=Files.readAllBytes(region);var age=new AtomicLong(1360);
                try(var level=new TicketedStockLevel(1,1,storage,NO_GENERATION,new Immediate(),true,TICKS,age::get,BOUNDS)){
                    owner.rescueTick(1360);level.restoreTickets(around);
                    level.restoreTickets(List.of(new TicketSavedData.Restored(B,new Ticket(Type.PREGEN,33))));
                    for(var t:around)TicketedStockReadinessTest.install(level,t.position());
                    assert !level.blocksTicking(A);var full=level.full(A).orElseThrow();verifyRows(full.document(),true);verifyPacket(full.packet());
                    verifyRows(ChunkNbtDocument.read(read(folder,A)),true);
                    byte[] packet=full.packet().encode();
                    var edits=new ArrayList<Edit>();var ref=new AtomicReference<LivePlayWorld>();
                    var world=new LivePlayWorld(level,true,published->{
                        if(published.block()==null)return;
                        var at=calcite.world.BlockPos.unpack(published.block().packedPosition());
                        edits.add(new Edit(new BlockPos(at.x(),at.y(),at.z()),published.block().stateId(),ref.get().updateFlags()));
                    });ref.set(world);
                    var blocks=updates(world);var dark=new AtomicInteger();var sun=new AtomicInteger();
                    var daylight=new LiveDaylightDetectors(level,world,blocks,()->{dark.incrementAndGet();return 0;},()->{sun.incrementAndGet();return 0;});
                    daylight.tick(Set.of(DAY.chunk()),1360);assert edits.isEmpty()&&dark.get()==0&&sun.get()==0;
                    age.set(1361);owner.rescueTick(1361);
                    level.restoreTickets(List.of(new TicketSavedData.Restored(A,new Ticket(Type.FORCED,32))));
                    level.promoteWaitingBodies();level.settleBetweenTicks();assert level.blocksTicking(A)&&!level.entitiesTicking(A);
                    var active=level.full(A).orElseThrow();verifyRows(active.document(),false);verifyPacket(active.packet());
                    assert Arrays.equals(packet,active.packet().encode());
                    var durable=ChunkNbtDocument.read(read(folder,A));verifyRows(durable,false);verifyStates(durable,false);StockRegionPassTest.verifyCheckpoint(log,List.of(durable));
                    assert level.light(DAY,true)==15&&level.light(INVERTED,true)==15;
                    daylight.tick(Set.of(DAY.chunk()),1361);assert edits.isEmpty()&&dark.get()==0&&sun.get()==0;
                    age.set(1380);owner.rescueTick(1380);daylight.tick(Set.of(DAY.chunk()),1380);
                    assert dark.get()==1&&sun.get()==1;
                    assert edits.equals(List.of(new Edit(DAY,detector(15,false),3),new Edit(INVERTED,detector(0,true),3))):edits;
                    for(var d:Direction.values())assert blocks.weak(world.state(DAY).orElseThrow(),DAY,d,true)==15&&blocks.strong(world.state(DAY).orElseThrow(),DAY,d,true)==0;
                    var ticked=ChunkNbtDocument.read(read(folder,A));verifyRows(ticked,false);verifyStates(ticked,true);verifyPacket(level.full(A).orElseThrow().packet());
                    assert ticked.tag().children().get("LastUpdate").equals(new LongTag(1380));
                    after=ticked.bytes();StockRegionPassTest.verifyCheckpoint(log,List.of(ticked));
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
                var preview=storage.load(A).orElseThrow();verifyRows(preview.document(),false);verifyStates(preview.document(),true);verifyPacket(preview.packet());
                var oldLog=Files.readAllBytes(log);
                try(var level=new TicketedStockLevel(1,1,storage,NO_GENERATION,new Immediate(),true,TICKS,()->1381L,BOUNDS)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(A,new Ticket(Type.PREGEN,33))));
                    TicketedStockReadinessTest.install(level,A);assert !level.blocksTicking(A);verifyRows(level.full(A).orElseThrow().document(),false);
                }
                assert Arrays.equals(after,read(folder,A))&&Arrays.equals(oldLog,Files.readAllBytes(log));
            }
            System.out.println("daylight pending stock: native fresh/loaded empty, two real promoted detectors + no-entity control, nine refused rows, 2 existing ticker edits, exact journal/cold");
        }finally{try(var walk=Files.walk(tmp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
