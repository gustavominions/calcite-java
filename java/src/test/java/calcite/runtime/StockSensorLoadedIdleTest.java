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

/** Native stock idle sensor load fields, without touching events or activating listeners. */
public final class StockSensorLoadedIdleTest {
    private static final String DIM="minecraft:overworld",SENSOR="sculk_sensor",CAL="calibrated_sculk_sensor";
    private static final String FREQ="last_vibration_frequency";
    private static final ChunkPos A=new ChunkPos(138,138),B=new ChunkPos(145,138),C=new ChunkPos(150,138);
    private static final int SY=4,Y=72;
    private static final IntTag MARKER=new IntTag(473);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final TicketedStockChunks.Generate NO_GENERATION=p->{throw new AssertionError("unexpected generation");};
    private static final BlockPos EDIT=new BlockPos(A.x()*16+1,Y,A.z()*16+7);
    private static int block(String name){return REG.blockStates().decode(new StringTag(name));}
    private static Map<String,Tag> fields(Object... pairs){
        var f=new LinkedHashMap<String,Tag>();for(int i=0;i<pairs.length;i+=2)f.put((String)pairs[i],(Tag)pairs[i+1]);return f;
    }
    private static Tag i(int v){return new IntTag(v);}
    private static Tag b(int v){return new ByteTag((byte)v);}
    private static int sense(String id,String phase){
        var props=fields("sculk_sensor_phase",new StringTag(phase),"power",new StringTag(phase.equals("active")?"11":"0"),
                "waterlogged",new StringTag("false"));
        if(id.equals(CAL))props.put("facing",new StringTag("north"));
        return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+id),"properties",new CompoundTag(props))));
    }
    private static CompoundTag listener(Tag tick,Tag delay){
        var f=new LinkedHashMap<String,Tag>();f.put("selector",new CompoundTag(Map.of("tick",tick)));
        if(delay!=null)f.put("event_delay",delay);return new CompoundTag(f);
    }
    private static final CompoundTag IDLE=listener(new LongTag(-1),i(0));
    private static CompoundTag delayFirst(Tag tick,Tag delay){
        return new CompoundTag(fields("event_delay",delay,"selector",new CompoundTag(Map.of("tick",tick))));
    }
    private static final CompoundTag IDLE_DELAY_FIRST=delayFirst(new LongTag(-1),i(0));
    private record Case(String id,String phase,Tag freq,Tag listener,int expected,CompoundTag expectedListener){}
    private static final List<Case> CASES=List.of(
            new Case(SENSOR,"active",new FloatTag(12.8f),null,12,IDLE),
            new Case(CAL,"active",new LongTag(4294967303L),listener(i(0),null),7,IDLE),
            new Case(SENSOR,"cooldown",new ShortTag((short)4),IDLE,4,IDLE),
            new Case(CAL,"inactive",null,null,0,IDLE),
            new Case(SENSOR,"active",b(3),listener(new FloatTag(-1.9f),new DoubleTag(.9)),3,IDLE),
            new Case(CAL,"active",i(13),listener(new LongTag(23),i(0)),13,IDLE),
            new Case(SENSOR,"active",null,IDLE,0,IDLE),
            new Case(CAL,"active",new DoubleTag(9.75),delayFirst(new ShortTag((short)17),new LongTag(4294967296L)),9,IDLE_DELAY_FIRST),
            new Case(SENSOR,"active",new FloatTag(4.9f),listener(new DoubleTag(2.3),null),4,IDLE),
            new Case(SENSOR,"inactive",i(6),IDLE,6,IDLE),
            new Case(CAL,"cooldown",new LongTag(12),null,12,IDLE),
            new Case(SENSOR,"active",new DoubleTag(.55),listener(new LongTag(-1),b(0)),0,IDLE));
    private static int x(int n){return 1+2*(n%8);}
    private static int z(int n){return 1+2*(n/8);}
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable r){r.run();}public void shutdown(){}public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return false;}
    }
    private static CompoundTag row(ChunkPos at,String id,int x,int z,Tag freq,Tag listener){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:"+id));
        f.put("x",i(at.x()*16+x));f.put("y",i(Y));f.put("z",i(at.z()*16+z));f.put("keepPacked",b(0));
        f.put("fixture:row",MARKER);if(freq!=null)f.put(FREQ,freq);if(listener!=null)f.put("listener",listener);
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
            var c=CASES.get(n);palette.set(x(n),8,z(n),sense(c.id(),c.phase()));rows.add(row(at,c.id(),x(n),z(n),c.freq(),c.listener()));
        }
        palette.set(1,8,7,block("minecraft:stone"));return body(at,palette,rows);
    }
    private static CompoundTag event(){
        return new CompoundTag(fields("game_event",new StringTag("minecraft:block_change"),
                "distance",new FloatTag(2),"pos",new ListTag(6,List.of(new DoubleTag(B.x()*16+7.5),new DoubleTag(Y+.5),new DoubleTag(B.z()*16+3.5)))));
    }
    private static ChunkNbtDocument controls(){
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
        for(int x=1;x<=15;x+=2){palette.set(x,8,1,sense(SENSOR,"inactive"));palette.set(x,8,3,sense(CAL,"inactive"));}
        palette.set(1,8,1,block("minecraft:stone"));palette.set(15,8,3,block("minecraft:sculk_shrieker"));
        var rows=new ArrayList<Tag>();var freq=new ShortTag((short)3);
        rows.add(row(B,SENSOR,1,1,freq,null));
        rows.add(row(B,SENSOR,3,1,freq,null));rows.add(row(B,SENSOR,3,1,freq,IDLE));
        rows.add(set(row(B,SENSOR,5,1,freq,null),"keepPacked",b(1)));
        rows.add(row(B,SENSOR,7,1,new StringTag("wrong"),null));
        rows.add(row(B,SENSOR,9,1,new DoubleTag(Double.NaN),null));
        rows.add(row(B,SENSOR,11,1,freq,new StringTag("wrong listener")));
        rows.add(row(B,SENSOR,13,1,freq,new CompoundTag(Map.of("selector",new CompoundTag(Map.of())))));
        rows.add(row(B,SENSOR,15,1,freq,listener(new LongTag(-1),i(1)))); // delayed with no event
        rows.add(row(B,CAL,1,3,freq,new CompoundTag(fields("event",event(),"selector",new CompoundTag(Map.of("tick",new LongTag(-1))),"event_delay",i(2)))));
        rows.add(row(B,CAL,3,3,freq,new CompoundTag(fields("selector",new CompoundTag(fields("event",event(),"tick",new LongTag(42))),"event_delay",i(0)))));
        rows.add(row(B,CAL,5,3,freq,set(IDLE,"fixture:listener",MARKER)));
        rows.add(row(B,CAL,7,3,freq,set(IDLE,"selector",new CompoundTag(fields("tick",new LongTag(-1),"fixture:selector",MARKER)))));
        rows.add(set(row(B,CAL,9,3,freq,null),"x",new LongTag(B.x()*16+9)));
        rows.add(set(row(B,CAL,11,3,freq,null),"components",new CompoundTag(Map.of("fixture:block",MARKER))));
        rows.add(set(row(B,CAL,13,3,freq,null),"LootTable",new StringTag("qa:container")));
        rows.add(row(B,"sculk_shrieker",15,3,freq,null));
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
            var want=row(A,c.id(),x(n),z(n),i(c.expected()),c.expectedListener());assert actual.equals(want):"sensor "+n+": "+actual;
            var order=new ArrayList<>(row(A,c.id(),x(n),z(n),c.freq(),c.listener()).children().keySet());
            for(String key:List.of(FREQ,"listener"))if(!order.contains(key))order.add(key);
            assert new ArrayList<>(actual.children().keySet()).equals(order):actual;
            if(c.listener() instanceof CompoundTag listener){
                var listenerOrder=new ArrayList<>(listener.children().keySet());
                if(!listenerOrder.contains("event_delay"))listenerOrder.add("event_delay");
                assert new ArrayList<>(((CompoundTag)actual.children().get("listener")).children().keySet()).equals(listenerOrder);
            }
            assert palette.get(x(n),8,z(n))==sense(c.id(),c.phase());
        }
        assert palette.get(1,8,7)==block(edit);
    }
    private static int kind(String name){return REG.blockType(REG.blockStates().decode(new StringTag(name)));}
    private static void signals(LivePlayWorld world,TicketedStockLevel level)throws IOException{
        var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int limit){throw new AssertionError("unexpected fluid");}
            public void event(BlockPos p,int id,int data){}
            public void sound(BlockPos p,String id){}
            public void blockChanged(BlockPos p){}
        },new Random(7),1,2,false,false,false);
        var blocks=new LiveBlockUpdates(world,StockSensorLoadedIdleTest::kind,fluids,64);
        var analog=new LiveAnalogOutputs(world,blocks::name,blocks::prop,blocks::conductor);
        var vibrations=new LiveSavedVibrations(level,world,blocks);
        vibrations.feedback((from,to,delay)->{throw new AssertionError("idle listener emitted a particle");});
        for(int n=0;n<CASES.size();n++){
            var c=CASES.get(n);var p=new BlockPos(A.x()*16+x(n),Y,A.z()*16+z(n));int s=world.state(p).orElseThrow();
            assert analog.output(p,s,Direction.NORTH).orElseThrow()==(c.phase().equals("active")?c.expected():0):"saved analog "+n;
            var row=world.blockEntity(p).orElseThrow();assert vibrations.tickRow(p.chunk(),row);assert world.blockEntity(p).orElseThrow().equals(row);
        }
    }
    private static ChunkNbtDocument foreign(ChunkNbtDocument doc){
        var f=new LinkedHashMap<>(doc.tag().children());f.put("fixture:foreign",i(7));return doc.withTag(new CompoundTag(f));
    }
    public static void main(String[] args)throws Exception{
        var tmp=Files.createTempDirectory("stock-sensor-loaded-idle");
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
                try(var chunks=new TicketedStockChunks(graph,storage,NO_GENERATION,new Immediate(),true,TICKS,()->1320L,BOUNDS,p->{},e->{})){
                    graph.addTicket(C.pack(),new Ticket(Type.PREGEN,33));while(graph.update()){}
                    assert chunks.advance(C,true)&&chunks.ready(C).isEmpty();graph.removeTicket(C.pack(),Type.PREGEN,33);while(graph.update()){}chunks.reap();
                    assert Arrays.equals(stale.bytes(),raw(folder,C))&&Arrays.equals(oldLog,Files.readAllBytes(log));
                }
                var source=storage.load(C).orElseThrow().document();
                var planned=SavedPendingBlockEntity.normalizeActive(source,SavedChunkFeed.decodeStock(source,BOUNDS).world()).orElseThrow();
                write(folder,changed);
                try{storage.save(C,source,planned,new java.util.concurrent.atomic.AtomicBoolean(true));throw new AssertionError("stale sensor idle plan saved");}
                catch(IOException expected){assert expected.getMessage().contains("changed after loading"):expected;}
                assert Arrays.equals(changed.bytes(),raw(folder,C))&&Arrays.equals(oldLog,Files.readAllBytes(log));
                before=Files.readAllBytes(path);var time=new AtomicLong(1320);
                try(var level=new TicketedStockLevel(1,1,storage,NO_GENERATION,new Immediate(),true,TICKS,time::get,BOUNDS)){
                    owner.rescueTick(1320);level.restoreTickets(List.of(new TicketSavedData.Restored(A,new Ticket(Type.PREGEN,33)),
                            new TicketSavedData.Restored(B,new Ticket(Type.PREGEN,33))));
                    TicketedStockReadinessTest.install(level,A);assert !level.blocksTicking(A)&&!level.entitiesTicking(A);
                    var active=level.full(A).orElseThrow();verify(active.document(),"minecraft:stone");
                    var committed=ChunkNbtDocument.read(raw(folder,A));verify(committed,"minecraft:stone");
                    assert loaded.packet().blockEntities().equals(active.packet().blockEntities());
                    assert committed.tag().children().get("LastUpdate").equals(new LongTag(1320));
                    StockRegionPassTest.verifyCheckpoint(log,List.of(committed));
                    TicketedStockReadinessTest.install(level,B);assert !level.blocksTicking(B);
                    afterB=raw(folder,B);
                    assert ChunkNbtDocument.read(afterB).tag().children().get("block_entities").equals(untouched.tag().children().get("block_entities"));
                    var live=new LivePlayWorld(level,true,published->{});signals(live,level);
                    assert Arrays.equals(committed.bytes(),raw(folder,A));
                    time.set(1321);owner.rescueTick(1321);assert live.replace(EDIT,block("minecraft:glass")).isPresent();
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
                try(var level=new TicketedStockLevel(1,1,storage,NO_GENERATION,new Immediate(),true,TICKS,()->1322L,BOUNDS)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(A,new Ticket(Type.PREGEN,33))));
                    TicketedStockReadinessTest.install(level,A);assert !level.blocksTicking(A);
                    signals(new LivePlayWorld(level,true,published->{}),level);
                }
                assert Arrays.equals(after,raw(folder,A))&&Arrays.equals(oldLog,Files.readAllBytes(log));
            }
            System.out.println("stock sensor loaded idle: 12 native regular/calibrated cases, 17 preserved controls including carried/selected events, real analog and idle checks, stable packet, physical withdrawal/stale/journal/cold; no event activation");
        }finally{try(var walk=Files.walk(tmp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
