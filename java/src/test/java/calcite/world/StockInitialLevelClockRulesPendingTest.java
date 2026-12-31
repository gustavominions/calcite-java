package calcite.world;

import calcite.LocatorStockWorldFixture;
import calcite.runtime.LiveBlockPublications;
import calcite.runtime.TickRate;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayJoinPackets.Difficulty;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** An initial ordinary grouped current metadata handoff, not a level-only
 * pending predecessor fabricated before every real clock/rule autosave. */
public final class StockInitialLevelClockRulesPendingTest {
    private static final List<String> KEYS=List.of("level.dat","data/minecraft/game_rules.dat","data/minecraft/world_clocks.dat");
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private record Fixture(Path world,Path logs){}
    private static Fixture fixture(Path root,Path assets)throws Exception{
        Path world=root.resolve("world"),logs=Files.createDirectories(root.resolve("rescue"));
        if(assets==null)SavedWorldStartTest.setUp(Files.createDirectory(world));
        else StockWorldInitializer.createFlat(world,assets,42);
        try(var save=SavedWorldStart.open(world)){
            var clock=save.prepareStockClockSave();
            var clocks=clock.start().clocks().tick(true,true);
            var rules=save.stockGameRules();clock.bindRules(rules);rules.set("random_tick_speed",3);
            clock.checkpoint(clock.start().metadata().time()+1,clocks,1000,Difficulty.NORMAL);
            clock.checkpoint(clock.start().metadata().time()+1,clocks,1001,Difficulty.NORMAL);
        }
        for(var key:KEYS)RescueJournalPlan.validateTimedFile(key,Files.readAllBytes(world.resolve(key)));
        return new Fixture(world,logs);
    }
    private static Map<String,byte[]> lastBatch(Fixture f)throws IOException{
        var rows=RescueJournalFrames.read(Files.readAllBytes(f.logs.resolve("journal-1.bin")));
        check(rows.problem()==null&&rows.torn()==0,"real named journal framing");
        var latest=new LinkedHashMap<String,byte[]>();
        for(var record:rows.batches().getLast().records())latest.put(record.key(),record.payload());
        check(latest.keySet().equals(new LinkedHashSet<>(KEYS)),"grouped current metadata journal keys "+latest.keySet());
        return latest;
    }
    private static int rule(Fixture f)throws IOException{
        var root=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(f.world.resolve(KEYS.get(1)))).tag();
        return ((IntTag)((CompoundTag)root.children().get("data")).children().get("minecraft:random_tick_speed")).value();
    }
    private static long deadline(SavedWorldStart.StockClockSave clock)throws Exception{
        var field=clock.getClass().getDeclaredField("levelRetryAt");field.setAccessible(true);return (long)field.get(clock);
    }
    private static void exactSidecars(Fixture f,Map<String,byte[]> latest)throws IOException{
        for(String key:KEYS.subList(1,3))check(Arrays.equals(latest.get(key),Files.readAllBytes(f.world.resolve(key))),"exact physical "+key);
    }
    private static void direct(Fixture f,Path witness)throws Exception{
        byte[] prior;Map<String,byte[]> finalImages;
        var attempts=new AtomicInteger();var succeed=new AtomicBoolean();
        try(var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            var clock=save.prepareStockClockSave();var start=clock.start();
            var rng=save.prepareStockRandomSequences();check(rng.enableOrdinaryPeriodicRetry()&&clock.enableOrdinaryLevelRetry(),"ordinary retry owner");
            var rules=save.stockGameRules();clock.bindRules(rules);
            prior=Files.readAllBytes(f.world.resolve("level.dat"));
            clock.observeLevelRetry(path->{if(path.getFileName().toString().equals("level.dat_old")){
                attempts.incrementAndGet();if(!succeed.get())throw new IOException("Resource temporarily unavailable");
            }});
            rules.set("random_tick_speed",4);
            var clocks=start.clocks().tick(true,true);
            // The first refusal is inside a real clock/rule group, not a
            // preceding level-only snapshot. All sidecars are current.
            clock.checkpoint(120,clocks,10_000,Difficulty.HARD);
            check(clock.hasPendingLevel()&&attempts.get()==1,"initial grouped level refusal was not retained");
            var first=lastBatch(f);
            check(rule(f)==4&&!save.checkpointDrainedRescue(),"initial group receipt");
            exactSidecars(f,first);
            check(Arrays.equals(prior,Files.readAllBytes(f.world.resolve("level.dat")))&&
                    Arrays.equals(prior,Files.readAllBytes(f.world.resolve("level.dat_old"))),"initial exact prior level pair");
            clock.retryPendingLevel(deadline(clock),false);long due=deadline(clock);
            rules.set("random_tick_speed",9);
            clock.checkpoint(121,clocks.tick(true,true),10_001,Difficulty.EASY);
            finalImages=lastBatch(f);
            check(clock.hasPendingLevel()&&attempts.get()==2&&deadline(clock)==due&&rule(f)==9,"successor initial-group receipt");
            exactSidecars(f,finalImages);
            if(witness!=null){
                Files.createDirectories(witness);Files.write(witness.resolve("before-level.dat"),prior);
                for(var key:KEYS){
                    String file=Path.of(key).getFileName().toString();
                    Files.write(witness.resolve("first-"+file),first.get(key));Files.write(witness.resolve("last-"+file),finalImages.get(key));
                }
            }
            succeed.set(true);clock.retryPendingLevel(due,false);
            check(attempts.get()==3&&!clock.hasPendingLevel(),"latest actual grouped retry");
            check(Arrays.equals(finalImages.get("level.dat"),Files.readAllBytes(f.world.resolve("level.dat")))&&
                    Arrays.equals(prior,Files.readAllBytes(f.world.resolve("level.dat_old"))),"latest exact pair");
        }
        try(var cold=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            check(cold.metadata().time()==121&&cold.metadata().difficulty().name().equals("easy")&&rule(f)==9,"cold newest initial group");
            for(var key:KEYS)check(Arrays.equals(finalImages.get(key),Files.readAllBytes(f.world.resolve(key))),"cold raw file "+key);
        }
    }
    private static void changedSource(Fixture f,boolean journal)throws Exception{
        var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20);
        var attempts=new AtomicInteger();
        try{
            var clock=save.prepareStockClockSave();var start=clock.start();var rng=save.prepareStockRandomSequences();
            check(rng.enableOrdinaryPeriodicRetry()&&clock.enableOrdinaryLevelRetry(),"guarded initial retry owner");
            var rules=save.stockGameRules();clock.bindRules(rules);rules.set("random_tick_speed",4);
            var prior=new LinkedHashMap<String,byte[]>();
            for(var key:KEYS)prior.put(key,Files.readAllBytes(f.world.resolve(key)));
            clock.observeLevelRetry(path->{if(path.getFileName().toString().equals("level.dat_old"))attempts.incrementAndGet();});
            try(var cut=clock.stageCheckpoint(120,start.clocks().tick(true,true),10_000,Difficulty.HARD,null,null)){
                lastBatch(f);
                if(journal){
                    Path log=f.logs.resolve("journal-1.bin");byte[] raw=Files.readAllBytes(log);
                    var decoded=RescueJournalFrames.read(raw);
                    int frame=RescueJournalWriter.start(decoded.header()).length;
                    var buf=java.nio.ByteBuffer.wrap(raw).order(java.nio.ByteOrder.LITTLE_ENDIAN);
                    int len=buf.getInt(frame);raw[frame+8+len-1]^=1; // latest clock row, same extent and valid frame CRC
                    var crc=new java.util.zip.CRC32C();crc.update(raw,frame+8,len);buf.putInt(frame+4,(int)crc.getValue());
                    Files.write(log,raw,StandardOpenOption.TRUNCATE_EXISTING);
                    check(RescueJournalFrames.read(raw).problem()==null&&RescueJournalFrames.read(raw).torn()==0,"valid changed journal control");
                }else{
                    Path target=f.world.resolve(KEYS.get(1)),foreign=Files.createTempFile(target.getParent(),"foreign-",".dat");
                    Files.write(foreign,prior.get(KEYS.get(1)));Files.move(foreign,target,StandardCopyOption.REPLACE_EXISTING);
                }
                try{cut.publish();throw new AssertionError("initial unproved source accepted");}
                catch(SavedWorldStart.SaveWriteUncertain expected){}
            }
            check(attempts.get()==0&&!clock.hasPendingLevel(),"unproved initial group obtained retry custody");
            for(var key:KEYS)check(Arrays.equals(prior.get(key),Files.readAllBytes(f.world.resolve(key))),"unproved initial group moved "+key);
        }finally{try{save.close();throw new AssertionError("failed source retired healthy");}catch(IOException expected){}}
    }

    /** The ordinary >8 MiB base remains the existing unnamed cut, not
     * a new multi-file pending custody. The proof must be named first. */
    private static void unnamed(Fixture f)throws Exception{
        try(var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",24L<<20)){
            var clock=save.prepareStockClockSave();var start=clock.start();var rng=save.prepareStockRandomSequences();
            check(rng.enableOrdinaryPeriodicRetry()&&clock.enableOrdinaryLevelRetry(),"large initial owner");
            var rules=save.stockGameRules();clock.bindRules(rules);
            var storage=save.stockCommandStorage(f.world);var log=f.logs.resolve("journal-1.bin");
            for(int i=0;i<16&&(!Files.exists(log)||Files.size(log)<=(8L<<20));i++){
                byte[] noise=new byte[900_000];new Random(i).nextBytes(noise);
                storage.write("fixture","material",new CompoundTag(Map.of("data",new ByteArrayTag(noise))));
            }
            check(Files.size(log)>(8L<<20),"actual ordinary base threshold absent");
            var attempts=new AtomicInteger();
            clock.observeLevelRetry(path->{if(path.getFileName().toString().equals("level.dat_old"))attempts.incrementAndGet();});
            rules.set("random_tick_speed",4);
            try(var cut=clock.stageCheckpoint(130,start.clocks().tick(true,true),10_001,Difficulty.HARD,null,null)){
                try(var names=Files.list(f.logs)){
                    var files=names.filter(p->p.getFileName().toString().matches("journal-[0-9]+\\.bin")).sorted().toList();
                    check(files.size()==2&&RescueJournalFrames.read(Files.readAllBytes(files.getLast())).header().levelHash().isEmpty(),"actual unnamed initial group");
                }
                cut.publish();
            }
            check(attempts.get()==0&&!clock.hasPendingLevel()&&rule(f)==4,"unnamed group obtained named retry custody");
        }
        System.out.println("actual >8 MiB initial metadata group retains the strict unnamed-base publication path");
    }

    private static void online(Fixture f,Path assets)throws Exception{
        var factory=LocatorStockWorldFixture.factory(assets,PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin")),new LiveBlockPublications(),new TickRate());
        var attempts=new AtomicInteger();
        byte[] prior;Map<String,byte[]> latest;
        try(var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20);var lane=Executors.newSingleThreadExecutor()){
            try(var owner=factory.open(save,lane)){
                owner.bindFunctionRunner(ignored->{});owner.stockGameRules().set("random_tick_speed",0);owner.stockGameRules().set("spawn_mobs",0);
                owner.handedMillis(1000);owner.checkpointLocalWorld(); // initial healthy canonical weather/border baselines
                var field=SavedWorldStart.class.getDeclaredField("stockClockSave");field.setAccessible(true);
                var clock=(SavedWorldStart.StockClockSave)field.get(save);prior=Files.readAllBytes(f.world.resolve("level.dat"));
                clock.observeLevelRetry(p->{if(p.getFileName().toString().equals("level.dat_old")&&attempts.incrementAndGet()==1)
                    throw new IOException("Resource temporarily unavailable");});
                var before=owner.commandClock("minecraft:overworld").orElseThrow().totalTicks();
                check(owner.changeClock("minecraft:overworld",true,7).changed(),"actual global clock");
                owner.stockGameRules().set("random_tick_speed",4);owner.changeDifficulty(Difficulty.HARD);
                owner.bringAutosaveForward(1);check(owner.completedTick(6000),"production initial grouped autosave");
                lane.submit(()->{}).get(10,TimeUnit.SECONDS);
                check(clock.hasPendingLevel()&&attempts.get()==1&&rule(f)==4,"production initial grouped refusal not retained");
                latest=lastBatch(f);exactSidecars(f,latest);
                check(Arrays.equals(prior,Files.readAllBytes(f.world.resolve("level.dat")))&&
                        owner.commandClock("minecraft:overworld").orElseThrow().totalTicks()==before+7,"production old level and live clock");
                owner.checkpointLocalWorld(); // forced retry on existing storage lane
                check(!clock.hasPendingLevel()&&attempts.get()>=2,"production actual forced retry");
            }
        }
        try(var cold=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            check(cold.metadata().difficulty().name().equals("hard")&&rule(f)==4,"production cold group");
            for(var key:KEYS.subList(1,3))check(Arrays.equals(latest.get(key),Files.readAllBytes(f.world.resolve(key))),"production cold sidecar "+key);
        }
        System.out.println("actual OnlineWorldFactory first grouped autosave: independently durable clocks/rules, old level retained, forced metadata-lane retry and cold");
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("initial-level-group");
        try{
            direct(fixture(root.resolve("direct"),null),args.length==1?Path.of(args[0]):null);
            changedSource(fixture(root.resolve("foreign"),null),false);
            changedSource(fixture(root.resolve("journal"),null),true);
            unnamed(fixture(root.resolve("unnamed"),null));
            String assets=System.getenv("CALCITE_TEST_PLAY_ASSETS");
            if(assets!=null)online(fixture(root.resolve("online"),Path.of(assets)),Path.of(assets));
            System.out.println("initial named grouped level/clock/rules physical refusal, exact cold newest family, changed inode/valid-frame journal refused before publication");
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
