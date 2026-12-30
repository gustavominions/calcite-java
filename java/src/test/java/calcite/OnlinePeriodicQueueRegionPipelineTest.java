package calcite;

import calcite.game.BlockPos;
import calcite.game.ScheduledBlockTicks;
import calcite.runtime.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static calcite.OnlinePeriodicTerrainQueuesTest.*;

/** Multi-region real periodic scheduled-container owner. Dirty order is
 * selected from its actual registered roster, never a synthetic save list. */
public final class OnlinePeriodicQueueRegionPipelineTest {
    private static final List<ChunkPos> TICKETS=tickets();
    private static List<ChunkPos> tickets(){
        var rows=new ArrayList<ChunkPos>();
        for(int x=0;x<4;x++)rows.add(new ChunkPos(x,0));
        for(int x=32;x<36;x++)rows.add(new ChunkPos(x,0));
        return List.copyOf(rows);
    }
    private static void fixtureBoth(Path root,Path assets)throws Exception{
        StockWorldInitializer.createFlat(root,assets,42);
        var folder=Files.createDirectories(region(root));
        for(int origin:new int[]{0,32})for(int z=-3;z<=3;z++)for(int x=origin-3;x<=origin+6;x++){
            var p=new ChunkPos(x,z);
            OnlineFirstLevelSidecarReadTest.write(folder,p,OnlineFirstLevelSidecarReadTest.encode(
                    new CompoundTag(new HashMap<>(OnlineFirstLevelSidecarReadTest.terrain(p).children()))));
        }
        var tickets=new CompoundTag(Map.of("tickets",new ListTag(10,TICKETS.stream().<Tag>map(OnlineFirstLevelSidecarReadTest::ticket).toList())));
        var path=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/data/minecraft")).resolve("chunk_tickets.dat");
        Files.write(path,AnvilCompression.GZIP.compress(OnlineFirstLevelSidecarReadTest.encode(new CompoundTag(Map.of("DataVersion",
                new IntTag(MinecraftProtocol.DATA_VERSION),"data",tickets)))));
    }
    /** Take two groups from the registered order as it really appeared.
     * Skipped columns have empty queues, so they cannot enter the save list. */
    private static List<ChunkPos> chosen(TicketedStockSimulation sim)throws Exception{
        var order=registered(sim).stream().map(at->{var pos=(BlockPos.ChunkPos)at;return new ChunkPos(pos.x(),pos.z());})
                .filter(TICKETS::contains).toList();
        for(int i=0;i<order.size();i++){
            var a=order.get(i);
            for(int j=i+1;j<order.size();j++){
                var b=order.get(j);
                if(a.regionX()!=b.regionX())continue;
                for(int k=j+1;k<order.size();k++){
                    var c=order.get(k);if(c.regionX()==a.regionX())continue;
                    for(int l=k+1;l<order.size();l++){
                        var d=order.get(l);if(d.regionX()==c.regionX())return List.of(a,b,c,d);
                    }
                }
            }
        }
        throw new AssertionError("actual registered ordering lacks disjoint pairs: "+order);
    }
    private static void put(Path root,ChunkPos at,byte[] body)throws IOException{
        OnlineFirstLevelSidecarReadTest.write(region(root),at,body);
    }
    private static boolean actualQueues(byte[] bytes,ChunkPos at,long time)throws IOException{
        var doc=ChunkNbtDocument.read(bytes);var q=SavedChunkTicks.stockOwner().read(at,doc.tag());
        return doc.tag().children().get("LastUpdate").equals(new LongTag(time))&&
                q.blocks().stream().map(ScheduledBlockTicks.Saved::delay).toList().equals(List.of(9880,9890))&&
                q.fluids().stream().map(ScheduledBlockTicks.Saved::delay).toList().equals(List.of(9882,9900));
    }
    private static byte[] expectedBody(byte[] before,ChunkPos at,int stone)throws IOException{
        var doc=ChunkNbtDocument.read(before);
        var b=List.of(new ScheduledBlockTicks.Saved(stone,new BlockPos(at.x()*16+1,64,1),9880,-1),
                new ScheduledBlockTicks.Saved(stone,new BlockPos(at.x()*16+2,64,1),9890,2));
        var f=List.of(new ScheduledBlockTicks.Saved(1,new BlockPos(at.x()*16+3,64,1),9882,0),
                new ScheduledBlockTicks.Saved(2,new BlockPos(at.x()*16+4,64,1),9900,-2));
        var fields=new LinkedHashMap<>(doc.tag().children());
        fields.putAll(SavedChunkTicks.stockOwner().pack(120,new SavedChunkTicks.Queues(b,f)).children());
        fields.put("LastUpdate",new LongTag(120));
        return doc.withTag(new CompoundTag(fields)).bytes();
    }
    private static void proof(Path root,Path target,List<ChunkPos> rows,String phase)throws IOException{
        if(target==null)return;var dir=Files.createDirectories(target.resolve(phase));
        for(int i=0;i<rows.size();i++)Files.write(dir.resolve(i+".nbt"),raw(root,rows.get(i)));
    }
    private static void run(Path root,Path assets,PinnedVanillaRegistrySnapshot registry,boolean stale,Path witness)throws Exception{
        fixtureBoth(root,assets);
        List<ChunkPos> rows;
        var exact=new LinkedHashMap<ChunkPos,byte[]>();
        try(var save=SavedWorldStart.openWithPlayerPoseContinuity(root);var lane=Executors.newSingleThreadExecutor();
                var observer=Executors.newSingleThreadExecutor()){
            save.enableTicketedBootstrap();
            var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(d,e)->{},new TickRate()::runs,true);
            factory.ordinaryEntityCheckpoints(true);
            var owner=factory.open(save,lane);
            try(owner){
                owner.bindFunctionRunner(ignored->{});owner.stockGameRules().set("random_tick_speed",0);owner.stockGameRules().set("spawn_mobs",0);
                var sim=simulation(owner);
                var demanded=TICKETS.stream().map(at->new BlockPos.ChunkPos(at.x(),at.z())).toList();
                for(int i=0;i<160&&!registered(sim).containsAll(demanded);i++){step(owner);Thread.sleep(3);}
                check(registered(sim).containsAll(demanded),"actual simulation containers absent");
                owner.checkpointLocalWorld();
                while(owner.gameTime()<120)step(owner);
                check(owner.gameTime()==120,"different reference tick");
                rows=chosen(sim);
                int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone")),order=0;
                var old=new LinkedHashMap<ChunkPos,byte[]>();
                for(var at:rows){
                    old.put(at,raw(root,at));exact.put(at,expectedBody(old.get(at),at,stone));int x=at.x()*16;
                    check(sim.scheduleBlock(new ScheduledBlockTicks.Tick(stone,new BlockPos(x+1,64,1),10000,-1,order++)),"block tick");
                    check(sim.scheduleBlock(new ScheduledBlockTicks.Tick(stone,new BlockPos(x+2,64,1),10010,2,order++)),"block tick 2");
                    check(sim.scheduleFluid(new ScheduledBlockTicks.Tick(1,new BlockPos(x+3,64,1),10002,0,order++)),"fluid tick");
                    check(sim.scheduleFluid(new ScheduledBlockTicks.Tick(2,new BlockPos(x+4,64,1),10020,-2,order++)),"fluid tick 2");
                }
                proof(root,witness,rows,"before");
                byte[] level=Files.readAllBytes(root.resolve("level.dat"));
                byte[] outside;
                var changed=ChunkNbtDocument.read(old.get(rows.getFirst()));
                var marks=new LinkedHashMap<>(changed.tag().children());marks.put("LastUpdate",new LongTag(99));
                outside=changed.withTag(new CompoundTag(marks)).bytes();
                check(!Arrays.equals(outside,old.get(rows.getFirst())),"physical stale fixture unchanged");
                try(var gate=new StockQueueRegionLaneTestGate(save,DIM)){
                    var observation=observer.submit(()->{
                        try{
                            gate.awaitTwoCaptures();
                            for(var at:rows)check(Arrays.equals(raw(root,at),old.get(at)),"prospective capture changed physical source");
                            if(stale)put(root,rows.getFirst(),outside);
                            gate.releaseWithRead(DIM,rows.getFirst(),()->{
                                for(int i=0;i<rows.size();i++){
                                    var at=rows.get(i);var body=raw(root,at);
                                    if(i<2&&!stale)check(Arrays.equals(body,exact.get(at)),"earlier same-region physical read saw old queue");
                                    else if(i==0&&stale)check(Arrays.equals(body,outside),"superseded predecessor written");
                                    else check(Arrays.equals(body,old.get(at)),"read did not precede the next region "+at);
                                }
                                return null;
                            });
                            return null;
                        }finally{gate.close();}
                    });
                    owner.bringAutosaveForward(1);
                    if(stale){
                        try{owner.completedTick(6000);throw new AssertionError("stale queued predecessor was acknowledged");}
                        catch(IOException refused){check(refused.getMessage().contains("ordered queue"),refused.toString());}
                    }else check(owner.completedTick(6000),"actual periodic queue checkpoint absent");
                    observation.get(10,TimeUnit.SECONDS);
                }
                if(stale){
                    check(Arrays.equals(level,Files.readAllBytes(root.resolve("level.dat"))),"metadata crossed refused queue");
                    check(Arrays.equals(raw(root,rows.getFirst()),outside)&&Arrays.equals(raw(root,rows.get(1)),old.get(rows.get(1))),
                            "superseded group published");
                    for(var at:rows.subList(2,4))check(actualQueues(raw(root,at),at,120),"healthy queued successor not accepted");
                    put(root,rows.getFirst(),old.get(rows.getFirst()));
                    owner.checkpointLocalWorld();
                }else{lane.submit(()->{}).get(10,TimeUnit.SECONDS);owner.completedTick(6000);lane.submit(()->{}).get(10,TimeUnit.SECONDS);}
                for(var at:rows)check(actualQueues(raw(root,at),at,120)&&Arrays.equals(raw(root,at),exact.get(at)),"final physical scheduled queue "+at);
                proof(root,witness,rows,"after");
            }
        }
        try(var cold=SavedWorldStart.open(root)){
            check(cold.metadata().time()==120,"cold checkpoint time");
            for(var at:rows)check(Arrays.equals(raw(root,at),exact.get(at)),"cold scheduled queue "+at);
        }
        System.out.println((stale?"stale first group, accepted later group, exact source restored and retried":"two actual disjoint regions queued before wait, same-region physical read before next region")+
                "; "+rows+"; 4 physical/cold exact scheduled containers (16 native-format rows)");
    }
    public static void main(String[] args)throws Exception{
        String given=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(given==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(given);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("periodic-queue-pipeline");
        try{run(temp.resolve("healthy"),assets,registry,false,args.length==0?null:Path.of(args[0]));run(temp.resolve("stale"),assets,registry,true,null);}
        finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
