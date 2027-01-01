package calcite.world;

import calcite.LocatorStockWorldFixture;
import calcite.OnlinePeriodicTerrainQueuesTest;
import static calcite.OnlinePeriodicTerrainQueuesTest.*;
import calcite.game.BlockPos;
import calcite.game.ScheduledBlockTicks;
import calcite.runtime.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Actual ordinary named online scheduled-queue terrain source in a
 * complete mixed native relative-order frame. */
public final class StockOrdinaryTerrainMixedTest {
    private static final String LEVEL="level.dat",CLOCKS="data/minecraft/world_clocks.dat",RULES="data/minecraft/game_rules.dat",
            FOLDER="dimensions/minecraft/overworld/region";
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static String key(ChunkPos at){return FOLDER+"/c."+at.x()+"."+at.z()+".chunk";}
    private static byte[] physical(Path world,ChunkPos at)throws IOException{
        try(var f=AnvilRegionFile.openReadOnly(region(world),at.regionX(),at.regionZ())){return f.readJournalRecord(at).orElseThrow();}
    }
    private static Map<String,byte[]> journal(Path logs,long frameTick,long bodyTick,List<ChunkPos> source,List<String> suffix)throws IOException{
        var frames=new ArrayList<RescueJournalFrames.Batch>();
        try(var files=Files.list(logs)){
            for(var f:files.filter(p->p.getFileName().toString().matches("journal-[0-9]+\\.bin")).toList()){
                var read=RescueJournalFrames.read(Files.readAllBytes(f));check(read.problem()==null&&read.torn()==0,"complete named frame");
                for(var frame:read.batches())if(frame.tick()==frameTick)frames.add(frame);
            }
        }
        var keys=frames.stream().map(frame->frame.records().stream().map(RescueJournalFrames.Record::key).toList()).toList();
        var expected=new ArrayList<String>();source.forEach(at->expected.add(key(at)));expected.addAll(suffix);
        check(frames.size()==1&&keys.getFirst().equals(expected),"one exact ordered terrain frame: "+keys);
        var result=new LinkedHashMap<String,byte[]>();
        for(var row:frames.getFirst().records()){
            check(row.tick()==(row.key().startsWith(FOLDER)?bodyTick:frameTick),"native row/frame tick");
            result.put(row.key(),row.payload());
        }
        return result;
    }
    private static SavedWorldStart.StockClockSave clock(SavedWorldStart save)throws Exception{
        var f=SavedWorldStart.class.getDeclaredField("stockClockSave");f.setAccessible(true);
        return (SavedWorldStart.StockClockSave)f.get(save);
    }
    private static void exact(Path world,Map<String,byte[]> images)throws IOException{
        for(var at:ROWS)check(Arrays.equals(images.get(key(at)),physical(world,at)),"physical framed terrain "+at);
    }
    private static void test(Path folder,Path assets,boolean fault,Path proofDir)throws Exception{
        Path world=folder.resolve("world"),logs=Files.createDirectories(folder.resolve("logs"));fixture(world,assets);
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));byte[][] untouched={null};
        var intended=new LinkedHashMap<String,byte[]>();var oldBodies=new LinkedHashMap<ChunkPos,byte[]>();
        var source=new ArrayList<ChunkPos>();int[] calls={0,0};boolean[] armed={false},wrote={false};
        byte[][] oldLevel={null};var simBox=new TicketedStockSimulation[1];int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
        Map<String,byte[]> younger=null;
        try(var save=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20);var lane=Executors.newSingleThreadExecutor()){
            save.enableTicketedBootstrap();check(save.coalesceJournaledOrdinaryRegionSync(),"existing named queue policy");
            save.observeOrdinaryRegionFence((phase,file)->{
                if(!armed[0])return;
                if(phase==SavedWorldStart.OrdinaryRegionFencePhase.JOURNALED&&++calls[0]==1){
                    intended.putAll(journal(logs,121,120,source,List.of(LEVEL,CLOCKS,RULES)));
                    for(var at:ROWS)check(Arrays.equals(oldBodies.get(at),physical(world,at)),"common journal before body");
                    check(Arrays.equals(oldLevel[0],Files.readAllBytes(world.resolve(LEVEL))),"old metadata before receipt");
                    check(!save.checkpointDrainedRescue(),"held full receipt prevents journal retirement");
                    if(!fault){
                        // Actual registered live queue gets a younger third
                        // block entry while the earlier immutable cut is held.
                        check(simBox[0].scheduleBlock(new ScheduledBlockTicks.Tick(stone,new BlockPos(1,64,2),10030,1,80)),"younger registered queue");
                    }
                }
                if(phase==SavedWorldStart.OrdinaryRegionFencePhase.WRITTEN&&fault){wrote[0]=true;throw new IOException("terrain body/header written before final force");}
                if(phase==SavedWorldStart.OrdinaryRegionFencePhase.SYNCED)calls[1]++;
            });
            try(var owner=LocatorStockWorldFixture.factory(assets,registry,new LiveBlockPublications(),new TickRate()).open(save,lane)){
                owner.bindFunctionRunner(ignored->{});owner.stockGameRules().set("random_tick_speed",0);
                owner.stockGameRules().set("spawn_mobs",0);owner.stockGameRules().set("advance_weather",0);
                var sim=simulation(owner);simBox[0]=sim;var held=ROWS.stream().map(at->new BlockPos.ChunkPos(at.x(),at.z())).toList();
                for(int i=0;i<100&&!registered(sim).containsAll(held);i++){step(owner);Thread.sleep(3);}
                check(registered(sim).containsAll(held),"actual queue containers registered");
                owner.checkpointLocalWorld();while(owner.gameTime()<120)step(owner);
                check(owner.gameTime()==120,"native reference save tick");
                int order=0;
                for(var at:ROWS){
                    int x=at.x()*16;
                    check(sim.scheduleBlock(new ScheduledBlockTicks.Tick(stone,new BlockPos(x+1,64,1),10000,-1,order++)),"actual block queue");
                    check(sim.scheduleBlock(new ScheduledBlockTicks.Tick(stone,new BlockPos(x+2,64,1),10010,2,order++)),"actual block queue");
                    check(sim.scheduleFluid(new ScheduledBlockTicks.Tick(1,new BlockPos(x+3,64,1),10002,0,order++)),"actual fluid queue");
                    check(sim.scheduleFluid(new ScheduledBlockTicks.Tick(2,new BlockPos(x+4,64,1),10020,-2,order++)),"actual fluid queue");
                }
                source.addAll(registered(sim).stream().map(v->(BlockPos.ChunkPos)v).map(v->new ChunkPos(v.x(),v.z())).filter(ROWS::contains).toList());
                check(source.size()==4,"actual queue source order");
                oldLevel[0]=Files.readAllBytes(world.resolve(LEVEL));untouched[0]=raw(world,OTHER);for(var at:ROWS)oldBodies.put(at,physical(world,at));
                proof(world,proofDir,"before");if(proofDir!=null)Files.writeString(proofDir.resolve("order.txt"),String.join(" ",source.stream().map(at->Integer.toString(at.x())).toList()));
                var clock=clock(save);int[] attempts={0};
                if(!fault)clock.observeLevelRetry(path->{if(path.endsWith("level.dat_old")&&++attempts[0]==1)throw new IOException("Resource temporarily unavailable");});
                owner.stockGameRules().set("random_tick_speed",1);
                armed[0]=true;save.rescueTick(121);owner.bringAutosaveForward(1);
                try{check(owner.completedTick(6000),"actual mixed terrain autosave");if(fault)throw new AssertionError("terrain uncertainty accepted");}
                catch(SavedWorldStart.SaveWriteUncertain failure){
                    if(!fault)throw failure;
                    check(failure.part()==SavedWorldStart.SaveWriteUncertain.Part.TERRAIN&&wrote[0]&&!intended.isEmpty(),"exact post-write terrain uncertainty");throw failure;
                }
                check(calls[0]==1&&calls[1]==1&&clock.hasPendingLevel()&&save.ordinaryOwedFamilies().size()==1,"accepted terrain with independent level debt");
                exact(world,intended);check(Arrays.equals(untouched[0],raw(world,OTHER)),"unhanded FULL unchanged in first mixed write");proof(world,proofDir,"after");var codec=SavedChunkTicks.stockOwner();
                for(var at:ROWS){
                    var doc=ChunkNbtDocument.read(raw(world,at));var q=codec.read(at,doc.tag());
                    check(q.blocks().stream().map(ScheduledBlockTicks.Saved::delay).toList().equals(List.of(9880,9890)),q.toString());
                    check(q.fluids().stream().map(ScheduledBlockTicks.Saved::delay).toList().equals(List.of(9882,9900)),q.toString());
                }
                check(Arrays.equals(oldLevel[0],Files.readAllBytes(world.resolve(LEVEL))),"old level held");
                Thread.sleep(1100);owner.completedTick(6000);lane.submit(()->{}).get(10,TimeUnit.SECONDS);owner.completedTick(6000);
                check(save.ordinaryOwedFamilies().isEmpty()&&!clock.hasPendingLevel()&&Arrays.equals(intended.get(LEVEL),Files.readAllBytes(world.resolve(LEVEL))),"older level retry");
                owner.stockGameRules().set("random_tick_speed",0);step(owner);save.rescueTick(122);owner.bringAutosaveForward(1);check(owner.completedTick(6000),"younger terrain cut");
                younger=journal(logs,122,121,source,List.of(LEVEL,CLOCKS,RULES));exact(world,younger);
                check(Arrays.equals(untouched[0],raw(world,OTHER)),"unhanded FULL unchanged in younger mixed write");
                var q=codec.read(ROWS.getFirst(),ChunkNbtDocument.read(raw(world,ROWS.getFirst())).tag());
                check(q.blocks().size()==3&&q.blocks().stream().anyMatch(row->row.delay()==9909),"less recent physical receipt did not retire younger logical queue");
            }
        }catch(IOException expected){if(!fault||intended.isEmpty()||!wrote[0])throw expected;}
        var closedNeighbor=raw(world,OTHER);
        try(var cold=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
            exact(world,fault?intended:younger);
            if(fault)check(Arrays.equals(intended.get(LEVEL),Files.readAllBytes(world.resolve(LEVEL)))&&Arrays.equals(intended.get(RULES),Files.readAllBytes(world.resolve(RULES))),"cold exact global siblings");
            check(Arrays.equals(closedNeighbor,raw(world,OTHER)),"unhanded same-region FULL unchanged during cold replay");
        }
        System.out.println("actual named mixed queue terrain: "+(fault?"durable common frame, post-write uncertainty and cold exact":"native four FULL/16 entries, older level debt, younger queue and exact cold"));
    }
    public static void main(String[] args)throws Exception{
        String a=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(a==null){calcite.test.StandaloneSkip.missing("stock assets");return;}
        var root=Files.createTempDirectory("stock-mixed-terrain");
        try{test(root.resolve("ok"),Path.of(a),false,args.length==0?null:Path.of(args[0]));test(root.resolve("fault"),Path.of(a),true,null);}
        finally{try(var paths=Files.walk(root)){for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);}}
    }
}
