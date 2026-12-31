package calcite;

import calcite.game.BlockPos;
import calcite.game.ScheduledBlockTicks;
import calcite.runtime.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;
import static calcite.OnlinePeriodicTerrainQueuesTest.*;

/** Actual ordinary online periodic canonical scheduled queues, existing
 * rescue journal policy and synchronous explicit final region receipt. */
public final class OnlineJournaledPeriodicTerrainQueuesTest {
    private static Result runJournaled(Path root,Path logs,Path assets,PinnedVanillaRegistrySnapshot registry,
            boolean selected,Path witness)throws Exception{
        fixture(root,assets);Files.createDirectory(logs);
        var other=raw(root,OTHER);var codec=SavedChunkTicks.stockOwner();Result result;
        try(var save=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20);
                var lane=Executors.newSingleThreadExecutor()){
            save.enableTicketedBootstrap();
            StockQueueJournalWitness phases=null;
            if(selected){
                check(save.coalesceJournaledOrdinaryRegionSync(),"journaled ordinary queue policy");
                phases=new StockQueueJournalWitness(save,logs,region(root));
            }
            var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(d,e)->{},new TickRate()::runs,true);
            // The independent no-rescue asynchronous lanes remain disabled.
            factory.ordinaryEntityCheckpoints(false);
            var owner=factory.open(save,lane);
            try(owner){
                owner.bindFunctionRunner(ignored->{});owner.stockGameRules().set("random_tick_speed",0);owner.stockGameRules().set("spawn_mobs",0);
                var sim=simulation(owner);var held=ROWS.stream().map(at->new BlockPos.ChunkPos(at.x(),at.z())).toList();
                for(int i=0;i<100&&!registered(sim).containsAll(held);i++){step(owner);Thread.sleep(3);}
                check(registered(sim).containsAll(held),"actual registered queue containers absent");
                owner.checkpointLocalWorld();
                while(owner.gameTime()<120)step(owner);
                check(owner.gameTime()==120,"different reference tick");
                int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone")),order=0;
                for(var at:ROWS){
                    int x=at.x()*16;
                    check(sim.scheduleBlock(new ScheduledBlockTicks.Tick(stone,new BlockPos(x+1,64,1),10000,-1,order++)),"block tick");
                    check(sim.scheduleBlock(new ScheduledBlockTicks.Tick(stone,new BlockPos(x+2,64,1),10010,2,order++)),"block tick");
                    check(sim.scheduleFluid(new ScheduledBlockTicks.Tick(1,new BlockPos(x+3,64,1),10002,0,order++)),"fluid tick");
                    check(sim.scheduleFluid(new ScheduledBlockTicks.Tick(2,new BlockPos(x+4,64,1),10020,-2,order++)),"fluid tick");
                }
                var actualOrder=registered(sim).stream().map(v->(BlockPos.ChunkPos)v)
                        .map(v->new ChunkPos(v.x(),v.z())).filter(ROWS::contains).toList();
                check(actualOrder.size()==4,"actual registered queue dirty order missing");
                if(phases!=null)phases.arm(actualOrder,120);
                proof(root,witness,"before");
                if(witness!=null)Files.writeString(witness.resolve("order.txt"),String.join(" ",actualOrder.stream().map(v->Integer.toString(v.x())).toList()));
                Path capture=root.resolve("capture.jfr");
                try(var recording=new Recording()){
                    recording.enable("jdk.FileForce").withThreshold(Duration.ZERO).withoutStackTrace();recording.start();
                    owner.bringAutosaveForward(1);check(owner.completedTick(6000),"ordinary periodic queue checkpoint absent");
                    lane.submit(()->{}).get(10,TimeUnit.SECONDS);owner.completedTick(6000);lane.submit(()->{}).get(10,TimeUnit.SECONDS);
                    recording.stop();recording.dump(capture);
                }
                if(phases!=null)phases.verified();
                check(save.regionReceiptWait().staged()==0&&save.regionReceiptWait().uncollectedResults()==0,"actual queue receipt did not synchronously retire");
                int forces=0;var mca=region(root).resolve(ROWS.getFirst().regionFilename()).toAbsolutePath().normalize();
                for(var event:RecordingFile.readAllEvents(capture))if(event.getEventType().getName().equals("jdk.FileForce")
                        &&Path.of(event.getString("path")).toAbsolutePath().normalize().equals(mca)){
                    check(event.getBoolean("metaData"),"wrong physical force");forces++;
                }
                var outputs=new ArrayList<byte[]>();
                for(var at:ROWS){
                    var bytes=raw(root,at);outputs.add(bytes);var doc=ChunkNbtDocument.read(bytes);var q=codec.read(at,doc.tag());
                    check(q.blocks().stream().map(ScheduledBlockTicks.Saved::delay).toList().equals(List.of(9880,9890)),q.toString());
                    check(q.fluids().stream().map(ScheduledBlockTicks.Saved::delay).toList().equals(List.of(9882,9900)),q.toString());
                    check(doc.tag().children().get("LastUpdate").equals(new LongTag(120)),"wrong physical queue saved tick");
                }
                check(Arrays.equals(other,raw(root,OTHER)),"independent terrain slot changed");
                proof(root,witness,"after");
                result=new Result(owner.gameTime(),forces,List.copyOf(outputs));
            }
        }
        try(var cold=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
            check(cold.metadata().time()==result.time(),"cold journaled queue time");
            for(int i=0;i<ROWS.size();i++)check(Arrays.equals(result.outputs().get(i),raw(root,ROWS.get(i))),"cold exact scheduled FULL");
        }
        return result;
    }
    public static void main(String[] args)throws Exception{
        String given=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(given==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(given);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-journaled-periodic-terrain");
        try{
            var a=runJournaled(temp.resolve("direct"),temp.resolve("direct-journal"),assets,registry,false,null);
            var b=runJournaled(temp.resolve("grouped"),temp.resolve("grouped-journal"),assets,registry,true,args.length==0?null:Path.of(args[0]));
            check(a.time()==b.time(),"different captured turn");
            for(int i=0;i<ROWS.size();i++)check(Arrays.equals(a.outputs().get(i),b.outputs().get(i)),"different complete raw body "+ROWS.get(i));
            check(a.forces()==12&&b.forces()==1,"actual journaled physical forces "+a.forces()+"/"+b.forces());
            System.out.println("actual journaled ordinary periodic: 4 FULL columns, 16 scheduled entries, one exact source and final fence, 12->1 forces, cold raw bodies exact");
        }finally{try(var files=Files.walk(temp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
