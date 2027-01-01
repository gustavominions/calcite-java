package calcite;

import calcite.runtime.*;
import calcite.game.DroppedItem;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayJoinPackets.Difficulty;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Actual ordinary periodic checkpoint, two held saved entities. */
public final class OnlineEntityCheckpointLaneTest {
    static final String DIM="minecraft:overworld";
    static final ChunkPos A=new ChunkPos(0,0),B=new ChunkPos(1,0),OTHER=new ChunkPos(3,3);
    static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    static ListTag vector(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    static CompoundTag row(ChunkPos at,int age){
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("id",new StringTag("minecraft:item"));fields.put("UUID",new IntArrayTag(new int[]{0,1811,0,at.x()+1}));
        fields.put("Pos",vector(at.x()*16+8.5,64,at.z()*16+8.5));fields.put("NoGravity",new ByteTag((byte)1));
        new DroppedItem(new CompoundTag(Map.of("id",new StringTag("minecraft:stone"),"count",new IntTag(4))),5,age,0,null,null).saveFields(fields);
        return new CompoundTag(fields);
    }
    static Path entities(Path root){return root.resolve("dimensions/minecraft/overworld/entities");}
    static byte[] physical(Path root,ChunkPos pos)throws IOException{return OnlineFirstLevelSidecarReadTest.raw(entities(root),pos);}
    static CompoundTag body(Path world,ChunkPos at)throws IOException{return EntityChunkData.readCurrent(at,
            OnlineFirstLevelSidecarReadTest.decode(physical(world,at))).entities().getFirst();}
    static int age(Path world,ChunkPos at)throws IOException{return ((ShortTag)body(world,at).children().get("Age")).value();}
    public static int[] ages(Path world)throws IOException{return new int[]{age(world,A),age(world,B)};}
    static void equalAges(Path root,int[] first,int extra)throws IOException{
        check(age(root,A)==first[0]+extra&&age(root,B)==first[1]+extra,"physical ages "+Arrays.toString(ages(root))+" expected "+Arrays.toString(first)+" + "+extra);
    }
    static void level(Path world,long time,Difficulty difficulty)throws IOException{
        var data=LevelDatFile.readCurrent(world);
        check(data.time()==time&&data.difficulty().name().equalsIgnoreCase(difficulty.name()),"physical metadata "+data.time()+" "+data.difficulty());
    }
    public static void fixture(Path root,Path assets)throws Exception{
        StockWorldInitializer.createFlat(root,assets,42);
        var realm=root.resolve("dimensions/minecraft/overworld");
        var region=Files.createDirectories(realm.resolve("region"));
        for(int z=-3;z<=3;z++)for(int x=-3;x<=4;x++){
            var p=new ChunkPos(x,z);
            OnlineFirstLevelSidecarReadTest.write(region,p,OnlineFirstLevelSidecarReadTest.encode(OnlineFirstLevelSidecarReadTest.terrain(p)));
        }
        var store=new ItemEntityAnvil(Files.createDirectories(entities(root)));
        check(store.initializeIfAbsent(A,List.of(row(A,10)),1,()->{}),"first entity source");
        check(store.initializeIfAbsent(B,List.of(row(B,20)),1,()->{}),"second entity source");
        check(store.initializeIfAbsent(OTHER,List.of(row(OTHER,50)),1,()->{}),"unrelated entity source");
        var ticketData=new CompoundTag(Map.of("tickets",new ListTag(10,List.of(OnlineFirstLevelSidecarReadTest.ticket(A),OnlineFirstLevelSidecarReadTest.ticket(B)))));
        var tickets=Files.createDirectories(realm.resolve("data/minecraft")).resolve("chunk_tickets.dat");
        Files.write(tickets,AnvilCompression.GZIP.compress(OnlineFirstLevelSidecarReadTest.encode(new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",ticketData)))));
    }
    public static PreparedCohortService.TicketedWorld open(SavedWorldStart save,ExecutorService lane,Path assets,
            PinnedVanillaRegistrySnapshot registry,boolean candidate)throws Exception{
        return open(save,lane,assets,registry,candidate,()->{});
    }
    @FunctionalInterface public interface BeforeTurns {void run()throws IOException;}
    public static PreparedCohortService.TicketedWorld open(SavedWorldStart save,ExecutorService lane,Path assets,
            PinnedVanillaRegistrySnapshot registry,boolean candidate,BeforeTurns beforeTurns)throws Exception{
        save.enableTicketedBootstrap();
        var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(d,e)->{},new TickRate()::runs,true);
        factory.ordinaryEntityCheckpoints(candidate);
        var owner=factory.open(save,lane);
        beforeTurns.run();
        owner.bindFunctionRunner(ignored->{});
        owner.bindEntityIds(StockEntityCheckpointCohortIds.create(),1);
        owner.stockGameRules().set("random_tick_speed",0);owner.stockGameRules().set("spawn_mobs",0);
        var items=owner.liveItems(DIM).orElseThrow();
        for(int i=0;i<100&&items.views().size()<2;i++){step(owner);Thread.sleep(3);}
        check(items.views().size()==2,"actual saved resident bodies not loaded: "+items.views().size());
        // Let established forced holders and entity reads settle before overlap.
        for(int i=0;i<6;i++)step(owner);
        owner.checkpointLocalWorld();return owner;
    }
    public static void step(PreparedCohortService.TicketedWorld owner)throws IOException{
        owner.handedMillis(1000+owner.gameTime()*50);owner.settleBeforeGlobalPhase();owner.tick();
    }
    static void drain(ExecutorService lane)throws Exception{lane.submit(()->{}).get(10,TimeUnit.SECONDS);}
    static void proof(Path root,Path out,String phase)throws IOException{
        if(out==null)return;
        var folder=Files.createDirectories(out.resolve(phase));
        Files.copy(entities(root).resolve(A.regionFilename()),folder.resolve(A.regionFilename()),StandardCopyOption.REPLACE_EXISTING);
    }
    static void healthy(Path root,Path assets,PinnedVanillaRegistrySnapshot registry,Path out)throws Exception{
        fixture(root,assets);byte[] other=physical(root,OTHER);int[] base;
        long last;byte[] finalA,finalB;int[] firstPhysical,acceptedPhysical,coldPhysical;
        try(var save=SavedWorldStart.openWithPlayerPoseContinuity(root);var lane=Executors.newSingleThreadExecutor()){
            var owner=open(save,lane,assets,registry,true);
            try{
                base=ages(root);
                var gate=new StockEntityCheckpointPhysicalGate(save);
                byte[] before=Files.readAllBytes(root.resolve("level.dat"));
                byte[] a=physical(root,A),b=physical(root,B);
                firstPhysical=ages(root);proof(root,out,"held");
                step(owner);owner.changeDifficulty(Difficulty.HARD);long captured=owner.gameTime();
                try(var held=gate.hold()){
                    owner.bringAutosaveForward(1);check(owner.completedTick(6000),"actual periodic autosave");
                    held.await(); // actual preflight of the physical MCA while the sidecar monitor is held
                    check(Arrays.equals(a,physical(root,A))&&Arrays.equals(b,physical(root,B)),"no acknowledged prospective physical image");
                    check(Arrays.equals(before,Files.readAllBytes(root.resolve("level.dat"))),"metadata overtook pending sidecar");
                    try{save.close();throw new AssertionError("lease revoked beneath accepted entity writer");}
                    catch(IOException expected){check(expected.getMessage().contains("entity checkpoint"),"wrong close gate "+expected);}
                    owner.changeDifficulty(Difficulty.EASY);step(owner);step(owner);
                    check(owner.gameTime()==captured+2,"actual later gameplay ticks did not progress while physical write held");
                    check(!owner.completedTick(6000),"unexpected second autosave");
                    check(Arrays.equals(a,physical(root,A))&&Arrays.equals(b,physical(root,B))&&Arrays.equals(before,Files.readAllBytes(root.resolve("level.dat"))),"early physical or metadata publication");
                }
                drain(lane);equalAges(root,base,1);acceptedPhysical=ages(root);proof(root,out,"accepted");
                StockEntityCheckpointPhysicalGate.refuseEarlyMetadata(save);
                check(Arrays.equals(before,Files.readAllBytes(root.resolve("level.dat"))),"metadata must also await live owner acceptance");
                check(!owner.completedTick(6000),"collect earlier receipt without new checkpoint");
                drain(lane);level(root,captured,Difficulty.HARD);
                check(Arrays.equals(before,Files.readAllBytes(root.resolve("level.dat_old"))),"exact old primary backup");
                owner.checkpointLocalWorld();equalAges(root,base,3);
                finalA=physical(root,A);finalB=physical(root,B);
                last=owner.gameTime();level(root,last,Difficulty.EASY);
                owner.close();
            }catch(Throwable failure){
                try{owner.close();}catch(Throwable cleanup){if(cleanup!=failure)failure.addSuppressed(cleanup);}
                throw failure;
            }
        }
        equalAges(root,base,3);level(root,last,Difficulty.EASY);
        check(Arrays.equals(other,physical(root,OTHER)),"unrelated sidecar changed");
        try(var cold=SavedWorldStart.open(root)){
            equalAges(root,base,3);level(root,last,Difficulty.EASY);
            check(Arrays.equals(finalA,physical(root,A))&&Arrays.equals(finalB,physical(root,B)),"cold physical entity bytes changed");
            coldPhysical=ages(root);proof(root,out,"cold");
        }
        System.out.println("held\t"+firstPhysical[0]+"\t"+firstPhysical[1]);
        System.out.println("accepted\t"+acceptedPhysical[0]+"\t"+acceptedPhysical[1]);
        System.out.println("cold\t"+coldPhysical[0]+"\t"+coldPhysical[1]);
        System.out.println("actual ordinary autosave sidecar ages "+Arrays.toString(base)+" -> +1 -> +3, two later real ticks while physical write held, metadata only after receipt, cold exact");
    }
    static void failed(Path root,Path assets,PinnedVanillaRegistrySnapshot registry)throws Exception{
        fixture(root,assets);var save=SavedWorldStart.openWithPlayerPoseContinuity(root);boolean ownerFailed=false,closeFailed=false;
        byte[] before,changed,untouched;
        try(var lane=Executors.newSingleThreadExecutor()){
            var owner=open(save,lane,assets,registry,true);
            before=Files.readAllBytes(root.resolve("level.dat"));untouched=physical(root,B);
            var release=new CountDownLatch(1);
            lane.execute(()->{try{release.await();}catch(InterruptedException e){Thread.currentThread().interrupt();}});
            try{
                step(owner);owner.changeDifficulty(Difficulty.HARD);
                owner.bringAutosaveForward(1);check(owner.completedTick(6000),"accepted queued snapshot");
                changed=OnlineFirstLevelSidecarReadTest.encode(EntityChunkData.writeCurrent(A,List.of(row(A,123))));
                OnlineFirstLevelSidecarReadTest.write(entities(root),A,changed);
            }finally{release.countDown();}
            drain(lane);
            StockEntityCheckpointPhysicalGate.refuseEarlyMetadata(save);
            try{owner.completedTick(6000);}catch(IOException expected){ownerFailed=true;}
            try{owner.close();}catch(IOException|RuntimeException expected){closeFailed=true;}
            check(ownerFailed&&closeFailed,"stale exact source did not fence accepted checkpoint");
            check(Arrays.equals(changed,physical(root,A))&&Arrays.equals(untouched,physical(root,B)),"failed capture overwrote source/sibling");
            check(Arrays.equals(before,Files.readAllBytes(root.resolve("level.dat"))),"metadata published despite failed receipt");
        }finally{save.close();}
        try(var cold=SavedWorldStart.open(root)){
            check(Arrays.equals(changed,physical(root,A))&&Arrays.equals(untouched,physical(root,B))
                    &&Arrays.equals(before,Files.readAllBytes(root.resolve("level.dat"))),"cold refused source not retained");
        }
        System.out.println("stale worker CAS: receipt failed, sibling/changed source and old metadata retained on cold reopen");
    }
    public static void main(String... args)throws Exception{
        var cfg=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(cfg==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        Path assets=Path.of(cfg);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("online-entity-checkpoint");
        try{healthy(temp.resolve("healthy"),assets,registry,args.length==0?null:Path.of(args[0]));failed(temp.resolve("failed"),assets,registry);}
        finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
