package calcite;

import calcite.game.BlockPos;
import calcite.game.ScheduledBlockTicks;
import calcite.runtime.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayJoinPackets.Difficulty;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static calcite.OnlinePeriodicTerrainQueuesTest.check;
import static calcite.OnlinePeriodicTerrainQueuesTest.step;
import static calcite.OnlinePeriodicTerrainQueuesTest.registered;
import static calcite.OnlinePeriodicTerrainReceiptTest.HELD;
import static calcite.OnlinePeriodicTerrainReceiptTest.witness;
import static calcite.OnlinePeriodicTerrainReceiptTest.encodingWitness;
import static calcite.OnlinePeriodicTerrainReceiptTest.age;
import static calcite.OnlinePeriodicTerrainReceiptTest.metadata;

/** Real three-stock-dimension periodic source admission and combined receipt. */
public final class OnlineMultiDimensionTerrainReceiptTest {
    private static final List<String> DIMENSIONS=List.of("minecraft:overworld","minecraft:the_nether","minecraft:the_end");
    private static Path folder(Path root,String d){return root.resolve("dimensions/minecraft/"+d.substring(d.indexOf(':')+1)+"/region");}
    private static byte[] raw(Path root,String d,ChunkPos at)throws IOException{return OnlineFirstLevelSidecarReadTest.raw(folder(root,d),at);}
    private static void write(Path root,String d,ChunkPos at,byte[] body)throws IOException{
        OnlineFirstLevelSidecarReadTest.write(folder(root,d),at,body);
    }
    static void fixture(Path root,Path assets)throws Exception{
        StockWorldInitializer.createFlat(root,assets,42);
        for(String d:DIMENSIONS){
            var dir=Files.createDirectories(folder(root,d));
            for(int origin:new int[]{0,32})for(int z=-3;z<=3;z++)for(int x=origin-3;x<=origin+6;x++){
                var at=new ChunkPos(x,z);var document=ChunkNbtDocument.createFull(at,d.equals(DIMENSIONS.getFirst())?-4:0);
                var tags=new HashMap<>(document.tag().children());tags.put("isLightOn",new ByteTag((byte)1));
                OnlineFirstLevelSidecarReadTest.write(dir,at,OnlineFirstLevelSidecarReadTest.encode(new CompoundTag(tags)));
            }
            var tickets=new CompoundTag(Map.of("tickets",new ListTag(10,HELD.stream().<Tag>map(OnlineFirstLevelSidecarReadTest::ticket).toList())));
            var path=Files.createDirectories(dir.getParent().resolve("data/minecraft")).resolve("chunk_tickets.dat");
            Files.write(path,AnvilCompression.GZIP.compress(OnlineFirstLevelSidecarReadTest.encode(new CompoundTag(Map.of(
                    "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",tickets)))));
        }
    }
    static TicketedStockWorld.MultiDimension multi(PreparedCohortService.TicketedWorld owner)throws Exception{
        for(var f:owner.getClass().getDeclaredFields())if(f.getType()==TicketedStockWorld.MultiDimension.class){f.setAccessible(true);return (TicketedStockWorld.MultiDimension)f.get(owner);}
        throw new AssertionError("no actual multi-world owner");
    }
    static List<String> order(TicketedStockWorld.MultiDimension multi)throws Exception{
        var f=TicketedStockWorld.MultiDimension.class.getDeclaredField("dimensions");f.setAccessible(true);
        var result=((Map<?,?>)f.get(multi)).keySet().stream().map(Object::toString).toList();
        check(new HashSet<>(result).equals(new HashSet<>(DIMENSIONS)),"three actual stock dimensions absent");
        return result;
    }
    static void inhabit(TicketedStockSimulation sim,ChunkPos at)throws Exception{
        var f=TicketedStockSimulation.class.getDeclaredField("level");f.setAccessible(true);
        var g=TicketedStockLevel.class.getDeclaredField("chunks");g.setAccessible(true);
        var m=TicketedStockChunks.class.getDeclaredMethod("inhabit",ChunkPos.class);m.setAccessible(true);m.invoke(g.get(f.get(sim)),at);
    }
    static TicketedStockChunks.Storage storage(SavedWorldStart save,String d)throws Exception{
        var f=SavedWorldStart.class.getDeclaredField("stockBootstraps");f.setAccessible(true);
        var value=((Map<?,?>)f.get(save)).get(d);var method=value.getClass().getDeclaredMethod("storage");method.setAccessible(true);
        return (TicketedStockChunks.Storage)method.invoke(value);
    }
    static PreparedCohortService.TicketedWorld queued(SavedWorldStart save,Path assets,PinnedVanillaRegistrySnapshot registry,ExecutorService lane)throws Exception{
        save.enableTicketedBootstrap();
        var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(d,e)->{},new TickRate()::runs,true);
        factory.ordinaryEntityCheckpoints(true);
        var owner=factory.open(save,lane);boolean success=false;
        try{
            owner.bindFunctionRunner(ignored->{});owner.stockGameRules().set("random_tick_speed",0);owner.stockGameRules().set("spawn_mobs",0);
            var multi=multi(owner);var dims=order(multi);
            var demanded=HELD.stream().map(at->new BlockPos.ChunkPos(at.x(),at.z())).toList();
            for(int i=0;i<220;i++){
                boolean ready=true;
                for(String d:dims)ready&=registered(multi.simulation(d)).containsAll(demanded);
                if(ready)break;step(owner);Thread.sleep(3);
            }
            for(String d:dims)check(registered(multi.simulation(d)).containsAll(demanded),"actual forced containers missing "+d);
            owner.checkpointLocalWorld();while(owner.gameTime()<120)step(owner);check(owner.gameTime()==120,"initial reference tick");
            int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
            for(String d:dims){
                var sim=multi.simulation(d);int order=0;
                for(var at:HELD){
                    int x=at.x()*16;
                    check(sim.scheduleBlock(new ScheduledBlockTicks.Tick(stone,new BlockPos(x+1,64,1),10000,0,order++)),"earlier block "+d);
                    check(sim.scheduleFluid(new ScheduledBlockTicks.Tick(1,new BlockPos(x+2,64,1),10002,0,order++)),"earlier fluid "+d);
                }
            }
            success=true;return owner;
        }finally{if(!success)owner.close();}
    }
    record Row(String dimension,ChunkPos pos){}
    static Map<Row,byte[]> snapshot(Path world)throws IOException{
        var before=new LinkedHashMap<Row,byte[]>();for(String d:DIMENSIONS)for(var at:HELD)before.put(new Row(d,at),raw(world,d,at));return before;
    }
    static void exact(Path world,Map<Row,byte[]> bodies)throws IOException{
        for(var e:bodies.entrySet())check(Arrays.equals(e.getValue(),raw(world,e.getKey().dimension(),e.getKey().pos())),"unexpected physical "+e.getKey());
    }
    static void expected(Path root,Row row,byte[] before,long time,int delta,boolean younger)throws Exception{
        var bytes=raw(root,row.dimension,row.pos);var doc=ChunkNbtDocument.read(bytes);
        var queues=SavedChunkTicks.stockOwner().read(row.pos,doc.tag());
        check(doc.tag().children().get("LastUpdate").equals(new LongTag(time))&&age(bytes)==age(before)+delta,"terrain time/age "+row);
        var b=queues.blocks().stream().map(ScheduledBlockTicks.Saved::delay).toList();
        var f=queues.fluids().stream().map(ScheduledBlockTicks.Saved::delay).toList();
        check(b.equals(younger?List.of((int)(10000-time),(int)(10030-time)):List.of((int)(10000-time)))&&f.equals(List.of((int)(10002-time))),"terrain queue "+row+" "+b+" "+f);
    }
    static void proof(Path world,Path target,String phase)throws IOException{
        if(target==null)return;
        for(String d:DIMENSIONS){
            var dir=Files.createDirectories(target.resolve(d.substring(d.indexOf(':')+1)).resolve(phase));
            for(int i=0;i<HELD.size();i++)Files.write(dir.resolve(i+".nbt"),raw(world,d,HELD.get(i)));
        }
    }
    static void healthy(Path world,Path assets,PinnedVanillaRegistrySnapshot registry,Path proof)throws Exception{
        fixture(world,assets);Map<Row,byte[]> finalRows;
        try(var save=SavedWorldStart.openWithPlayerPoseContinuity(world);var lane=Executors.newSingleThreadExecutor();var reads=Executors.newFixedThreadPool(3)){
            try(var owner=queued(save,assets,registry,lane)){
                var multi=multi(owner);var dims=order(multi);String first=dims.get(0),middle=dims.get(1),last=dims.get(2);var at=HELD.getFirst();
                var before=snapshot(world);proof(world,proof,"before");
                for(String d:dims){inhabit(multi.simulation(d),at);inhabit(multi.simulation(d),at);}
                byte[] level=Files.readAllBytes(world.resolve("level.dat"));
                var encodes=new AtomicInteger();var opens=new AtomicInteger();var entered=new CountDownLatch(1);var release=new CountDownLatch(1);
                encodingWitness(save,encodes::incrementAndGet);
                witness(save,()->{
                    check(encodes.get()==12,"all three dimensions not encoded before first physical group");
                    if(opens.incrementAndGet()==3){
                        entered.countDown();
                        try{check(release.await(15,TimeUnit.SECONDS),"middle dimension blocked the world");}
                        catch(InterruptedException ex){Thread.currentThread().interrupt();throw new AssertionError(ex);}
                    }
                });
                Future<Optional<FreshStockLighting.Full>> overlap,suffix;
                try{
                    owner.changeDifficulty(Difficulty.HARD);owner.bringAutosaveForward(1);check(owner.completedTick(6000),"actual multi-dimension autosave");
                    check(entered.await(6,TimeUnit.SECONDS),"combined cut did not reach middle dimension");
                    for(var row:before.keySet())if(row.dimension.equals(first))
                        expected(world,row,before.get(row),120,row.pos.equals(at)?2:0,false);
                    else check(Arrays.equals(raw(world,row.dimension,row.pos),before.get(row)),"later dimension changed before physical turn");
                    var firstStore=storage(save,first);var midStore=storage(save,middle);var lastStore=storage(save,last);
                    var firstRead=reads.submit(()->firstStore.load(at));
                    check(firstRead.get(3,TimeUnit.SECONDS).isPresent(),"equal coordinate in accepted other dimension blocked");
                    var started=new CountDownLatch(2);
                    overlap=reads.submit(()->{started.countDown();return midStore.load(at);});
                    suffix=reads.submit(()->{started.countDown();return lastStore.load(at);});
                    check(started.await(3,TimeUnit.SECONDS),"actual overlapping readers absent");
                    var independent=reads.submit(()->midStore.load(new ChunkPos(-1,0)));
                    check(independent.get(3,TimeUnit.SECONDS).isPresent(),"disjoint same-dimension physical read blocked");
                    int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
                    for(String d:dims){
                        var sim=multi.simulation(d);
                        check(sim.scheduleBlock(new ScheduledBlockTicks.Tick(stone,new BlockPos(3,64,1),10030,0,8)),"younger row "+d);
                        inhabit(sim,at);inhabit(sim,HELD.get(2));
                    }
                    step(owner);step(owner);check(owner.gameTime()==122&&!overlap.isDone()&&!suffix.isDone(),"later tick or dimension barrier failed");
                    check(!owner.completedTick(6000)&&Arrays.equals(level,Files.readAllBytes(world.resolve("level.dat"))),"metadata crossed middle dimension");
                }finally{release.countDown();}
                lane.submit(()->{}).get(15,TimeUnit.SECONDS);
                check(overlap.get(6,TimeUnit.SECONDS).isPresent()&&suffix.get(6,TimeUnit.SECONDS).isPresent()&&opens.get()==6,"global cut did not complete all groups");
                for(var row:before.keySet())expected(world,row,before.get(row),120,row.pos.equals(at)?2:0,false);
                proof(world,proof,"cut");metadata(save);
                owner.completedTick(6000);lane.submit(()->{}).get(15,TimeUnit.SECONDS);
                check(LevelDatFile.readCurrent(world).time()==120&&Arrays.equals(level,Files.readAllBytes(world.resolve("level.dat_old"))),"captured global metadata and backup");
                owner.checkpointLocalWorld();
                for(var row:before.keySet())expected(world,row,before.get(row),122,row.pos.equals(at)?3:row.pos.equals(HELD.get(2))?1:0,row.pos.equals(at));
                proof(world,proof,"next");finalRows=snapshot(world);
            }
        }
        try(var cold=SavedWorldStart.open(world)){check(cold.metadata().time()==122,"global cold clock");exact(world,finalRows);}
        System.out.println("three actual dimensions, 12 FULLs/6 MCA groups, complete encoder then ordered independent physical reads, two later ticks, exact earlier/younger queues & age, global metadata/cold");
    }
    static byte[] changed(byte[] body)throws IOException{
        var doc=ChunkNbtDocument.read(body);var f=new LinkedHashMap<>(doc.tag().children());f.put("LastUpdate",new LongTag(99));return doc.withTag(new CompoundTag(f)).bytes();
    }
    static void stale(Path world,Path assets,PinnedVanillaRegistrySnapshot registry)throws Exception{
        fixture(world,assets);
        try(var save=SavedWorldStart.openWithPlayerPoseContinuity(world);var lane=Executors.newSingleThreadExecutor()){
            try(var owner=queued(save,assets,registry,lane)){
                var multi=multi(owner);var dims=order(multi);String middle=dims.get(1),last=dims.get(2);var at=HELD.getFirst();
                var before=snapshot(world);var lastKey=new Row(last,at);var midKey=new Row(middle,at);
                var opens=new AtomicInteger();witness(save,opens::incrementAndGet);
                // A stale final selected dimension BEFORE all-valid capture
                // must not submit even the healthy first dimension.
                write(world,last,at,changed(before.get(lastKey)));
                check(!multi.beginOrdinaryTerrainCheckpoint(lane),"stale final dimension handed an earlier prefix");
                lane.submit(()->{}).get(5,TimeUnit.SECONDS);check(opens.get()==0,"aborted stage opened a physical writer");
                write(world,last,at,before.get(lastKey));exact(world,before);
                byte[] level=Files.readAllBytes(world.resolve("level.dat")),outside=changed(before.get(midKey));
                try(var gate=new OnlineStockSavedDataCheckpointTest.Gate(lane)){
                    owner.bringAutosaveForward(1);check(owner.completedTick(6000),"stale middle cut was not handed");
                    write(world,middle,at,outside);
                }
                lane.submit(()->{}).get(15,TimeUnit.SECONDS);
                try{owner.completedTick(6000);throw new AssertionError("stale middle dimension accepted global metadata");}
                catch(IOException expected){check(expected.getMessage().contains("superseded"),expected.toString());}
                for(var row:before.keySet()){
                    if(row.dimension.equals(middle)&&row.pos.equals(at))check(Arrays.equals(raw(world,middle,at),outside),"stale raw source overwritten");
                    else if(row.dimension.equals(middle)&&row.pos.equals(HELD.get(1)))check(Arrays.equals(raw(world,middle,row.pos),before.get(row)),"same-region stale group partially accepted");
                    else expected(world,row,before.get(row),120,0,false);
                }
                check(Arrays.equals(level,Files.readAllBytes(world.resolve("level.dat"))),"global metadata published after stale group");
                write(world,middle,at,before.get(midKey));owner.checkpointLocalWorld();
                for(var row:before.keySet())expected(world,row,before.get(row),120,0,false);
            }
        }
        try(var cold=SavedWorldStart.open(world)){check(cold.metadata().time()==120,"cold retry global time");}
        System.out.println("all-valid last-dimension stale admission refused zero opens; posthandoff middle stale group, earlier/later healthy receipts accepted, metadata blocked, 12 exact cold retries");
    }
    static void faultWorker(Path world,Path assets,PinnedVanillaRegistrySnapshot registry)throws Exception{
        var save=SavedWorldStart.openWithPlayerPoseContinuity(world);
        try(var lane=Executors.newSingleThreadExecutor()){
            var owner=queued(save,assets,registry,lane);var multi=multi(owner);var dims=order(multi);
            String first=dims.getFirst(),middle=dims.get(1);
            var before=snapshot(world);var oldMcas=new LinkedHashMap<Path,byte[]>();
            for(var row:before.keySet())if(!row.dimension.equals(first)){
                var path=folder(world,row.dimension).resolve(row.pos.regionFilename());oldMcas.putIfAbsent(path,Files.readAllBytes(path));
            }
            byte[] level=Files.readAllBytes(world.resolve("level.dat")),backup=Files.readAllBytes(world.resolve("level.dat_old"));
            Files.write(world.resolveSibling("old-level.bin"),level);Files.writeString(world.resolveSibling("prefix-dimension.txt"),first);
            var opens=new AtomicInteger();
            witness(save,()->{
                if(opens.incrementAndGet()==3){
                    System.out.println("TERRAIN_MULTI_CAP_READY "+ProcessHandle.current().pid()+" "+AnvilRegionFile.HEADER_BYTES);System.out.flush();
                    try{check(System.in.read()>=0,"external kernel cap unavailable");}
                    catch(IOException ex){throw new java.io.UncheckedIOException(ex);}
                }
            });
            owner.bringAutosaveForward(1);check(owner.completedTick(6000),"actual combined terrain fault cut");
            lane.submit(()->{}).get(30,TimeUnit.SECONDS);
            try{storage(save,middle).load(HELD.getFirst());throw new AssertionError("physical ambiguous middle write did not fence before collector");}
            catch(IOException expected){check(expected.getMessage().contains("fenced"),expected.toString());}
            try{owner.completedTick(6000);throw new AssertionError("actual kernel fault published metadata");}
            catch(SavedWorldStart.SaveWriteUncertain expected){
                check(expected.part()==SavedWorldStart.SaveWriteUncertain.Part.TERRAIN&&String.valueOf(expected.getCause()).contains("File too large"),"not actual middle EFBIG "+expected);
            }
            var pending=SavedWorldStart.class.getDeclaredField("stockTerrainCheckpoint");pending.setAccessible(true);
            check(pending.get(save)==null&&opens.get()==3,"global collector lost an accepted dimension or wrote suffix");
            var levelField=TicketedStockSimulation.class.getDeclaredField("level");levelField.setAccessible(true);
            var held=(TicketedStockLevel)levelField.get(multi.simulation(first));
            for(var row:before.keySet()){
                if(row.dimension.equals(first)){
                    expected(world,row,before.get(row),120,0,false);
                    check(Arrays.equals(held.full(row.pos).orElseThrow().document().bytes(),raw(world,first,row.pos)),"accepted live prefix not transferred");
                }else check(Arrays.equals(raw(world,row.dimension,row.pos),before.get(row)),"fenced physical suffix changed");
            }
            for(var entry:oldMcas.entrySet())check(Arrays.equals(entry.getValue(),Files.readAllBytes(entry.getKey())),"whole suffix MCA changed");
            check(Arrays.equals(level,Files.readAllBytes(world.resolve("level.dat")))&&Arrays.equals(backup,Files.readAllBytes(world.resolve("level.dat_old"))),"global failed metadata changed");
            try{owner.close();}catch(IOException expected){check(expected.getMessage().contains("fenced"),expected.toString());}
        }finally{save.close();}
        System.out.println("actual middle-dimension kernel EFBIG: accepted four physical AND live prefix FULLs; all eight suffix bodies/whole MCA/metadata unchanged, global receipt retired and sticky fence");
    }
    static void coldFault(Path world)throws Exception{
        String prefix=Files.readString(world.resolveSibling("prefix-dimension.txt"));
        try(var save=SavedWorldStart.open(world)){
            check(Arrays.equals(Files.readAllBytes(world.resolveSibling("old-level.bin")),Files.readAllBytes(world.resolve("level.dat"))),"cold fault metadata");
            for(String d:DIMENSIONS)for(var at:HELD){
                var doc=ChunkNbtDocument.read(raw(world,d,at));var queues=SavedChunkTicks.stockOwner().read(at,doc.tag());
                if(d.equals(prefix)){
                    check(doc.tag().children().get("LastUpdate").equals(new LongTag(120))&&queues.blocks().size()==1&&queues.blocks().getFirst().delay()==9880&&queues.fluids().size()==1&&queues.fluids().getFirst().delay()==9882,"cold accepted prefix");
                }else check(queues.blocks().isEmpty()&&queues.fluids().isEmpty(),"cold untouched suffix");
            }
        }
        System.out.println("fresh uncapped cold world retains four actual accepted prefix rows and eight untouched suffix rows");
    }
    public static void main(String[] args)throws Exception{
        String given=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(given==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        Path assets=Path.of(given);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        if(args.length==2){
            Path world=Path.of(args[1]);
            switch(args[0]){
                case "--seed-fault"->fixture(world,assets);
                case "--fault-worker"->faultWorker(world,assets,registry);
                case "--cold-fault"->coldFault(world);
                default->throw new IllegalArgumentException("unknown multi-dimension fault fixture mode");
            }
            return;
        }
        Path root=Files.createTempDirectory("stock-multi-terrain");
        try{
            if(!Files.getFileStore(root).supportsFileAttributeView("unix")){calcite.test.StandaloneSkip.missing("exclusive unix terrain inode identity");return;}
            healthy(root.resolve("healthy"),assets,registry,args.length==0?null:Path.of(args[0]));
            stale(root.resolve("stale"),assets,registry);
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
