package calcite;

import calcite.game.BlockPos;
import calcite.game.ScheduledBlockTicks;
import calcite.runtime.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;

/** Actual periodic checkpoint of registered block/fluid tick containers.
 * Source order is the ordinary simulation roster, not a synthetic save list. */
public final class OnlinePeriodicTerrainQueuesTest {
    public static final String DIM="minecraft:overworld";
    public static final List<ChunkPos> ROWS=List.of(new ChunkPos(0,0),new ChunkPos(1,0),new ChunkPos(2,0),new ChunkPos(3,0));
    public static final ChunkPos OTHER=new ChunkPos(4,0);
    static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    public static Path region(Path w){return w.resolve("dimensions/minecraft/overworld/region");}
    public static byte[] raw(Path w,ChunkPos at)throws IOException{return OnlineFirstLevelSidecarReadTest.raw(region(w),at);}
    public static void fixture(Path root,Path assets)throws Exception{
        StockWorldInitializer.createFlat(root,assets,42);
        var folder=Files.createDirectories(region(root));
        for(int z=-3;z<=3;z++)for(int x=-3;x<=6;x++){
            var p=new ChunkPos(x,z);
            OnlineFirstLevelSidecarReadTest.write(folder,p,OnlineFirstLevelSidecarReadTest.encode(new CompoundTag(new HashMap<>(OnlineFirstLevelSidecarReadTest.terrain(p).children()))));
        }
        var tickets=new CompoundTag(Map.of("tickets",new ListTag(10,ROWS.stream().<Tag>map(OnlineFirstLevelSidecarReadTest::ticket).toList())));
        var path=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/data/minecraft")).resolve("chunk_tickets.dat");
        Files.write(path,AnvilCompression.GZIP.compress(OnlineFirstLevelSidecarReadTest.encode(new CompoundTag(Map.of("DataVersion",
                new IntTag(MinecraftProtocol.DATA_VERSION),"data",tickets)))));
    }
    public static TicketedStockSimulation simulation(PreparedCohortService.TicketedWorld owner)throws Exception{
        for(var field:owner.getClass().getDeclaredFields())if(field.getType()==TicketedStockWorld.MultiDimension.class){
            field.setAccessible(true);return ((TicketedStockWorld.MultiDimension)field.get(owner)).simulation(DIM);
        }
        throw new AssertionError("ordinary simulation owner not present");
    }
    public static Set<?> registered(TicketedStockSimulation simulation)throws Exception{
        var f=TicketedStockSimulation.class.getDeclaredField("registered");f.setAccessible(true);return (Set<?>)f.get(simulation);
    }
    public static void step(PreparedCohortService.TicketedWorld owner)throws IOException{
        owner.handedMillis(1000+owner.gameTime()*50);owner.settleBeforeGlobalPhase();owner.tick();
    }
    public static void proof(Path root,Path out,String phase)throws IOException{
        if(out==null)return;var dir=Files.createDirectories(out.resolve(phase));
        for(var at:ROWS)Files.write(dir.resolve(at.x()+".nbt"),raw(root,at));
    }
    record Result(long time,int forces,List<byte[]> outputs){}
    static Result run(Path root,Path assets,PinnedVanillaRegistrySnapshot registry,boolean candidate,Path witness)throws Exception{
        fixture(root,assets);
        var codec=SavedChunkTicks.stockOwner();var other=raw(root,OTHER);Result result;
        try(var save=SavedWorldStart.openWithPlayerPoseContinuity(root);var lane=Executors.newSingleThreadExecutor()){
            save.enableTicketedBootstrap();
            var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(d,e)->{},new TickRate()::runs,true);
            factory.ordinaryEntityCheckpoints(candidate);
            var owner=factory.open(save,lane);
            try(owner){
                owner.bindFunctionRunner(ignored->{});owner.stockGameRules().set("random_tick_speed",0);owner.stockGameRules().set("spawn_mobs",0);
                var sim=simulation(owner);
                var expected=ROWS.stream().map(at->new BlockPos.ChunkPos(at.x(),at.z())).toList();
                for(int i=0;i<100&&!registered(sim).containsAll(expected);i++){step(owner);Thread.sleep(3);}
                check(registered(sim).containsAll(expected),"actual simulation containers absent: "+registered(sim));
                owner.checkpointLocalWorld(); // settle existing empty physical tick rows
                while(owner.gameTime()<120)step(owner);
                check(owner.gameTime()==120,"different reference tick");
                int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
                int order=0;
                for(var at:ROWS){
                    int x=at.x()*16;
                    check(sim.scheduleBlock(new ScheduledBlockTicks.Tick(stone,new BlockPos(x+1,64,1),10000,-1,order++)),"block tick");
                    check(sim.scheduleBlock(new ScheduledBlockTicks.Tick(stone,new BlockPos(x+2,64,1),10010,2,order++)),"block tick 2");
                    check(sim.scheduleFluid(new ScheduledBlockTicks.Tick(1,new BlockPos(x+3,64,1),10002,0,order++)),"fluid tick");
                    check(sim.scheduleFluid(new ScheduledBlockTicks.Tick(2,new BlockPos(x+4,64,1),10020,-2,order++)),"fluid tick 2");
                }
                proof(root,witness,"before");
                Path capture=root.resolve("capture.jfr");
                try(var recording=new Recording()){
                    recording.enable("jdk.FileForce").withThreshold(Duration.ZERO);recording.start();
                    owner.bringAutosaveForward(1);check(owner.completedTick(6000),"periodic checkpoint absent");
                    lane.submit(()->{}).get(10,TimeUnit.SECONDS);owner.completedTick(6000);lane.submit(()->{}).get(10,TimeUnit.SECONDS);
                    recording.stop();recording.dump(capture);
                }
                int forces=0;Path mca=region(root).resolve(ROWS.getFirst().regionFilename()).toAbsolutePath().normalize();
                for(var e:RecordingFile.readAllEvents(capture))if(e.getEventType().getName().equals("jdk.FileForce")
                        &&Path.of(e.getString("path")).toAbsolutePath().normalize().equals(mca))forces++;
                var outputs=new ArrayList<byte[]>();
                for(var at:ROWS){
                    var bytes=raw(root,at);outputs.add(bytes);
                    var doc=ChunkNbtDocument.read(bytes);var q=codec.read(at,doc.tag());
                    check(q.blocks().stream().map(ScheduledBlockTicks.Saved::delay).toList().equals(List.of(9880,9890)),q.toString());
                    check(q.fluids().stream().map(ScheduledBlockTicks.Saved::delay).toList().equals(List.of(9882,9900)),q.toString());
                    check(doc.tag().children().get("LastUpdate").equals(new LongTag(120)),"wrong checkpoint time");
                }
                check(Arrays.equals(other,raw(root,OTHER)),"unrelated terrain row changed");
                proof(root,witness,"after");
                result=new Result(owner.gameTime(),forces,List.copyOf(outputs));
            }
        }
        try(var cold=SavedWorldStart.open(root)){
            check(cold.metadata().time()==result.time(),"cold periodic tick time");
            for(int i=0;i<ROWS.size();i++)check(Arrays.equals(result.outputs().get(i),raw(root,ROWS.get(i))),"cold terrain body");
        }
        return result;
    }
    public static void main(String[] args)throws Exception{
        String given=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(given==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(given);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-periodic-terrain");
        try{
            var a=run(temp.resolve("direct"),assets,registry,false,null);
            var b=run(temp.resolve("grouped"),assets,registry,true,args.length==0?null:Path.of(args[0]));
            check(a.time()==b.time(),"different captured turn");
            for(int i=0;i<ROWS.size();i++)check(Arrays.equals(a.outputs().get(i),b.outputs().get(i)),"different physical body "+ROWS.get(i));
            check(a.forces()==12&&b.forces()==3,"physical forces direct/grouped "+a.forces()+"/"+b.forces());
            System.out.println("actual periodic 4 block/fluid queue columns: "+a.forces()+" -> "+b.forces()+" durable file forces, full raw bodies exact");
        }finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
