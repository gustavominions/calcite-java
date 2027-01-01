package calcite.world;

import calcite.LocatorStockWorldFixture;
import calcite.runtime.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** The production periodic peer-free mixed fixed-data generation, real target
 * stages and original typed live owner receipts, with physical retry. */
public final class StockOrdinaryFixedMixedTest {
    private static String raid(String dimension)throws IOException{return StockEmptyRaidsData.key("minecraft:"+dimension);}
    private static final String LEVEL="level.dat", CLOCKS="data/minecraft/world_clocks.dat",RULES="data/minecraft/game_rules.dat",
            TRADER="data/minecraft/wandering_trader.dat",BOSS="data/minecraft/custom_boss_events.dat",SCORE="data/minecraft/scoreboard.dat",
            RNG="data/minecraft/random_sequences.dat",SCHEDULE="data/minecraft/scheduled_events.dat",WATCHES="data/minecraft/stopwatches.dat";
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
    private static Object bound(SavedWorldStart save,String name)throws Exception{
        var f=SavedWorldStart.class.getDeclaredField(name);f.setAccessible(true);return f.get(save);
    }
    private static void write(Path world,String key,CompoundTag data)throws IOException{
        Path path=world.resolve(key);Files.createDirectories(path.getParent());
        Files.write(path,NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",data)))));
    }
    private static void bind(PreparedCohortService.TicketedWorld owner)throws IOException{
        owner.bindFunctionRunner(ignored->{});owner.stockGameRules().set("random_tick_speed",0);
        owner.stockGameRules().set("spawn_monsters",0);owner.stockGameRules().set("spawn_mobs",1);
        owner.stockGameRules().set("spawn_wandering_traders",1);owner.stockGameRules().set("advance_weather",0);
        owner.handedMillis(1000);
    }
    private static void step(PreparedCohortService.TicketedWorld owner,int count)throws Exception{
        for(int i=0;i<count;i++){owner.handedMillis(1000+owner.gameTime()*50);owner.settleBeforeGlobalPhase();owner.tick();}
    }
    private static List<RescueJournalFrames.Batch> batches(Path logs,long tick)throws IOException{
        var result=new ArrayList<RescueJournalFrames.Batch>();
        try(var paths=Files.list(logs)){
            for(var path:paths.filter(p->p.getFileName().toString().matches("journal-[0-9]+\\.bin")).toList()){
                var read=RescueJournalFrames.read(Files.readAllBytes(path));check(read.problem()==null&&read.torn()==0,"valid named journal");
                for(var batch:read.batches())if(batch.tick()==tick)result.add(batch);
            }
        }
        return result;
    }
    private static Map<String,byte[]> rows(Path logs,long tick,List<String> expected)throws IOException{
        var batches=batches(logs,tick);
        var keys=batches.stream().map(b->b.records().stream().map(RescueJournalFrames.Record::key).toList()).toList();
        check(batches.size()==1&&keys.getFirst().equals(expected),"one native ordered mixed fixed frame: "+keys);
        var out=new LinkedHashMap<String,byte[]>();for(var row:batches.getFirst().records())out.put(row.key(),row.payload());return out;
    }
    private static byte[] raw(Path world,String key)throws IOException{return Files.exists(world.resolve(key))?Files.readAllBytes(world.resolve(key)):null;}
    private static void exact(Path world,Map<String,byte[]> expected)throws IOException{
        for(var row:expected.entrySet())check(Arrays.equals(row.getValue(),raw(world,row.getKey())),"physical bytes "+row.getKey());
    }
    private static void test(Path folder,Path assets)throws Exception{
        Path world=folder.resolve("world"),logs=Files.createDirectories(folder.resolve("logs"));
        StockWorldInitializer.createFlat(world,assets,42);
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        // A real initial periodic/stop checkpoint establishes the existing
        // clock/rule/weather and ticket baselines before fixed owner loading.
        try(var save=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20);var lane=Executors.newSingleThreadExecutor()){
            save.enableTicketedBootstrap();check(save.coalesceJournaledOrdinaryRegionSync(),"ordinary named policy");
            try(var owner=LocatorStockWorldFixture.fixedFactory(assets,registry,new LiveBlockPublications(),new TickRate(),false).open(save,lane)){
                bind(owner);owner.scheduledFunctions().orElseThrow().schedule("fixture:initial",90000,new SavedScheduledFunctions.Callback(SavedScheduledFunctions.Kind.FUNCTION,"fixture:initial"));
                owner.randomSequences().orElseThrow().draw("fixture:loot",7);owner.stopwatches().orElseThrow().create("fixture:initial");
                owner.checkpointLocalWorld();
            }
            check(save.checkpointDrainedRescue(),"baseline retired");
        }
        write(world,SCORE,StockInitialScoreboardSaveTest.positive());write(world,BOSS,StockPlainBossDataSaveTest.positive());
        write(world,TRADER,new StockWanderingTraderData.Saved(1200,25).pack());
        var keys=List.of(raid("overworld"),raid("the_end"),raid("the_nether"),LEVEL,CLOCKS,TRADER,RNG,SCORE,SCHEDULE,BOSS,RULES,WATCHES);
        var fixed=List.of(keys.get(0),keys.get(1),keys.get(2),TRADER,SCORE,BOSS);
        var before=new LinkedHashMap<String,byte[]>();for(var key:fixed)before.put(key,raw(world,key));
        Map<String,byte[]> younger;
        try(var save=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20);var lane=Executors.newSingleThreadExecutor()){
            save.enableTicketedBootstrap();check(save.coalesceJournaledOrdinaryRegionSync(),"actual fixed named policy");
            try(var owner=LocatorStockWorldFixture.fixedFactory(assets,registry,new LiveBlockPublications(),new TickRate(),true).open(save,lane)){
                bind(owner);
                var trader=(SavedWorldStart.StockWanderingTraderSave)bound(save,"ordinaryTraderOwner");
                var score=(SavedWorldStart.StockInitialScoreboardSave)bound(save,"ordinaryInitialScoreOwner");
                var boss=(SavedWorldStart.StockPlainBossSave)bound(save,"ordinaryPlainBossOwner");
                @SuppressWarnings("unchecked") var raids=(Map<String,SavedWorldStart.StockEmptyRaidSave>)bound(save,"ordinaryEmptyRaidOwners");
                check(trader!=null&&score!=null&&boss!=null&&raids.size()==3,"actual six fixed owners");
                var attempts=new HashMap<Path,Integer>();
                WorldTimeFiles.StagedWitness failOnce=stages->{
                    var target=stages.getFirst().target();int n=attempts.merge(target,1,Integer::sum);
                    if(n==1)throw new IOException("Resource temporarily unavailable");
                };
                trader.observeStage(failOnce);score.observeStage(failOnce);boss.observeStage(failOnce);
                for(var raid:raids.values())raid.observeStage(failOnce);
                step(owner,1200);
                owner.scheduledFunctions().orElseThrow().schedule("fixture:fixed",90001,new SavedScheduledFunctions.Callback(SavedScheduledFunctions.Kind.FUNCTION,"fixture:fixed"));
                owner.randomSequences().orElseThrow().draw("fixture:loot",8);owner.stopwatches().orElseThrow().create("fixture:fixed");
                owner.stockGameRules().set("random_tick_speed",1);
                long tick=owner.gameTime();save.rescueTick(tick);owner.bringAutosaveForward(1);check(owner.completedTick(6000),"actual fixed mixed autosave");
                var old=rows(logs,tick,keys);
                check(save.ordinaryOwedFamilies().size()==6&&attempts.size()==6,"six owed fixed physical generations");
                exact(world,before);
                var healthy=new LinkedHashMap<>(old);for(var k:fixed)healthy.remove(k);exact(world,healthy);
                check(!save.checkpointDrainedRescue(),"owed journal not retired");
                owner.stockGameRules().set("random_tick_speed",0);step(owner,1200);
                Thread.sleep(1100);owner.completedTick(6000);
                check(save.ordinaryOwedFamilies().isEmpty(),"fixed exact retry accepted");
                for(var k:fixed)check(Arrays.equals(old.get(k),raw(world,k)),"old exact fixed retry "+k);
                tick=owner.gameTime();save.rescueTick(tick);owner.bringAutosaveForward(1);check(owner.completedTick(6000),"younger fixed dirty cut");
                younger=rows(logs,tick,List.of(keys.get(0),keys.get(1),keys.get(2),LEVEL,CLOCKS,TRADER,RULES,WATCHES));
                exact(world,younger);
                for(var k:List.of(keys.get(0),keys.get(1),keys.get(2),TRADER))check(!Arrays.equals(old.get(k),younger.get(k)),"younger fixed generation "+k);
            }
        }
        var saved=new LinkedHashMap<String,byte[]>();for(var key:keys)saved.put(key,raw(world,key));
        try(var recovered=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){exact(world,saved);}
        System.out.println("actual native mixed twelve-row cut, six fixed debts, six healthy siblings, real younger dirty generation and exact physical cold");
    }
    public static void main(String[] args)throws Exception{
        String a=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(a==null){calcite.test.StandaloneSkip.missing("stock assets");return;}
        var root=Files.createTempDirectory("stock-fixed-mixed");
        try{test(root,Path.of(a));}finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
