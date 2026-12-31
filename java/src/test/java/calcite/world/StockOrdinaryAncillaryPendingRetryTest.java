package calcite.world;

import calcite.LocatorStockWorldFixture;
import calcite.runtime.LiveBlockPublications;
import calcite.runtime.TickRate;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayJoinPackets.Difficulty;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Native Saving.Kept fixed typed schedule/stopwatch file ownership. */
public final class StockOrdinaryAncillaryPendingRetryTest {
    private static final String SCHEDULE="data/minecraft/scheduled_events.dat",WATCHES="data/minecraft/stopwatches.dat";
    private static final List<String> KEYS=List.of(SCHEDULE,WATCHES);
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private record Fixture(Path world,Path logs,Map<String,byte[]> prior){}
    private static void event(SavedScheduledFunctions events,String id,long tick){
        events.schedule(id,tick,new SavedScheduledFunctions.Callback(SavedScheduledFunctions.Kind.FUNCTION,id));
    }
    private static Fixture fixture(Path root,Path assets)throws Exception{
        Path world=root.resolve("world"),logs=Files.createDirectories(root.resolve("rescue"));
        if(assets==null)SavedWorldStartTest.setUp(Files.createDirectory(world));else StockWorldInitializer.createFlat(world,assets,42);
        try(var save=SavedWorldStart.open(world)){
            var schedule=save.prepareStockFunctionSchedule();event(schedule.events(),"fixture:initial",10000);schedule.checkpoint();
            var watches=save.prepareStockStopwatches();watches.handedMillis(1000);check(watches.create("fixture:initial"),"initial watch");watches.handedMillis(1050);watches.checkpoint();
        }
        var prior=new LinkedHashMap<String,byte[]>();
        for(String key:KEYS){byte[] raw=Files.readAllBytes(world.resolve(key));RescueJournalPlan.validateTimedFile(key,raw);prior.put(key,raw);}
        return new Fixture(world,logs,prior);
    }
    private record Owners(SavedWorldStart.StockFunctionSchedule schedule,SavedWorldStart.StockStopwatchSave watches){}
    private static Owners bind(SavedWorldStart save)throws IOException{
        var schedule=save.prepareStockFunctionSchedule();var watches=save.prepareStockStopwatches();
        var random=save.prepareStockRandomSequences();check(random.enableOrdinaryPeriodicRetry(),"ordinary journal owner absent");
        save.enableOrdinaryAncillaryRetry(schedule,watches);return new Owners(schedule,watches);
    }
    private static List<Path> logs(Fixture f)throws IOException{
        try(var p=Files.list(f.logs)){return p.filter(k->k.getFileName().toString().matches("journal-[0-9]+\\.bin")).sorted(
                Comparator.comparingLong(k->Long.parseLong(k.getFileName().toString().replace("journal-","").replace(".bin","")))).toList();}
    }
    private static List<byte[]> records(Fixture f,String key)throws IOException{
        var out=new ArrayList<byte[]>();
        for(Path path:logs(f)){
            var decoded=RescueJournalFrames.read(Files.readAllBytes(path));check(decoded.problem()==null&&decoded.torn()==0,"journal framing");
            for(var row:decoded.batches())for(var record:row.records())if(record.key().equals(key))out.add(record.payload());
        }
        return out;
    }
    private static void latest(Fixture f,String key,byte[] raw)throws IOException{
        check(Arrays.equals(records(f,key).getLast(),raw),"latest active journal differs "+key);
        RescueJournalPlan.validateTimedFile(key,raw);
    }
    private static CompoundTag body(byte[] raw)throws IOException{
        return (CompoundTag)((CompoundTag)NbtCodec.readNamed(AnvilCompression.GZIP.decompress(raw),NbtCodec.DEFAULT_LIMITS).tag()).children().get("data");
    }
    private static void independent(SavedWorldStart save,Fixture f,int n)throws IOException{
        var data=new CompoundTag(Map.of("v",new IntTag(n)));var storage=save.stockCommandStorage(f.world);
        storage.write("minecraft","independent",data);check(storage.read("minecraft","independent").equals(data),"other actual file save blocked");
    }
    private static void cold(Fixture f,Map<String,byte[]> exact)throws Exception{
        // Crash-style absent pending targets: the existing real rescue
        // loader reads the owner journal, not the fixture's intended state.
        for(String key:KEYS)Files.delete(f.world.resolve(key));
        try(var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            for(String key:KEYS)check(Arrays.equals(Files.readAllBytes(f.world.resolve(key)),exact.get(key)),"cold exact saved file "+key);
            check(save.prepareStockFunctionSchedule().events().packed().equals(body(exact.get(SCHEDULE))),"cold typed schedule");
            var watch=save.prepareStockStopwatches();watch.handedMillis(1000);
            for(var row:((CompoundTag)body(exact.get(WATCHES)).children().get("stopwatches")).children().entrySet())
                check(watch.elapsedMillis(row.getKey()).orElseThrow()==((LongTag)row.getValue()).value(),"cold typed stopwatch "+row.getKey());
        }
    }
    private static void cadence(Fixture f)throws Exception{
        var attempts=new int[2];var exact=new LinkedHashMap<String,byte[]>();var succeed=new AtomicBoolean();
        try(var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            var o=bind(save);var events=o.schedule.events();var watches=o.watches;
            watches.handedMillis(1000);event(events,"fixture:first",10001);check(watches.create("fixture:first"),"first watch");
            o.schedule.observeReissue((attempt,tmp,target,raw)->{
                attempts[0]++;latest(f,SCHEDULE,raw);exact.put(SCHEDULE,raw);
                if(!succeed.get())throw new IOException("Resource temporarily unavailable");
            });
            o.watches.observeReissue(new WorldTimeFiles.RandomSequenceReissueWitness(){
                public void beforeMove(int attempt,Path tmp,Path target,byte[] raw)throws IOException{latest(f,WATCHES,raw);}
                public void beforeDirectorySync(int attempt,Path tmp,Path target,byte[] raw)throws IOException{
                    attempts[1]++;exact.put(WATCHES,raw);
                    check(Files.notExists(tmp)&&Arrays.equals(raw,Files.readAllBytes(target)),"exact moved stopwatch inode differs");
                    if(!succeed.get())throw new IOException("Resource temporarily unavailable");
                }
            });
            long now=10_000;o.schedule.checkpointPeriodic(now);watches.checkpointPeriodic(now);
            check(Arrays.equals(attempts,new int[]{2,2})&&events.dirty()&&!save.checkpointDrainedRescue(),"two actual typed pending receipts not retained");
            check(Arrays.equals(f.prior.get(SCHEDULE),Files.readAllBytes(f.world.resolve(SCHEDULE)))&&Arrays.equals(exact.get(WATCHES),Files.readAllBytes(f.world.resolve(WATCHES))),"pending exact prior/moved physical images");
            for(String key:KEYS)check(records(f,key).size()==1,"initial durable record not unique "+key);
            independent(save,f,1);
            try{save.prepareStockFunctionSchedule();throw new AssertionError("duplicate schedule owner accepted");}catch(IOException expected){}
            try{save.prepareStockStopwatches();throw new AssertionError("duplicate stopwatch owner accepted");}catch(IOException expected){}
            long[] delays={1,2,4,8,16,30,30};Map<String,byte[]> initial=Map.copyOf(exact);
            for(int i=0;i<delays.length;i++){
                now+=delays[i]*1_000_000_000L;
                o.schedule.retryDue(now-1);watches.retryDue(now-1);check(Arrays.equals(attempts,new int[]{2+i,2+i}),"retry before exact native deadline");
                if(i==1){
                    event(events,"fixture:second",10002);watches.handedMillis(1100);check(watches.create("fixture:second"),"newer watch");
                    o.schedule.checkpointPeriodic(now-1);watches.checkpointPeriodic(now-1);
                    check(Arrays.equals(attempts,new int[]{2+i,2+i}),"new checkpoint skipped native backoff");
                    for(String key:KEYS)check(records(f,key).size()==2&&!Arrays.equals(initial.get(key),records(f,key).getLast()),"newer actual save was not durable during file backoff "+key);
                    check(body(records(f,SCHEDULE).getLast()).equals(events.packed()),"newer schedule journal before any move");
                    check(((CompoundTag)body(records(f,WATCHES).getLast()).children().get("stopwatches")).children().containsKey("fixture:second"),"newer stopwatch journal before any move");
                }
                if(i==delays.length-1){
                    // These live changes were NOT in a later handed save.
                    // The earlier durable cut must not acknowledge them.
                    event(events,"fixture:unhanded",10003);watches.handedMillis(1150);check(watches.create("fixture:unhanded"),"younger live watch");
                    succeed.set(true);
                }
                o.schedule.retryDue(now);watches.retryDue(now);
                check(Arrays.equals(attempts,new int[]{3+i,3+i}),"each fixed file deadline");
                for(String key:KEYS){
                    check(records(f,key).size()==(i==0?1:2),"missing/duplicate newest record "+key);
                    if(i==0)check(Arrays.equals(initial.get(key),exact.get(key)),"unchanged retry reencoded "+key);
                    if(i==1)check(!Arrays.equals(initial.get(key),exact.get(key)),"newer handoff wasn't journaled "+key);
                }
                if(!succeed.get())check(!save.checkpointDrainedRescue(),"pending source retired");
                independent(save,f,i+2);
            }
            check(events.dirty()&&!body(exact.get(SCHEDULE)).equals(events.packed()),"younger unhanded schedule acknowledged");
            check(!((CompoundTag)body(exact.get(WATCHES)).children().get("stopwatches")).children().containsKey("fixture:unhanded"),"unhanded stopwatch persisted by retry");
            o.schedule.checkpointPeriodic(now+1);watches.checkpointPeriodic(now+1);
            check(!events.dirty()&&body(exact.get(SCHEDULE)).equals(events.packed()),"new actual schedule cut not accepted");
            check(((CompoundTag)body(exact.get(WATCHES)).children().get("stopwatches")).children().keySet().equals(Set.of("fixture:initial","fixture:first","fixture:second","fixture:unhanded")),"new actual stopwatch cut");
            for(String key:KEYS)check(Arrays.equals(exact.get(key),Files.readAllBytes(f.world.resolve(key))),"physical final image "+key);
        }
        cold(f,exact);
        System.out.println("two typed ordinary files: exact 1/2/4/8/16/30/30 deadlines, schedule pre-move and stopwatch postmove, fresh durable newer capture, unhanded dirty successor, independent saves and exact cold");
    }
    private static void compacted(Fixture f)throws Exception{
        var exact=new LinkedHashMap<String,byte[]>();var counts=new int[2];
        try(var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",1200L)){
            var o=bind(save);o.watches.handedMillis(1000);event(o.schedule.events(),"fixture:first",10001);o.watches.create("fixture:first");
            o.schedule.observeReissue((attempt,tmp,target,raw)->{latest(f,SCHEDULE,raw);exact.put(SCHEDULE,raw);if(++counts[0]<=2)throw new IOException("Resource temporarily unavailable");});
            o.watches.observeReissue((attempt,tmp,target,raw)->{latest(f,WATCHES,raw);exact.put(WATCHES,raw);if(++counts[1]<=2)throw new IOException("Resource temporarily unavailable");});
            o.schedule.checkpointPeriodic(0);o.watches.checkpointPeriodic(0);
            for(int i=0;i<14;i++)independent(save,f,i);
            check(!logs(f).getFirst().getFileName().toString().equals("journal-1.bin"),"actual compacted source absent");
            for(String key:KEYS)latest(f,key,exact.get(key));
            check(!save.checkpointDrainedRescue(),"compacted pending source retired");
            o.schedule.retryDue(1_000_000_000L);o.watches.retryDue(1_000_000_000L);
            check(Arrays.equals(counts,new int[]{3,3}),"compacted exact durable pending files did not resume");
            for(String key:KEYS)check(Arrays.equals(exact.get(key),Files.readAllBytes(f.world.resolve(key))),"compacted physical source "+key);
        }
        cold(f,exact);System.out.println("both actual pending typed files survive named journal compaction and exact cold recovery");
    }
    private static void newerBeforeRetryCold(Fixture f)throws Exception{
        var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20);
        var attempts=new int[2];var exact=new LinkedHashMap<String,byte[]>();
        try{
            var o=bind(save);o.watches.handedMillis(1000);
            event(o.schedule.events(),"fixture:first",10001);o.watches.create("fixture:first");
            o.schedule.observeReissue((attempt,tmp,target,raw)->{attempts[0]++;throw new IOException("Resource temporarily unavailable");});
            o.watches.observeReissue((attempt,tmp,target,raw)->{attempts[1]++;throw new IOException("Resource temporarily unavailable");});
            o.schedule.checkpointPeriodic(0);o.watches.checkpointPeriodic(0);
            event(o.schedule.events(),"fixture:newest",10002);o.watches.handedMillis(1050);o.watches.create("fixture:newest");
            o.schedule.checkpointPeriodic(500_000_000L);o.watches.checkpointPeriodic(500_000_000L);
            check(Arrays.equals(attempts,new int[]{2,2})&&!save.checkpointDrainedRescue(),"newest journal save changed physical backoff or retired it");
            for(String key:KEYS){
                check(records(f,key).size()==2&&Arrays.equals(f.prior.get(key),Files.readAllBytes(f.world.resolve(key))),"newest saved file didn't wait physically");
                exact.put(key,records(f,key).getLast());
            }
            check(body(exact.get(SCHEDULE)).equals(o.schedule.events().packed()),"latest accepted schedule not in journal");
            check(((CompoundTag)body(exact.get(WATCHES)).children().get("stopwatches")).children().containsKey("fixture:newest"),"latest accepted watch not in journal");
        }finally{try{save.close();throw new AssertionError("pending source retired on close");}catch(IOException expected){}}
        cold(f,exact);System.out.println("new actual checkpoint during physical backoff: newer exact dual journal records durable, both old targets unchanged, no target retry, cold latest recovery");
    }
    /** All three real ordinary file owners receive a complete second
     * checkpoint during physical backoff. The newest handed state is the
     * one recovered after close, even if live state has advanced again. */
    private static void allThreeBeforeRetryCold(Fixture f,Path witness)throws Exception{
        final String rng="data/minecraft/random_sequences.dat";
        final String stream="minecraft:quest";
        try(var initial=SavedWorldStart.open(f.world)){
            var sequences=initial.prepareStockRandomSequences();sequences.values().draw(stream,1000);sequences.checkpoint();
        }
        var keys=List.of(SCHEDULE,rng,WATCHES);var old=new LinkedHashMap<String,byte[]>(f.prior);
        old.put(rng,Files.readAllBytes(f.world.resolve(rng)));
        var exact=new LinkedHashMap<String,byte[]>();var attempts=new int[3];
        var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20);
        try{
            var schedule=save.prepareStockFunctionSchedule();var watches=save.prepareStockStopwatches();
            var sequences=save.prepareStockRandomSequences();check(sequences.enableOrdinaryPeriodicRetry(),"ordinary RNG owner absent");
            var values=sequences.values();
            save.enableOrdinaryAncillaryRetry(schedule,watches);
            var events=schedule.events();watches.handedMillis(1000);
            schedule.observeReissue((attempt,tmp,target,raw)->{attempts[0]++;throw new IOException("Resource temporarily unavailable");});
            sequences.observeReissue((attempt,tmp,target,raw)->{attempts[1]++;throw new IOException("Resource temporarily unavailable");});
            watches.observeReissue((attempt,tmp,target,raw)->{attempts[2]++;throw new IOException("Resource temporarily unavailable");});
            event(events,"fixture:first",10001);values.draw(stream,1000);watches.create("fixture:first");
            schedule.checkpointPeriodic(0);sequences.checkpointPeriodic(0);watches.checkpointPeriodic(0);
            for(var key:keys)check(records(f,key).size()==1,"initial exact saved row "+key);
            var first=Map.of(SCHEDULE,records(f,SCHEDULE).getLast(),rng,records(f,rng).getLast(),WATCHES,records(f,WATCHES).getLast());
            event(events,"fixture:newest",10002);values.draw(stream,1000);watches.handedMillis(1050);watches.create("fixture:newest");
            long cut=500_000_000L;
            schedule.checkpointPeriodic(cut);sequences.checkpointPeriodic(cut);watches.checkpointPeriodic(cut);
            check(Arrays.equals(attempts,new int[]{2,2,2}),"three-file newer cut changed retry deadlines");
            for(var key:keys){
                var rows=records(f,key);
                check(rows.size()==2&&!Arrays.equals(first.get(key),rows.getLast()),"newest handed row not durable during backoff: "+key);
                check(Arrays.equals(old.get(key),Files.readAllBytes(f.world.resolve(key))),"unexpected physical retry: "+key);
                exact.put(key,rows.getLast());
            }
            check(body(exact.get(rng)).equals(values.packed())&&body(exact.get(SCHEDULE)).equals(events.packed()),"actual newest typed handed state");
            if(witness!=null){
                Files.createDirectories(witness);Files.copy(f.world.resolve("level.dat"),witness.resolve("level.dat"));
                for(var key:keys){
                    var file=Path.of(key).getFileName().toString();
                    Files.write(witness.resolve("first-"+file),first.get(key));
                    Files.write(witness.resolve("last-"+file),exact.get(key));
                }
            }
            event(events,"fixture:unhanded",10003);values.draw(stream,1000);watches.handedMillis(1100);watches.create("fixture:unhanded");
            schedule.retryDue(999_999_999L);sequences.retryDue(999_999_999L);watches.retryDue(999_999_999L);
            check(Arrays.equals(attempts,new int[]{2,2,2}),"unhanded early retry");
            check(!values.packed().equals(body(exact.get(rng))),"younger RNG draw did not change");
            independent(save,f,1);check(!save.checkpointDrainedRescue(),"three-file pending journal retired");
        }finally{try{save.close();throw new AssertionError("pending source retired on close");}catch(IOException expected){}}
        for(var key:keys)check(Arrays.equals(old.get(key),Files.readAllBytes(f.world.resolve(key))),"retained physical before-image");
        cold(f,exact); // verifies schedule and stopwatch, and replays the third durable file too
        try(var recovered=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            check(Arrays.equals(exact.get(rng),Files.readAllBytes(f.world.resolve(rng)))&&
                    recovered.prepareStockRandomSequences().values().packed().equals(body(exact.get(rng))),"latest exact handed RNG cold recovery");
        }
        System.out.println("three real typed files: six durable handed raw rows, no physical retry before deadline, latest three recover cold, younger live state excluded");
    }

    private static void changedIdentity(Fixture f)throws Exception{
        var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20);var attempts=new AtomicInteger();
        try{
            var o=bind(save);event(o.schedule.events(),"fixture:first",10001);
            o.schedule.observeReissue((attempt,tmp,target,raw)->{attempts.incrementAndGet();throw new IOException("Resource temporarily unavailable");});
            o.schedule.checkpointPeriodic(0);
            Path target=f.world.resolve(SCHEDULE);var replacement=Files.createTempFile(target.getParent(),"foreign-",".dat");
            Files.write(replacement,f.prior.get(SCHEDULE));Files.move(replacement,target,StandardCopyOption.REPLACE_EXISTING);
            try{o.schedule.retryDue(1_000_000_000L);throw new AssertionError("same-byte different inode pending accepted");}
            catch(SavedWorldStart.SaveWriteUncertain expected){check(expected.part()==SavedWorldStart.SaveWriteUncertain.Part.WORLD_TIME,"wrong pending fence");}
            check(attempts.get()==2&&Arrays.equals(f.prior.get(SCHEDULE),Files.readAllBytes(target)),"changed identity attempted move");
            try{independent(save,f,1);throw new AssertionError("sticky source fence bypass");}catch(IOException expected){}
        }finally{try{save.close();throw new AssertionError("uncertain pending lease closed healthy");}catch(IOException expected){}}
        System.out.println("same-byte foreign inode refused before schedule reissue; sticky existing source fence");
    }
    private static void actualOnline(Fixture f,Path assets)throws Exception{
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var factory=LocatorStockWorldFixture.factory(assets,registry,new LiveBlockPublications(),new TickRate());
        var count=new int[2];var exact=new LinkedHashMap<String,byte[]>();
        try(var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20);var lane=Executors.newSingleThreadExecutor()){
            var owner=factory.open(save,lane);
            try(owner){
                owner.bindFunctionRunner(ignored->{});owner.stockGameRules().set("random_tick_speed",0);owner.stockGameRules().set("spawn_mobs",0);
                owner.handedMillis(1000);
                var sf=SavedWorldStart.class.getDeclaredField("ordinaryScheduleOwner");sf.setAccessible(true);
                var wf=SavedWorldStart.class.getDeclaredField("ordinaryStopwatchOwner");wf.setAccessible(true);
                var schedule=(SavedWorldStart.StockFunctionSchedule)sf.get(save);var watches=(SavedWorldStart.StockStopwatchSave)wf.get(save);
                check(schedule!=null&&watches!=null&&schedule.events()==owner.scheduledFunctions().orElseThrow(),"production bound ancillary owner absent");
                event(schedule.events(),"fixture:first",10001);check(owner.stopwatches().orElseThrow().create("fixture:first"),"actual watch");
                schedule.observeReissue((attempt,tmp,target,raw)->{latest(f,SCHEDULE,raw);exact.put(SCHEDULE,raw);if(++count[0]<=2)throw new IOException("Resource temporarily unavailable");});
                watches.observeReissue((attempt,tmp,target,raw)->{latest(f,WATCHES,raw);exact.put(WATCHES,raw);if(++count[1]<=2)throw new IOException("Resource temporarily unavailable");});
                owner.changeDifficulty(Difficulty.HARD);owner.bringAutosaveForward(1);check(owner.completedTick(6000),"actual periodic autosave absent");
                check(Arrays.equals(count,new int[]{2,2})&&!save.checkpointDrainedRescue(),"production failed files were not pending");
                lane.submit(()->{}).get(10,TimeUnit.SECONDS);
                check(LevelDatFile.readCurrent(f.world).difficulty().name().equals("hard"),"independent production metadata not published");
                independent(save,f,11);
                Thread.sleep(1120);owner.completedTick(6000);
                check(Arrays.equals(count,new int[]{3,3})&&!schedule.events().dirty(),"actual later completed tick didn't retry both");
                for(String key:KEYS)check(Arrays.equals(exact.get(key),Files.readAllBytes(f.world.resolve(key))),"actual production retry physical "+key);
            }
        }
        cold(f,exact);System.out.println("actual OnlineWorldFactory autosave retains both failed files; independent metadata and command save, real later tick retries both, exact cold");
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-ancillary-retry");
        try{
            if(args.length==2&&args[0].equals("--three-file-witness")){
                allThreeBeforeRetryCold(fixture(root.resolve("all-three"),null),Path.of(args[1]));return;
            }
            if(args.length!=0)throw new IllegalArgumentException("optional --three-file-witness <folder>");
            cadence(fixture(root.resolve("cadence"),null));compacted(fixture(root.resolve("compacted"),null));
            newerBeforeRetryCold(fixture(root.resolve("new-before-retry"),null));allThreeBeforeRetryCold(fixture(root.resolve("all-three"),null),null);changedIdentity(fixture(root.resolve("foreign"),null));
            String assets=System.getenv("CALCITE_TEST_PLAY_ASSETS");
            if(assets!=null)actualOnline(fixture(root.resolve("actual"),Path.of(assets)),Path.of(assets));
            else calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
