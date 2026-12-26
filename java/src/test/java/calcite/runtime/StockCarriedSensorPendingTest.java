package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets.*;
import calcite.game.MovementShapeCatalog;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.random.RandomGenerator;

/** Current FULL pending saved source-less sensor carry, without introducing arrival or source activation. */
public final class StockCarriedSensorPendingTest {
    private static final String SENSOR="minecraft:sculk_sensor",CAL="minecraft:calibrated_sculk_sensor",DIM="minecraft:overworld";
    private static final ChunkPos A=new ChunkPos(138,138),B=new ChunkPos(145,138),C=new ChunkPos(150,138);
    private static final int SY=4,Y=72;
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final TicketedStockChunks.Generate NO_GENERATION=p->{throw new AssertionError("generation");};
    private static final BlockPos NORMAL=pos(A,1),CALIBRATED=pos(A,3);
    private record Case(String id,CompoundTag input,CompoundTag loaded){}
    private static List<Case> cases;
    private static BlockPos pos(ChunkPos at,int x){return new BlockPos(at.x()*16+x,Y,at.z()*16+1);}
    private static int state(String id){return REG.blockStates().decode(new StringTag(id));}
    private static CompoundTag compound(String snbt){
        var read=CommandSnbtPrefix.read(snbt,0).orElseThrow();assert read.end()==snbt.length()&&read.translation()==null;
        return(CompoundTag)read.value();
    }
    private static CompoundTag set(CompoundTag row,String key,Tag value){
        var f=new LinkedHashMap<>(row.children());f.put(key,value);return new CompoundTag(f);
    }
    private static void nativeFields()throws IOException{
        try(var r=new BufferedReader(new InputStreamReader(Objects.requireNonNull(StockCarriedSensorPendingTest.class
                .getResourceAsStream("/calcite/runtime/stock-carried-sensor-pending-26.4.1.tsv")),StandardCharsets.UTF_8))){
            cases=r.lines().filter(s->!s.startsWith("#")&&!s.isBlank()).map(s->{
                var parts=s.split("\\|",3);assert parts.length==3;return new Case(parts[0],compound(parts[1]),compound(parts[2]));
            }).toList();
            assert cases.size()==2;
        }
    }
    private static CompoundTag listener(BlockPos sensor,String event,int distance,int delay,boolean xAxis){
        var from=new ListTag(6,List.of(new DoubleTag(sensor.x()+.5-(xAxis?distance:0)),new DoubleTag(sensor.y()+.5),
                new DoubleTag(sensor.z()+.5-(xAxis?0:distance))));
        return new CompoundTag(Map.of("event",new CompoundTag(Map.of("game_event",new StringTag(event),"distance",new FloatTag(distance),"pos",from)),
                "selector",new CompoundTag(Map.of("tick",new LongTag(-1))),"event_delay",new IntTag(delay)));
    }
    private static CompoundTag row(ChunkPos at,int x,String id,int packed,CompoundTag data){
        var p=pos(at,x);var f=new LinkedHashMap<>(data.children());
        f.put("id",new StringTag(id));f.put("x",new IntTag(p.x()));f.put("y",new IntTag(p.y()));f.put("z",new IntTag(p.z()));
        f.put("keepPacked",new ByteTag((byte)packed));if(packed==0)f.put("components",new CompoundTag(Map.of()));
        return new CompoundTag(f);
    }
    private static CompoundTag normal(ChunkPos at,int x,int packed,Tag l){return row(at,x,SENSOR,packed,new CompoundTag(Map.of("last_vibration_frequency",new IntTag(0),"listener",l)));}
    private static RuntimePalette palette(){return new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);}
    private static ChunkNbtDocument document(ChunkPos at,RuntimePalette palette,List<Tag> rows){
        var doc=ChunkNbtDocument.createFull(at,-4).withSection(ChunkSectionNbt.create(SY)
                .withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),palette).withLight(true,new NibbleLayer(15)));
        var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
        f.put("block_entities",new ListTag(rows.isEmpty()?0:10,rows));return doc.withTag(new CompoundTag(f));
    }
    private static ChunkNbtDocument known(ChunkPos at){
        var p=palette();p.set(1,8,1,state(SENSOR));p.set(3,8,1,state(CAL));p.set(5,8,1,state(SENSOR));
        return document(at,p,List.of(row(at,1,SENSOR,1,at.equals(A)?cases.get(0).input():new CompoundTag(Map.of("listener",listener(pos(at,1),"minecraft:block_change",4,3,false)))),
                row(at,3,CAL,1,at.equals(A)?cases.get(1).input():new CompoundTag(Map.of("listener",listener(pos(at,3),"minecraft:block_destroy",8,5,true))))));
    }
    private static ChunkNbtDocument controls(){
        var p=palette();for(int x=0;x<=15;x++)p.set(x,8,1,state(SENSOR));
        p.set(0,8,1,state("minecraft:stone"));
        var rows=new ArrayList<Tag>();
        rows.add(normal(B,0,1,listener(pos(B,0),"minecraft:block_change",4,3,false))); // mismatch
        rows.add(normal(B,1,1,listener(pos(B,1),"minecraft:step",4,3,false))); // out of admitted source-less stock family
        var l2=listener(pos(B,2),"minecraft:block_change",4,3,false);
        rows.add(normal(B,2,1,set(l2,"event",set((CompoundTag)l2.children().get("event"),"distance",new FloatTag(3))))); // implausible
        var l3=listener(pos(B,3),"minecraft:block_change",4,3,false);
        rows.add(normal(B,3,1,set(l3,"selector",new CompoundTag(Map.of("tick",new LongTag(2))))));
        var l4=listener(pos(B,4),"minecraft:block_change",4,3,false);
        rows.add(normal(B,4,1,set(l4,"event",set((CompoundTag)l4.children().get("event"),"source",new IntArrayTag(new int[4])))));
        rows.add(normal(B,5,1,listener(pos(B,5),"minecraft:block_change",4,0,false))); // due event not admitted
        rows.add(normal(B,6,1,listener(pos(B,6),"minecraft:block_change",4,5,false))); // delay outside radius/path
        var l7=listener(pos(B,7),"minecraft:block_change",4,3,false);
        rows.add(normal(B,7,1,set(l7,"selector",new CompoundTag(Map.of("tick",new LongTag(1),"event",l7.children().get("event"))))));
        var l8=listener(pos(B,8),"minecraft:block_change",4,3,false);
        rows.add(normal(B,8,1,set(l8,"event",set((CompoundTag)l8.children().get("event"),"pos",new IntArrayTag(new int[]{1,2,3})))));
        rows.add(set(normal(B,9,1,listener(pos(B,9),"minecraft:block_change",4,3,false)),"fixture:extra",new IntTag(9)));
        var l10=listener(pos(B,10),"minecraft:block_change",4,3,false);
        rows.add(normal(B,10,1,l10));rows.add(normal(B,10,1,l10)); // duplicate
        rows.add(normal(B,11,1,listener(pos(B,11),"minecraft:block_change",9,3,false))); // normal radius
        return document(B,p,rows);
    }
    private static void write(Path folder,ChunkNbtDocument doc)throws IOException{
        var p=doc.position();try(var r=AnvilRegionFile.open(folder,p.regionX(),p.regionZ(),true)){doc.writeTo(r,AnvilCompression.DEFLATE,1);}
    }
    private static byte[] read(Path folder,ChunkPos p)throws IOException{
        try(var r=AnvilRegionFile.openReadOnly(folder,p.regionX(),p.regionZ())){return r.read(p).orElseThrow();}
    }
    private static CompoundTag after(Case c){
        var l=(CompoundTag)c.loaded().children().get("listener");var delay=((IntTag)l.children().get("event_delay")).value();
        return set(c.loaded(),"listener",set(l,"event_delay",new IntTag(delay-1)));
    }
    private static void verify(ChunkNbtDocument doc,int phase){
        var rows=(ListTag)doc.tag().children().get("block_entities");var expected=new ArrayList<Tag>();
        for(int n=0;n<2;n++){
            var c=cases.get(n);
            expected.add(row(A,1+2*n,c.id(),phase==0?1:0,phase==0?c.input():phase==1?c.loaded():after(c)));
        }
        assert rows.elements().equals(expected):rows;
        assert SavedPendingBlockEntity.waiting(doc)==(phase==0);
        var p=doc.section(SY).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()).orElseThrow();
        assert p.get(1,8,1)==state(SENSOR)&&p.get(3,8,1)==state(CAL)&&p.get(5,8,1)==state(SENSOR);
    }
    private static void verifyPacket(ChunkPacket packet){
        assert packet.blockEntities().equals(List.of(FreshStockLighting.project(A,row(A,1,SENSOR,0,cases.get(0).loaded())).orElseThrow(),
                FreshStockLighting.project(A,row(A,3,CAL,0,cases.get(1).loaded())).orElseThrow()));
    }
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable r){r.run();}public void shutdown(){}public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return false;}
    }
    private record Particle(Vec3 from,BlockPos to,int ticks){}
    public static void main(String[] args)throws Exception{
        nativeFields();var tmp=Files.createTempDirectory("stock-saved-carried-pending");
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
                try{storage.save(C,source,planned,new AtomicBoolean(true));throw new AssertionError("stale carried body saved");}
                catch(IOException expected){assert expected.getMessage().contains("changed after loading");}
                assert Arrays.equals(foreign.bytes(),read(folder,C))&&Arrays.equals(oldLog,Files.readAllBytes(log));
                before=Files.readAllBytes(region);var age=new AtomicLong(1360);
                try(var level=new TicketedStockLevel(1,1,storage,NO_GENERATION,new Immediate(),true,TICKS,age::get,BOUNDS)){
                    owner.rescueTick(1360);level.restoreTickets(around);
                    level.restoreTickets(List.of(new TicketSavedData.Restored(B,new Ticket(Type.PREGEN,33))));
                    for(var t:around)TicketedStockReadinessTest.install(level,t.position());
                    assert !level.blocksTicking(A);var full=level.full(A).orElseThrow();verify(full.document(),0);verifyPacket(full.packet());
                    verify(ChunkNbtDocument.read(read(folder,A)),0);byte[] packet=full.packet().encode();
                    var particles=new ArrayList<Particle>();
                    var world=new LivePlayWorld(level,true,pub->{if(pub.block()!=null)throw new AssertionError("no activation");});
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                        public void event(BlockPos p,int id,int data){throw new AssertionError();}
                        public void sound(BlockPos p,String id){throw new AssertionError();}
                        public void blockChanged(BlockPos p){throw new AssertionError();}
                    },new RandomGenerator(){public long nextLong(){throw new AssertionError("no vibration RNG");}},1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->REG.blockStates().decode(new StringTag(n)),fluids,64);
                    var vibrations=new LiveSavedVibrations(level,world,blocks);
                    vibrations.feedback((from,to,ticks)->{particles.add(new Particle(from,to,ticks));return true;});
                    vibrations.tick(Set.of());assert particles.isEmpty(); // actual scheduler excludes view-only columns
                    age.set(1361);owner.rescueTick(1361);
                    level.restoreTickets(List.of(new TicketSavedData.Restored(A,new Ticket(Type.FORCED,32))));
                    level.promoteWaitingBodies();level.settleBetweenTicks();assert level.blocksTicking(A)&&!level.entitiesTicking(A);
                    var active=level.full(A).orElseThrow();verify(active.document(),1);verifyPacket(active.packet());
                    assert Arrays.equals(packet,active.packet().encode());
                    var durable=ChunkNbtDocument.read(read(folder,A));verify(durable,1);StockRegionPassTest.verifyCheckpoint(log,List.of(durable));
                    age.set(1362);owner.rescueTick(1362);vibrations.tick(Set.of(NORMAL.chunk()));
                    assert particles.equals(List.of(new Particle(new Vec3(NORMAL.x()+.5,NORMAL.y()+.5,NORMAL.z()-2.5),NORMAL,3),
                            new Particle(new Vec3(CALIBRATED.x()-4.5,CALIBRATED.y()+.5,CALIBRATED.z()+.5),CALIBRATED,5))):particles;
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
                verify(storage.load(A).orElseThrow().document(),2);var oldLog=Files.readAllBytes(log);
                try(var level=new TicketedStockLevel(1,1,storage,NO_GENERATION,new Immediate(),true,TICKS,()->1363L,BOUNDS)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(A,new Ticket(Type.PREGEN,33))));
                    TicketedStockReadinessTest.install(level,A);assert !level.blocksTicking(A);verify(level.full(A).orElseThrow().document(),2);
                }
                assert Arrays.equals(after,read(folder,A))&&Arrays.equals(oldLog,Files.readAllBytes(log));
            }
            System.out.println("carried sensor pending stock: 2 native decoded source-less events, 13 controls, existing safe countdown/particle, no activation/RNG, exact journal/cold");
        }finally{try(var walk=Files.walk(tmp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
