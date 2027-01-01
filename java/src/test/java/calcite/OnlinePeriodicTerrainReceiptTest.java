package calcite;

import calcite.game.BlockPos;
import calcite.game.ScheduledBlockTicks;
import calcite.runtime.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayJoinPackets.Difficulty;
import calcite.world.*;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static calcite.OnlinePeriodicTerrainQueuesTest.*;

/** Whole actual ordinary dimension periodic terrain receipt. Earlier
 * physical rows are held while real later ticks/queue changes continue. */
public final class OnlinePeriodicTerrainReceiptTest {
    static final List<ChunkPos> HELD=List.of(new ChunkPos(0,0),new ChunkPos(1,0),new ChunkPos(32,0),new ChunkPos(33,0));
    static void fixture(Path root,Path assets)throws Exception{
        StockWorldInitializer.createFlat(root,assets,42);
        var folder=Files.createDirectories(region(root));
        for(int origin:new int[]{0,32})for(int z=-3;z<=3;z++)for(int x=origin-3;x<=origin+6;x++){
            var p=new ChunkPos(x,z);
            OnlineFirstLevelSidecarReadTest.write(folder,p,OnlineFirstLevelSidecarReadTest.encode(
                    new CompoundTag(new HashMap<>(OnlineFirstLevelSidecarReadTest.terrain(p).children()))));
        }
        var tickets=new CompoundTag(Map.of("tickets",new ListTag(10,HELD.stream().<Tag>map(OnlineFirstLevelSidecarReadTest::ticket).toList())));
        var path=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/data/minecraft")).resolve("chunk_tickets.dat");
        Files.write(path,AnvilCompression.GZIP.compress(OnlineFirstLevelSidecarReadTest.encode(new CompoundTag(Map.of("DataVersion",
                new IntTag(MinecraftProtocol.DATA_VERSION),"data",tickets)))));
    }
    static void witness(SavedWorldStart save,Runnable hold)throws Exception{
        var method=SavedWorldStart.class.getDeclaredMethod("observeStockTerrainCheckpointWrite",Runnable.class);
        method.setAccessible(true);method.invoke(save,hold);
    }
    static void encodingWitness(SavedWorldStart save,Runnable hold)throws Exception{
        var method=SavedWorldStart.class.getDeclaredMethod("observeStockTerrainCheckpointEncoding",Runnable.class);
        method.setAccessible(true);method.invoke(save,hold);
    }
    static void packedExact(Path world,ChunkPos at)throws IOException{
        byte[] expected=AnvilCompression.DEFLATE.compress(raw(world,at));
        try(var in=new java.io.RandomAccessFile(region(world).resolve(at.regionFilename()).toFile(),"r")){
            in.seek(4L*((at.x()&31)+(at.z()&31)*32));
            int where=in.readInt();check((where&255)>0,"missing physical compressed body");
            in.seek((where>>>8)*4096L);int length=in.readInt();
            check(length==expected.length+1&&in.readUnsignedByte()==AnvilCompression.DEFLATE.id(),"native inline compression changed");
            byte[] body=new byte[length-1];in.readFully(body);
            check(Arrays.equals(body,expected),"worker changed exact default Java zlib bytes");
        }
    }
    static void inhabit(PreparedCohortService.TicketedWorld owner,ChunkPos pos)throws Exception{
        var field=TicketedStockLevel.class.getDeclaredField("chunks");field.setAccessible(true);
        Object chunks=field.get(owner.level());
        var method=TicketedStockChunks.class.getDeclaredMethod("inhabit",ChunkPos.class);method.setAccessible(true);
        method.invoke(chunks,pos);
    }
    static TicketedStockChunks.Storage storage(SavedWorldStart save)throws Exception{
        var field=SavedWorldStart.class.getDeclaredField("stockBootstraps");field.setAccessible(true);
        var value=((Map<?,?>)field.get(save)).get(DIM);
        Method access=value.getClass().getDeclaredMethod("storage");access.setAccessible(true);
        return (TicketedStockChunks.Storage)access.invoke(value);
    }
    static long age(byte[] bytes)throws IOException{return ((LongTag)ChunkNbtDocument.read(bytes).tag().children().get("InhabitedTime")).value();}
    static void metadata(SavedWorldStart save)throws Exception{
        var field=SavedWorldStart.class.getDeclaredField("stockClockSave");field.setAccessible(true);
        var clock=(SavedWorldStart.StockClockSave)field.get(save);
        var inFlight=clock.getClass().getDeclaredField("inFlight");inFlight.setAccessible(true);
        var cut=(SavedWorldStart.StockClockSave.Checkpoint)inFlight.get(clock);
        check(cut!=null,"metadata cut absent");
        try{cut.publish();throw new AssertionError("metadata crossed physical but unaccepted terrain");}
        catch(IOException expected){check(expected.getMessage().contains("accepted terrain"),expected.toString());}
    }
    static void expected(Path root,ChunkPos at,int ageDelta,long base,long time,boolean younger)throws Exception{
        var bytes=raw(root,at);var doc=ChunkNbtDocument.read(bytes);
        var queues=SavedChunkTicks.stockOwner().read(at,doc.tag());
        check(doc.tag().children().get("LastUpdate").equals(new LongTag(time))&&age(bytes)==base+ageDelta,"terrain time or age cut "+at);
        var b=queues.blocks().stream().map(ScheduledBlockTicks.Saved::delay).toList();
        var f=queues.fluids().stream().map(ScheduledBlockTicks.Saved::delay).toList();
        check(b.equals(younger?List.of((int)(10000-time),(int)(10030-time)):List.of((int)(10000-time)))&&
                f.equals(List.of((int)(10002-time))),"terrain queue cut "+at+" "+b+" "+f);
    }
    static void proof(Path world,Path witness,String phase)throws IOException{
        if(witness==null)return;var dir=Files.createDirectories(witness.resolve(phase));
        for(int i=0;i<HELD.size();i++)Files.write(dir.resolve(i+".nbt"),raw(world,HELD.get(i)));
    }
    private static void healthy(Path root,Path assets,PinnedVanillaRegistrySnapshot registry,Path proof)throws Exception{
        Path world=root.resolve("world");fixture(world,assets);
            var bases=new LinkedHashMap<ChunkPos,Long>();var finalBodies=new LinkedHashMap<ChunkPos,byte[]>();
            try(var save=SavedWorldStart.openWithPlayerPoseContinuity(world);var lane=Executors.newSingleThreadExecutor();
                    var readers=Executors.newFixedThreadPool(2)){
                save.enableTicketedBootstrap();
                var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(d,e)->{},new TickRate()::runs,true);
                factory.ordinaryEntityCheckpoints(true);
                var owner=factory.open(save,lane);
                try(owner){
                    owner.bindFunctionRunner(ignored->{});owner.stockGameRules().set("random_tick_speed",0);owner.stockGameRules().set("spawn_mobs",0);
                    var simulation=simulation(owner);
                    var demanded=HELD.stream().map(at->new BlockPos.ChunkPos(at.x(),at.z())).toList();
                    for(int i=0;i<160&&!registered(simulation).containsAll(demanded);i++){step(owner);Thread.sleep(3);}
                    check(registered(simulation).containsAll(demanded),"loaded actual forced containers");
                    owner.checkpointLocalWorld();while(owner.gameTime()<120)step(owner);
                    check(owner.gameTime()==120,"captured turn");
                    var old=new LinkedHashMap<ChunkPos,byte[]>();
                    int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone")),order=0;
                    for(var at:HELD){
                        old.put(at,raw(world,at));bases.put(at,age(old.get(at)));
                        int x=at.x()*16;
                        check(simulation.scheduleBlock(new ScheduledBlockTicks.Tick(stone,new BlockPos(x+1,64,1),10000,0,order++)),"earlier block row");
                        check(simulation.scheduleFluid(new ScheduledBlockTicks.Tick(1,new BlockPos(x+2,64,1),10002,0,order++)),"earlier fluid row");
                    }
                    inhabit(owner,HELD.getFirst());inhabit(owner,HELD.getFirst());
                    proof(world,proof,"before");
                    byte[] level=Files.readAllBytes(world.resolve("level.dat"));
                    var enteredEncode=new CountDownLatch(1);var releaseEncode=new CountDownLatch(1);
                    var entered=new CountDownLatch(1);var release=new CountDownLatch(1);
                    var first=new AtomicBoolean();var encodes=new AtomicInteger();var opens=new AtomicInteger();
                    Thread tickOwner=Thread.currentThread();
                    encodingWitness(save,()->{
                        check(Thread.currentThread()!=tickOwner&&!Thread.holdsLock(save),"DEFLATE remained on world tick/monitor");
                        if(encodes.incrementAndGet()==1){
                            enteredEncode.countDown();
                            try{check(releaseEncode.await(12,TimeUnit.SECONDS),"held encoding blocked world");}
                            catch(InterruptedException e){Thread.currentThread().interrupt();throw new AssertionError(e);}
                        }
                    });
                    witness(save,()->{
                        check(encodes.get()==HELD.size(),"physical region opened before complete cut was encoded");
                        opens.incrementAndGet();
                        if(first.compareAndSet(false,true)){
                            entered.countDown();
                            try{check(release.await(12,TimeUnit.SECONDS),"held physical terrain worker blocked world");}
                            catch(InterruptedException e){Thread.currentThread().interrupt();throw new AssertionError(e);}
                        }
                    });
                    Future<Optional<FreshStockLighting.Full>> overlap;
                    try{
                        owner.changeDifficulty(Difficulty.HARD);owner.bringAutosaveForward(1);
                        check(owner.completedTick(6000),"periodic owner did not hand whole terrain cut");
                        check(enteredEncode.await(5,TimeUnit.SECONDS)&&opens.get()==0,"actual encoder not held before any MCA open");
                        for(var at:HELD)check(Arrays.equals(raw(world,at),old.get(at)),"old terrain changed before encoding release");
                        try{save.close();throw new AssertionError("lease released beneath periodic terrain");}
                        catch(IOException expected){check(expected.getMessage().contains("terrain checkpoint"),expected.toString());}
                        var store=storage(save);var at=HELD.getFirst();
                        var started=new CountDownLatch(1);
                        overlap=readers.submit(()->{started.countDown();return store.load(at);});
                        check(started.await(5,TimeUnit.SECONDS),"same-region physical reader absent");
                        var independent=readers.submit(()->store.load(new ChunkPos(-1,0)));
                        check(independent.get(3,TimeUnit.SECONDS).isPresent(),"independent physical read blocked by disk worker");
                        check(simulation.scheduleBlock(new ScheduledBlockTicks.Tick(stone,new BlockPos(at.x()*16+3,64,1),10030,0,order++)),"younger live block row");
                        inhabit(owner,at);inhabit(owner,HELD.get(2)); // previously clean age row becomes dirty
                        step(owner);step(owner);
                        check(owner.gameTime()==122&&!overlap.isDone()&&opens.get()==0,"later ticks or encoding barrier failed");
                        check(!owner.completedTick(6000),"unexpected second autosave");
                        check(Arrays.equals(level,Files.readAllBytes(world.resolve("level.dat"))),"early level metadata");
                        releaseEncode.countDown();
                        check(entered.await(5,TimeUnit.SECONDS)&&encodes.get()==HELD.size(),"real file writer did not follow complete encoding");
                        check(!overlap.isDone(),"overlapping reader crossed held physical open");
                        for(var p:HELD)check(Arrays.equals(raw(world,p),old.get(p)),"held earlier region changed before release");
                    }finally{releaseEncode.countDown();release.countDown();}
                    lane.submit(()->{}).get(10,TimeUnit.SECONDS);
                    check(overlap.get(10,TimeUnit.SECONDS).isPresent()&&opens.get()==2,"same-region reader or region groups did not finish");
                    for(var at:HELD){expected(world,at,at.equals(HELD.getFirst())?2:0,bases.get(at),120,false);packedExact(world,at);}
                    proof(world,proof,"cut");
                    metadata(save);
                    owner.completedTick(6000);lane.submit(()->{}).get(10,TimeUnit.SECONDS);
                    check(LevelDatFile.readCurrent(world).time()==120&&Arrays.equals(level,Files.readAllBytes(world.resolve("level.dat_old"))),"captured level/backup");
                    owner.checkpointLocalWorld();
                    for(var at:HELD){
                        expected(world,at,at.equals(HELD.getFirst())?3:at.equals(HELD.get(2))?1:0,bases.get(at),122,at.equals(HELD.getFirst()));
                        finalBodies.put(at,raw(world,at));
                    }
                    proof(world,proof,"next");
                }
            }
            try(var cold=SavedWorldStart.open(world)){
                check(cold.metadata().time()==122,"younger cold level");
                for(var at:HELD)check(Arrays.equals(raw(world,at),finalBodies.get(at)),"cold terrain row "+at);
            }
            System.out.println("actual ordinary periodic terrain: four DEFLATE encodes on worker before two MCA opens; encoder and physical worker separately held; two real later ticks, independent read, overlapping wait, exact raw and compressed bytes, younger queue/age and cold metadata");
    }

    private static PreparedCohortService.TicketedWorld queuedOwner(SavedWorldStart save,Path assets,
            PinnedVanillaRegistrySnapshot registry,ExecutorService lane)throws Exception{
        save.enableTicketedBootstrap();
        var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(d,e)->{},new TickRate()::runs,true);
        factory.ordinaryEntityCheckpoints(true);
        var owner=factory.open(save,lane);
        owner.bindFunctionRunner(ignored->{});owner.stockGameRules().set("random_tick_speed",0);owner.stockGameRules().set("spawn_mobs",0);
        var sim=simulation(owner);var demanded=HELD.stream().map(at->new BlockPos.ChunkPos(at.x(),at.z())).toList();
        for(int i=0;i<160&&!registered(sim).containsAll(demanded);i++){step(owner);Thread.sleep(3);}
        check(registered(sim).containsAll(demanded),"loaded actual forced containers");
        owner.checkpointLocalWorld();while(owner.gameTime()<120)step(owner);
        int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone")),order=0;
        for(var at:HELD){
            int x=at.x()*16;
            check(sim.scheduleBlock(new ScheduledBlockTicks.Tick(stone,new BlockPos(x+1,64,1),10000,0,order++)),"earlier block row");
            check(sim.scheduleFluid(new ScheduledBlockTicks.Tick(1,new BlockPos(x+2,64,1),10002,0,order++)),"earlier fluid row");
        }
        return owner;
    }

    static void stale(Path world,Path assets,PinnedVanillaRegistrySnapshot registry)throws Exception{
        fixture(world,assets);
        try(var save=SavedWorldStart.openWithPlayerPoseContinuity(world);var lane=Executors.newSingleThreadExecutor()){
            var owner=queuedOwner(save,assets,registry,lane);
            try(owner){
                var before=new LinkedHashMap<ChunkPos,byte[]>();for(var at:HELD)before.put(at,raw(world,at));
                byte[] level=Files.readAllBytes(world.resolve("level.dat"));var at=HELD.getFirst();
                var changed=ChunkNbtDocument.read(before.get(at));var fields=new LinkedHashMap<>(changed.tag().children());
                fields.put("LastUpdate",new LongTag(99));byte[] outside=changed.withTag(new CompoundTag(fields)).bytes();
                try(var gate=new calcite.OnlineStockSavedDataCheckpointTest.Gate(lane)){
                    owner.bringAutosaveForward(1);check(owner.completedTick(6000),"actual stale terrain cut");
                    OnlineFirstLevelSidecarReadTest.write(region(world),at,outside);
                }
                lane.submit(()->{}).get(10,TimeUnit.SECONDS);
                try{owner.completedTick(6000);throw new AssertionError("stale terrain accepted");}
                catch(IOException failure){check(failure.getMessage().contains("superseded"),failure.toString());}
                check(Arrays.equals(raw(world,at),outside)&&Arrays.equals(raw(world,HELD.get(1)),before.get(HELD.get(1)))&&
                        Arrays.equals(level,Files.readAllBytes(world.resolve("level.dat"))),"stale group or metadata changed");
                for(var pos:HELD.subList(2,4))expected(world,pos,0,age(before.get(pos)),120,false);
                OnlineFirstLevelSidecarReadTest.write(region(world),at,before.get(at));owner.checkpointLocalWorld();
                for(var pos:HELD)expected(world,pos,0,age(before.get(pos)),120,false);
            }
        }
        System.out.println("actual stale first-region terrain refusal; healthy successor accepted; metadata unchanged, exact source restored and all rows retried");
    }


    /** The earlier failure is first reported through a real overlapping
     * editable holder read, not the global collector. Its completed receipt
     * cannot be mistaken for an accepted save or hold a later cut hostage. */
    static void indirectRefusal(Path world,Path assets,PinnedVanillaRegistrySnapshot registry)throws Exception{
        fixture(world,assets);
        try(var save=SavedWorldStart.openWithPlayerPoseContinuity(world);var lane=Executors.newSingleThreadExecutor()){
            var owner=queuedOwner(save,assets,registry,lane);
            try(owner){
                var before=new LinkedHashMap<ChunkPos,byte[]>();
                for(var at:HELD)before.put(at,raw(world,at));
                byte[] level=Files.readAllBytes(world.resolve("level.dat")),backup=Files.readAllBytes(world.resolve("level.dat_old"));
                var at=HELD.getFirst();
                var doc=ChunkNbtDocument.read(before.get(at));var fields=new LinkedHashMap<>(doc.tag().children());
                fields.put("LastUpdate",new LongTag(99));byte[] outside=doc.withTag(new CompoundTag(fields)).bytes();
                try(var gate=new OnlineStockSavedDataCheckpointTest.Gate(lane)){
                    owner.bringAutosaveForward(1);check(owner.completedTick(6000),"actual overlapping stale terrain cut");
                    OnlineFirstLevelSidecarReadTest.write(region(world),at,outside);
                }
                lane.submit(()->{}).get(10,TimeUnit.SECONDS);
                try{owner.level().editable(at);throw new AssertionError("overlapping editable read accepted stale terrain");}
                catch(IOException expected){check(expected.getMessage().contains("superseded"),expected.toString());}
                try{owner.completedTick(6000);throw new AssertionError("refused generation stranded after the overlapping read");}
                catch(IOException expected){check(expected.getMessage().contains("checkpoint generation")&&expected.getMessage().contains("not accepted"),expected.toString());}
                check(Arrays.equals(raw(world,at),outside)&&Arrays.equals(raw(world,HELD.get(1)),before.get(HELD.get(1)))&&
                        Arrays.equals(level,Files.readAllBytes(world.resolve("level.dat")))&&Arrays.equals(backup,Files.readAllBytes(world.resolve("level.dat_old"))),
                        "overlapping refusal changed source/suffix metadata");
                for(var pos:HELD.subList(2,4))expected(world,pos,0,age(before.get(pos)),120,false);
                OnlineFirstLevelSidecarReadTest.write(region(world),at,before.get(at));
                owner.checkpointLocalWorld();
                for(var pos:HELD)expected(world,pos,0,age(before.get(pos)),120,false);
                check(LevelDatFile.readCurrent(world).time()==120,"following source-restored checkpoint did not persist");
            }
        }
        try(var cold=SavedWorldStart.open(world)){
            check(cold.metadata().time()==120,"source-restored cut did not reopen");
            for(var pos:HELD)check(ChunkNbtDocument.read(raw(world,pos)).tag().children().get("LastUpdate").equals(new LongTag(120)),"cold repaired row "+pos);
        }
        System.out.println("actual overlapping stale holder read consumed first terrain failure; exact refused metadata retired; source-restored next checkpoint and four cold rows");
    }

    static void encodeRefusal(Path world,Path assets,PinnedVanillaRegistrySnapshot registry)throws Exception{
        fixture(world,assets);
        var before=new LinkedHashMap<ChunkPos,byte[]>();
        try(var save=SavedWorldStart.openWithPlayerPoseContinuity(world);var lane=Executors.newSingleThreadExecutor()){
            var owner=queuedOwner(save,assets,registry,lane);var store=storage(save);
            try(owner){
                for(var at:HELD)before.put(at,raw(world,at));
                var mcas=new LinkedHashMap<Path,byte[]>();
                for(var at:HELD){var path=region(world).resolve(at.regionFilename());mcas.putIfAbsent(path,Files.readAllBytes(path));}
                byte[] level=Files.readAllBytes(world.resolve("level.dat")),backup=Files.readAllBytes(world.resolve("level.dat_old"));
                var calls=new AtomicInteger();var opens=new AtomicInteger();
                encodingWitness(save,()->{
                    if(calls.incrementAndGet()==3)throw new java.io.UncheckedIOException(new IOException("injected native-style encode refusal"));
                });
                witness(save,opens::incrementAndGet);
                owner.bringAutosaveForward(1);check(owner.completedTick(6000),"actual encoding refusal cut");
                lane.submit(()->{}).get(10,TimeUnit.SECONDS);
                try{owner.completedTick(6000);throw new AssertionError("encoding refusal accepted");}
                catch(java.io.UncheckedIOException expected){check(expected.getCause().getMessage().contains("encode refusal"),expected.toString());}
                check(calls.get()==3&&opens.get()==0,"a physical write was attempted after pre-encode refusal");
                for(var entry:mcas.entrySet())check(Arrays.equals(entry.getValue(),Files.readAllBytes(entry.getKey())),"encoding refusal changed whole MCA");
                check(Arrays.equals(level,Files.readAllBytes(world.resolve("level.dat")))&&Arrays.equals(backup,Files.readAllBytes(world.resolve("level.dat_old"))),"encoding refusal changed level/backup");
                for(var at:HELD)check(store.load(at).isPresent()&&Arrays.equals(raw(world,at),before.get(at)),"encoding refusal was dirty/fenced");
                owner.checkpointLocalWorld();
                for(var at:HELD){expected(world,at,0,age(before.get(at)),120,false);packedExact(world,at);}
            }
        }
        try(var cold=SavedWorldStart.open(world)){
            check(cold.metadata().time()==120,"cold retry metadata");
            for(var at:HELD)expected(world,at,0,age(before.get(at)),120,false);
        }
        System.out.println("native-style injected third encode refusal: no MCA open/write or level/backup; clean reads and all four actual physical/cold retries");
    }

    static void faultWorker(Path world,Path assets,PinnedVanillaRegistrySnapshot registry)throws Exception{
        var save=SavedWorldStart.openWithPlayerPoseContinuity(world);
        try(var lane=Executors.newSingleThreadExecutor()){
            var owner=queuedOwner(save,assets,registry,lane);var store=storage(save);
            byte[] level=Files.readAllBytes(world.resolve("level.dat"));
            Path first=region(world).resolve(HELD.getFirst().regionFilename());
            byte[] old=Files.readAllBytes(first);var bodies=new LinkedHashMap<ChunkPos,byte[]>();
            for(var at:HELD)bodies.put(at,raw(world,at));
            try(var gate=new calcite.OnlineStockSavedDataCheckpointTest.Gate(lane)){
                owner.bringAutosaveForward(1);check(owner.completedTick(6000),"actual terrain fault cut");
                System.out.println("TERRAIN_CAP_READY "+ProcessHandle.current().pid()+" "+AnvilRegionFile.HEADER_BYTES);System.out.flush();
                check(System.in.read()>=0,"external cap unavailable");
            }
            lane.submit(()->{}).get(10,TimeUnit.SECONDS);
            try{store.load(HELD.getFirst());throw new AssertionError("read crossed pending partial terrain");}
            catch(IOException expected){check(expected.getMessage().contains("fenced"),expected.toString());}
            try{owner.completedTick(6000);throw new AssertionError("capped terrain succeeded");}
            catch(SavedWorldStart.SaveWriteUncertain expected){
                check(expected.part()==SavedWorldStart.SaveWriteUncertain.Part.TERRAIN&&String.valueOf(expected.getCause()).contains("File too large"),
                        "not actual EFBIG terrain "+expected.getCause());
            }
            check(Arrays.equals(level,Files.readAllBytes(world.resolve("level.dat")))&&Arrays.equals(old,Files.readAllBytes(first)),"old terrain or metadata changed");
            for(var at:HELD)check(Arrays.equals(raw(world,at),bodies.get(at)),"fenced terrain suffix changed");
            try{store.load(HELD.getFirst());throw new AssertionError("sticky terrain fence bypassed");}
            catch(IOException expected){check(expected.getMessage().contains("fenced"),expected.toString());}
            try{owner.close();}catch(IOException expected){check(expected.getMessage().contains("fenced"),expected.toString());}
        }finally{save.close();}
        System.out.println("actual kernel terrain EFBIG after handoff; immediate sticky terrain fence, whole MCA and metadata unchanged, suffix untouched");
    }

    public static void main(String[] args)throws Exception{
        String given=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(given==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(given);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        if(args.length==2){
            Path world=Path.of(args[1]);
            switch(args[0]){
                case "--seed-fault"->fixture(world,assets);
                case "--fault-worker"->faultWorker(world,assets,registry);
                case "--cold-retry"->{
                    try(var save=SavedWorldStart.openWithPlayerPoseContinuity(world);var lane=Executors.newSingleThreadExecutor()){
                        var owner=queuedOwner(save,assets,registry,lane);
                        try(owner){owner.checkpointLocalWorld();for(var at:HELD)expected(world,at,0,0,120,false);}
                    }
                    System.out.println("fresh uncapped actual terrain owner retried four exact scheduled rows");
                }
                default->throw new IllegalArgumentException("unknown periodic terrain fixture mode");
            }
            return;
        }
        Path root=Files.createTempDirectory("stock-terrain-receipt");
        try{
            if(!Files.getFileStore(root).supportsFileAttributeView("unix")){
                calcite.test.StandaloneSkip.missing("exclusive unix terrain inode identity");return;
            }
            healthy(Files.createDirectory(root.resolve("healthy")),assets,registry,args.length==0?null:Path.of(args[0]));
            stale(root.resolve("stale"),assets,registry);
            indirectRefusal(root.resolve("indirect-refusal"),assets,registry);
            encodeRefusal(root.resolve("encode-refusal"),assets,registry);
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
