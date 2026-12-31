package calcite.world;

import calcite.wire.PlayJoinPackets.Difficulty;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;

/** Named ordinary pending level pair; real clock/rule file changes continue
 * independently, retaining newest durable level metadata before physical retry. */
public final class StockPendingLevelClockRulesTest {
    private static final List<String> KEYS=List.of("level.dat","data/minecraft/game_rules.dat","data/minecraft/world_clocks.dat");
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private record Fixture(Path world,Path logs){}
    private static Fixture fixture(Path root)throws Exception{
        Path world=Files.createDirectories(root.resolve("world")),logs=Files.createDirectory(root.resolve("rescue"));
        SavedWorldStartTest.setUp(world);
        try(var save=SavedWorldStart.open(world)){
            var clock=save.prepareStockClockSave();var clocks=clock.start().clocks();
            var rules=save.stockGameRules();clock.bindRules(rules);rules.set("random_tick_speed",3);
            clocks=clocks.tick(true,true);
            clock.checkpoint(clock.start().metadata().time()+1,clocks,1000,Difficulty.NORMAL);
            clock.checkpoint(clock.start().metadata().time()+1,clocks,1001,Difficulty.NORMAL);
        }
        for(var key:KEYS)RescueJournalPlan.validateTimedFile(key,Files.readAllBytes(world.resolve(key)));
        return new Fixture(world,logs);
    }
    private static Map<String,byte[]> latest(Fixture f,int n)throws IOException{
        var rows=RescueJournalFrames.read(Files.readAllBytes(f.logs.resolve("journal-1.bin")));
        check(rows.problem()==null&&rows.torn()==0&&rows.batches().size()==n,"actual journal batch count/framing");
        var values=new LinkedHashMap<String,byte[]>();
        for(var batch:rows.batches())for(var record:batch.records())values.put(record.key(),record.payload());
        return values;
    }
    private static long deadline(SavedWorldStart.StockClockSave clock)throws Exception{
        var field=clock.getClass().getDeclaredField("levelRetryAt");field.setAccessible(true);return (long)field.get(clock);
    }
    private static int rule(Fixture f)throws IOException{
        var root=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(f.world.resolve(KEYS.get(1)))).tag();
        return ((IntTag)((CompoundTag)root.children().get("data")).children().get("minecraft:random_tick_speed")).value();
    }
    private static void family(Fixture f,boolean coldOnly,Path witness)throws Exception{
        byte[] before; Map<String,byte[]> finalImages;
        var attempts=new AtomicInteger();var succeed=new AtomicBoolean();
        var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20);
        Throwable problem=null;
        try{
            var clock=save.prepareStockClockSave();var start=clock.start();
            var rng=save.prepareStockRandomSequences();check(rng.enableOrdinaryPeriodicRetry(),"ordinary retry scope");
            check(clock.enableOrdinaryLevelRetry(),"ordinary metadata retry scope");
            var rules=save.stockGameRules();clock.bindRules(rules);
            clock.checkpoint(start.metadata().time(),start.clocks(),1002,Difficulty.NORMAL);
            before=Files.readAllBytes(f.world.resolve("level.dat"));
            clock.observeLevelRetry(path->{if(path.getFileName().toString().equals("level.dat_old")){
                attempts.incrementAndGet();if(!succeed.get())throw new IOException("Resource temporarily unavailable");
            }});
            clock.checkpoint(120,start.clocks(),10_000,Difficulty.HARD);
            check(clock.hasPendingLevel()&&attempts.get()==1,"level-only pending not established");
            clock.retryPendingLevel(deadline(clock),false);long due=deadline(clock);
            check(attempts.get()==2,"second known level refusal");
            var nextClocks=start.clocks().tick(true,true);
            rules.set("random_tick_speed",4);
            // The second actual metadata snapshot was not level-only.
            clock.checkpoint(121,nextClocks,10_001,Difficulty.EASY);
            check(clock.hasPendingLevel()&&attempts.get()==2&&deadline(clock)==due,"independent sidecars altered level backoff");
            var first=latest(f,3);
            check(rule(f)==4&&Arrays.equals(first.get(KEYS.get(1)),Files.readAllBytes(f.world.resolve(KEYS.get(1))))&&
                    Arrays.equals(first.get(KEYS.get(2)),Files.readAllBytes(f.world.resolve(KEYS.get(2)))),"clock/rule sidecars not physically accepted");
            check(Arrays.equals(before,Files.readAllBytes(f.world.resolve("level.dat")))&&
                    Arrays.equals(before,Files.readAllBytes(f.world.resolve("level.dat_old"))),"pending pair changed");
            rules.set("random_tick_speed",9);
            clock.checkpoint(122,nextClocks.tick(true,true),10_002,Difficulty.HARD);
            finalImages=latest(f,4);
            check(rule(f)==9&&attempts.get()==2&&clock.hasPendingLevel()&&!save.checkpointDrainedRescue(),"newest sidecar family not independently durable");
            for(var key:KEYS.subList(1,3))check(Arrays.equals(finalImages.get(key),Files.readAllBytes(f.world.resolve(key))),"latest accepted sidecar "+key);
            if(witness!=null){
                Files.createDirectories(witness);Files.write(witness.resolve("before-level.dat"),before);
                for(var key:KEYS){
                    var name=Path.of(key).getFileName().toString();
                    Files.write(witness.resolve("first-"+name),first.get(key));Files.write(witness.resolve("last-"+name),finalImages.get(key));
                }
            }
            if(!coldOnly){
                succeed.set(true);clock.retryPendingLevel(due,false);
                check(attempts.get()==3&&!clock.hasPendingLevel(),"latest pending level did not retry");
                for(var key:KEYS)check(Arrays.equals(finalImages.get(key),Files.readAllBytes(f.world.resolve(key))),"final exact file "+key);
                check(Arrays.equals(before,Files.readAllBytes(f.world.resolve("level.dat_old"))),"previous exact level");
            }
        }catch(Exception|Error failed){problem=failed;throw failed;}
        finally{
            if(problem!=null){try{save.close();}catch(IOException close){problem.addSuppressed(close);}}
            else if(coldOnly){try{save.close();throw new AssertionError("pending level pruned");}catch(IOException expected){}}
            else save.close();
        }
        try(var cold=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            for(var key:KEYS)check(Arrays.equals(finalImages.get(key),Files.readAllBytes(f.world.resolve(key))),"cold newest full metadata "+key);
            check(cold.metadata().time()==122&&cold.metadata().difficulty().name().equals("hard")&&rule(f)==9,"cold level/rule state");
        }
    }
    private static void dueAndRefused(Fixture f)throws Exception{
        var attempts=new AtomicInteger();var succeed=new AtomicBoolean();
        try(var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            var clock=save.prepareStockClockSave();var start=clock.start();var seq=save.prepareStockRandomSequences();
            check(seq.enableOrdinaryPeriodicRetry()&&clock.enableOrdinaryLevelRetry(),"retry owner");
            var rules=save.stockGameRules();clock.bindRules(rules);
            clock.checkpoint(start.metadata().time(),start.clocks(),1002,Difficulty.NORMAL);
            var prior=Files.readAllBytes(f.world.resolve("level.dat"));
            clock.observeLevelRetry(path->{if(path.getFileName().toString().equals("level.dat_old")){
                attempts.incrementAndGet();if(!succeed.get())throw new IOException("Resource temporarily unavailable");
            }});
            clock.checkpoint(130,start.clocks(),20_000,Difficulty.HARD);
            long due=deadline(clock);
            while(System.nanoTime()-due<0)Thread.sleep(2);
            rules.set("random_tick_speed",7);
            clock.checkpoint(131,start.clocks().tick(true,true),20_001,Difficulty.EASY);
            check(attempts.get()==2&&clock.hasPendingLevel()&&rule(f)==7&&deadline(clock)>due,"due known refusal did not allow exact sidecars");
            var images=latest(f,3);check(Arrays.equals(prior,Files.readAllBytes(f.world.resolve("level.dat"))),"refused due moved primary");
            for(var k:KEYS.subList(1,3))check(Arrays.equals(images.get(k),Files.readAllBytes(f.world.resolve(k))),"due sidecar "+k);
            succeed.set(true);clock.retryPendingLevel(deadline(clock),false);
            check(!clock.hasPendingLevel()&&attempts.get()==3,"due successor exact retry");
        }
    }
    private static void guarded(Fixture f)throws Exception{
        var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20);
        var attempts=new AtomicInteger();
        try{
            var clock=save.prepareStockClockSave();var start=clock.start();var seq=save.prepareStockRandomSequences();
            check(seq.enableOrdinaryPeriodicRetry()&&clock.enableOrdinaryLevelRetry(),"guarded retry owner");
            var rules=save.stockGameRules();clock.bindRules(rules);
            clock.checkpoint(start.metadata().time(),start.clocks(),1002,Difficulty.NORMAL);
            clock.observeLevelRetry(path->{if(path.getFileName().toString().equals("level.dat_old")){
                attempts.incrementAndGet();throw new IOException("Resource temporarily unavailable");
            }});
            clock.checkpoint(140,start.clocks(),30_000,Difficulty.HARD);
            var before=Files.readAllBytes(f.world.resolve("level.dat"));
            rules.set("random_tick_speed",7);
            var clocks=start.clocks().tick(true,true);
            // An unrelated weather owner still cannot opportunistically
            // cross the named pending level's clock/rule-only proof.
            var weather=new SavedWorldWeather.Banks(new PreparedOverworldEnvironment.Weather(123,4,5,true,true,true),Map.of());
            try(var forbidden=clock.stageCheckpoint(141,clocks,30_001,Difficulty.EASY,weather,null)){
                throw new AssertionError("unowned weather admitted");
            }catch(IOException expected){}
            latest(f,2);check(attempts.get()==1,"unsupported metadata tried level");
            var rulesPath=f.world.resolve(KEYS.get(1));var original=Files.readAllBytes(rulesPath);
            try(var cut=clock.stageCheckpoint(141,clocks,30_001,Difficulty.EASY,null,null)){
                Path foreign=Files.createTempFile(rulesPath.getParent(),"foreign-",".dat");
                Files.write(foreign,original);Files.move(foreign,rulesPath,StandardCopyOption.REPLACE_EXISTING);
                try{cut.publish();throw new AssertionError("same-byte replaced sidecar inode accepted");}
                catch(SavedWorldStart.SaveWriteUncertain expected){}
            }
            check(attempts.get()==1&&Arrays.equals(original,Files.readAllBytes(rulesPath))&&
                    Arrays.equals(before,Files.readAllBytes(f.world.resolve("level.dat"))),"changed sidecar source attempted write");
        }finally{try{save.close();throw new AssertionError("failed sidecar source cleared journal");}catch(IOException expected){}}
        System.out.println("named level metadata refuses unrelated weather and changed same-byte sidecar inode before publication");
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("pending-clock-rule");
        try{
            family(fixture(root.resolve("retry")),false,args.length==1?Path.of(args[0]):null);
            family(fixture(root.resolve("cold")),true,null);
            dueAndRefused(fixture(root.resolve("due")));
            guarded(fixture(root.resolve("guarded")));
            System.out.println("named pending level: two actual clock+rule families progress, unchanged exact level pair until retry, both retry/cold latest three raw files");
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
