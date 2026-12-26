package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.game.MovementShapeCatalog;
import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** Native fresh DUMMY promotion in a current FULL holder, distinct from loading a typed saved row. */
public final class StockFreshPendingContainerTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos A=new ChunkPos(138,138),B=new ChunkPos(145,138),C=new ChunkPos(150,138);
    private static final int SY=4,Y=72;
    private static final IntTag MARKER=new IntTag(503);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final TicketedStockChunks.Generate NO_GENERATION=p->{throw new AssertionError("unexpected generation");};
    private static final BlockPos EDIT=new BlockPos(A.x()*16+1,Y,A.z()*16+7);
    private record Case(String id,String block,CompoundTag fresh){}
    private static List<Case> cases()throws IOException{
        var result=new ArrayList<Case>();
        try(var in=new BufferedReader(new InputStreamReader(Objects.requireNonNull(StockFreshPendingContainerTest.class
                .getResourceAsStream("/calcite/runtime/stock-fresh-pending-26.4.1.tsv")),StandardCharsets.UTF_8))){
            for(String line;(line=in.readLine())!=null;){
                if(line.startsWith("#")||line.isBlank())continue;
                var cols=line.split("\\|",3);assert cols.length==3;
                var read=CommandSnbtPrefix.read(cols[2],0).orElseThrow();assert read.translation()==null&&read.end()==cols[2].length();
                result.add(new Case(cols[0],cols[1],(CompoundTag)read.value()));
            }
        }
        assert result.size()==19;return List.copyOf(result);
    }
    private static int x(int n){return 1+2*(n%8);}
    private static int z(int n){return 1+2*(n/8);}
    private static int block(String name){return REG.blockStates().decode(new StringTag(name));}
    private static int state(String name){
        if(name.endsWith("campfire")||name.endsWith("furnace")||name.endsWith("smoker"))
            return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag(name),
                    "properties",new CompoundTag(Map.of("lit",new StringTag("false"))))));
        return block(name);
    }
    private static Tag i(int v){return new IntTag(v);}
    private static Tag b(int v){return new ByteTag((byte)v);}
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable r){r.run();}public void shutdown(){}public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return false;}
    }
    private static CompoundTag dummy(ChunkPos at,int x,int z){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("DUMMY"));
        f.put("x",i(at.x()*16+x));f.put("y",i(Y));f.put("z",i(at.z()*16+z));f.put("keepPacked",b(1));
        return new CompoundTag(f);
    }
    private static CompoundTag set(CompoundTag row,String key,Tag value){
        var f=new LinkedHashMap<>(row.children());f.put(key,value);return new CompoundTag(f);
    }
    private static CompoundTag fresh(ChunkPos at,Case c,int x,int z){
        var f=new LinkedHashMap<>(c.fresh().children());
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
        for(int n=0;n<cases.size();n++){palette.set(x(n),8,z(n),state(cases.get(n).block()));rows.add(dummy(at,x(n),z(n)));}
        palette.set(1,8,7,block("minecraft:stone"));return body(at,palette,rows);
    }
    private static ChunkNbtDocument controls(){
        var palette=palette();for(int x=1;x<=15;x+=2)palette.set(x,8,1,block("minecraft:hopper"));
        palette.set(1,8,1,block("minecraft:stone"));palette.set(13,8,1,block("minecraft:shulker_box"));
        palette.set(15,8,1,block("minecraft:daylight_detector"));
        var rows=new ArrayList<Tag>();
        rows.add(dummy(B,1,1)); // not a block entity
        rows.add(dummy(B,3,1));rows.add(dummy(B,3,1)); // duplicate
        rows.add(set(dummy(B,5,1),"fixture:extra",MARKER));
        rows.add(set(dummy(B,7,1),"keepPacked",i(1))); // non-Byte remains outside the packed lane
        rows.add(set(dummy(B,9,1),"keepPacked",b(0)));
        rows.add(set(dummy(B,11,1),"x",new LongTag(B.x()*16+11)));
        rows.add(set(set(dummy(B,13,1),"id",new StringTag("minecraft:shulker_box")),"fixture:extra",MARKER)); // unsupported typed field remains packed
        rows.add(dummy(B,15,1)); // unsupported fresh type stays packed
        palette.set(1,8,3,block("minecraft:oak_shelf"));rows.add(dummy(B,1,3));rows.add(dummy(B,1,3)); // duplicate shelf
        palette.set(3,8,3,block("minecraft:sculk_sensor"));rows.add(set(dummy(B,3,3),"listener",new CompoundTag(Map.of()))); // DUMMY cannot carry loaded event data
        palette.set(5,8,3,block("minecraft:lectern"));rows.add(set(dummy(B,5,3),"keepPacked",i(1)));
        palette.set(7,8,3,block("minecraft:decorated_pot"));rows.add(set(dummy(B,7,3),"x",new LongTag(B.x()*16+7)));
        palette.set(9,8,3,block("minecraft:calibrated_sculk_sensor"));rows.add(set(dummy(B,9,3),"fixture:extra",MARKER));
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
            var want=pending?dummy(A,x(n),z(n)):fresh(A,c,x(n),z(n));
            assert actual.equals(want):"pending fresh "+n+": "+actual;
            assert palette.get(x(n),8,z(n))==state(c.block());
        }
        assert SavedPendingBlockEntity.waiting(doc)==pending;
        assert palette.get(1,8,7)==block(edit);
    }
    private static void verifyPacket(ChunkPacket packet,List<Case> cases){
        assert packet.blockEntities().size()==cases.size():packet.blockEntities();
        for(int n=0;n<cases.size();n++)assert packet.blockEntities().get(n).equals(
                FreshStockLighting.project(A,fresh(A,cases.get(n),x(n),z(n))).orElseThrow()):"projection "+n;
    }
    private static void menus(LivePlayWorld world,TicketedStockLevel level,List<Case> cases,StockStationRecipes recipes)throws IOException{
        var stations=new LiveStockStations(world,level,null,recipes);
        for(int n=0;n<cases.size();n++){
            var c=cases.get(n);var p=new BlockPos(A.x()*16+x(n),Y,A.z()*16+z(n));
            switch(c.id()){
                case "minecraft:hopper","minecraft:shulker_box" -> {
                    var kind=c.id().endsWith("hopper")?StockStorageMenu.Kind.HOPPER:StockStorageMenu.Kind.SHULKER;
                    var menu=new StockStorageMenu(world,List.of(p),kind,null);
                    for(int k=0;k<kind.size;k++)assert menu.slot(k)==null;
                }
                case "minecraft:furnace","minecraft:blast_furnace","minecraft:smoker","minecraft:brewing_stand" -> {
                    var menu=stations.menu(p).orElseThrow();
                    for(int k=0;k<menu.size();k++)assert menu.slot(k)==null;
                    assert menu.speed()==1;
                    for(int d:menu.data())assert d==0;
                    if(c.id().endsWith("brewing_stand"))assert menu.totalBrew()==0&&menu.totalFuel()==0; // fresh, not loaded fallback
                    else assert menu.recipesUsed().isEmpty();
                }
            }
        }
    }
    private static int kind(String name){return REG.blockType(REG.blockStates().decode(new StringTag(name)));}
    private static void signals(LivePlayWorld world,List<Case> cases)throws IOException{
        var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int limit){throw new AssertionError("unexpected fluid");}
            public void event(BlockPos p,int id,int data){}
            public void sound(BlockPos p,String id){}
            public void blockChanged(BlockPos p){}
        },new Random(7),1,2,false,false,false);
        var blocks=new LiveBlockUpdates(world,StockFreshPendingContainerTest::kind,fluids,64);
        var analog=new LiveAnalogOutputs(world,blocks::name,blocks::prop,blocks::conductor);
        for(int n=0;n<cases.size();n++){
            var c=cases.get(n);var p=new BlockPos(A.x()*16+x(n),Y,A.z()*16+z(n));int st=world.state(p).orElseThrow();
            switch(c.id()){
                case "minecraft:chiseled_bookshelf","minecraft:lectern","minecraft:decorated_pot",
                     "minecraft:sculk_sensor","minecraft:calibrated_sculk_sensor" ->
                    {assert analog.output(p,st,Direction.NORTH).orElseThrow()==0;}
            }
        }
    }
    private static ChunkNbtDocument foreign(ChunkNbtDocument doc){
        var f=new LinkedHashMap<>(doc.tag().children());f.put("fixture:foreign",i(7));return doc.withTag(new CompoundTag(f));
    }
    public static void main(String[] args)throws Exception{
        var bundle=System.getenv("CALCITE_TEST_SERVER_JAR");var registry=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(bundle==null||registry==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_SERVER_JAR and CALCITE_TEST_REGISTRY_SNAPSHOT");return;}
        var recipes=StockStationRecipes.load(Path.of(bundle),PinnedVanillaRegistrySnapshot.load(Path.of(registry)));
        var cases=cases();var tmp=Files.createTempDirectory("stock-fresh-pending-container");
        try{
            var root=Files.createDirectory(tmp.resolve("world"));var logs=Files.createDirectory(tmp.resolve("logs"));
            SavedWorldStartTest.setUp(root);var folder=root.resolve("dimensions/minecraft/overworld/region");
            var original=known(A,cases);var untouched=controls();var stale=known(C,cases);write(folder,original);write(folder,untouched);write(folder,stale);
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
                var graph=new ChunkDistanceManager();
                try(var chunks=new TicketedStockChunks(graph,storage,NO_GENERATION,new Immediate(),true,TICKS,()->1360L,BOUNDS,p->{},e->{})){
                    graph.addTicket(C.pack(),new Ticket(Type.PREGEN,33));while(graph.update()){}
                    assert chunks.advance(C,true)&&chunks.ready(C).isEmpty();graph.removeTicket(C.pack(),Type.PREGEN,33);while(graph.update()){}chunks.reap();
                    assert Arrays.equals(stale.bytes(),raw(folder,C))&&Arrays.equals(oldLog,Files.readAllBytes(log));
                }
                var source=storage.load(C).orElseThrow().document();
                var planned=SavedPendingBlockEntity.afterMarks(source,SavedChunkFeed.decodeStock(source,BOUNDS).world()).orElseThrow();
                write(folder,changed);
                try{storage.save(C,source,planned,new java.util.concurrent.atomic.AtomicBoolean(true));throw new AssertionError("stale fresh DUMMY plan saved");}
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
                    // the pending rows must nevertheless remain exactly the raw markers.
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
                    var live=new LivePlayWorld(level,true,published->{});menus(live,level,cases,recipes);signals(live,cases);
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
                    verifyPacket(level.full(A).orElseThrow().packet(),cases);var live=new LivePlayWorld(level,true,published->{});menus(live,level,cases,recipes);signals(live,cases);
                }
                assert Arrays.equals(after,raw(folder,A))&&Arrays.equals(oldLog,Files.readAllBytes(log));
            }
            System.out.println("stock fresh pending container: native fresh_of 19 real stock blocks, 15 untouched controls, read-only packet and actual block-body promotion/menus, exact durable journal/cold; no gameplay ticks or proto/typed packed expansion");
        }finally{try(var walk=Files.walk(tmp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
