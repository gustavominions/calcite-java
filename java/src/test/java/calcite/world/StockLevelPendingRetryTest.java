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

/** Exact ordinary level-only newest pending pair, never reissue a moved primary. */
public final class StockLevelPendingRetryTest {
    private static void check(boolean yes,String reason){if(!yes)throw new AssertionError(reason);}
    private record Fixture(Path world,Path logs){}
    private static Fixture fixture(Path root,Path assets)throws Exception{
        Path world=root.resolve("world"),logs=Files.createDirectories(root.resolve("rescue"));
        if(assets==null)SavedWorldStartTest.setUp(Files.createDirectory(world));else StockWorldInitializer.createFlat(world,assets,42);
        // Two ordinary completed level snapshots create a current canonical
        // primary and its genuinely current exact previous backup.
        try(var save=SavedWorldStart.open(world)){
            var clock=save.prepareStockClockSave();var clocks=clock.start().clocks();
            clock.checkpoint(clock.start().metadata().time(),clocks,1000,Difficulty.NORMAL);
            clock.checkpoint(clock.start().metadata().time(),clocks,1001,Difficulty.NORMAL);
        }
        RescueJournalPlan.validateTimedFile("level.dat",Files.readAllBytes(world.resolve("level.dat")));
        RescueJournalPlan.validateTimedFile("level.dat",Files.readAllBytes(world.resolve("level.dat_old")));
        return new Fixture(world,logs);
    }
    private record Owner(SavedWorldStart.StockClockSave clock,WorldClockBanks clocks){}
    private static Owner bind(SavedWorldStart save)throws Exception{
        var clock=save.prepareStockClockSave();var clocks=clock.start().clocks();
        var random=save.prepareStockRandomSequences();check(random.enableOrdinaryPeriodicRetry(),"ordinary journal owner absent");
        clock.enableOrdinaryLevelRetry();
        clock.checkpoint(clock.start().metadata().time(),clocks,1002,Difficulty.NORMAL);
        return new Owner(clock,clocks);
    }
    private static List<byte[]> records(Fixture f)throws IOException{
        var out=new ArrayList<byte[]>();
        try(var paths=Files.list(f.logs)){
            for(var p:paths.filter(k->k.getFileName().toString().matches("journal-[0-9]+\\.bin")).sorted(
                    Comparator.comparingLong(k->Long.parseLong(k.getFileName().toString().replace("journal-","").replace(".bin","")))).toList()){
                var read=RescueJournalFrames.read(Files.readAllBytes(p));check(read.problem()==null&&read.torn()==0,"physical journal frame");
                for(var batch:read.batches())for(var record:batch.records())if(record.key().equals("level.dat"))out.add(record.payload());
            }
        }
        return out;
    }
    private static byte[] latest(Fixture f)throws IOException{return records(f).getLast();}
    private static LevelData level(byte[] raw)throws IOException{
        var doc=(CompoundTag)NbtCodec.readNamed(AnvilCompression.GZIP.decompress(raw),NbtCodec.DEFAULT_LIMITS).tag();
        return LevelData.parse((CompoundTag)doc.children().get("Data"));
    }
    private static long deadline(SavedWorldStart.StockClockSave clock)throws Exception{
        var field=clock.getClass().getDeclaredField("levelRetryAt");field.setAccessible(true);return (long)field.get(clock);
    }
    private static void independent(SavedWorldStart save,Fixture f,int value)throws IOException{
        var data=new CompoundTag(Map.of("v",new IntTag(value)));var storage=save.stockCommandStorage(f.world);
        storage.write("minecraft","independent",data);check(storage.read("minecraft","independent").equals(data),"independent actual command save blocked");
    }
    private static void cadence(Fixture f)throws Exception{
        byte[] prior,finalRaw;
        var attempts=new AtomicInteger();var succeed=new AtomicBoolean();
        try(var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            var o=bind(save);var clock=o.clock;prior=Files.readAllBytes(f.world.resolve("level.dat"));
            clock.observeLevelRetry(path->{
                if(path.getFileName().toString().equals("level.dat_old")){
                    attempts.incrementAndGet();
                    check(Arrays.equals(prior,Files.readAllBytes(path))&&Arrays.equals(prior,Files.readAllBytes(f.world.resolve("level.dat"))),"actual backup move/old primary before refusal");
                    if(!succeed.get())throw new IOException("Resource temporarily unavailable");
                }
            });
            clock.checkpoint(120,o.clocks,10_000,Difficulty.HARD);
            check(attempts.get()==1&&clock.hasPendingLevel()&&!save.checkpointDrainedRescue(),"actual level-only transient didn't become pending");
            check(level(latest(f)).time()==120&&level(latest(f)).difficulty().name().equals("hard"),"journal missing exact prior pending level");
            check(Arrays.equals(prior,Files.readAllBytes(f.world.resolve("level.dat")))&&Arrays.equals(prior,Files.readAllBytes(f.world.resolve("level.dat_old"))),"pending physical pair not exact");
            independent(save,f,1);
            long initialDeadline=deadline(clock),at=initialDeadline;long[] delay={2,4,8,16,30,30};
            for(int i=0;i<=delay.length;i++){
                clock.retryPendingLevel(at-1,false);check(attempts.get()==1+i,"early level retry");
                if(i==1){
                    clock.checkpoint(121,o.clocks,10_001,Difficulty.EASY);
                    check(attempts.get()==1+i&&deadline(clock)==at,"newer actual level save shortened backoff");
                    check(level(latest(f)).time()==121&&level(latest(f)).difficulty().name().equals("easy"),"newest level not already named in durable journal");
                    check(Arrays.equals(prior,Files.readAllBytes(f.world.resolve("level.dat"))),"newest level replaced target before deadline");
                }
                if(i==delay.length)succeed.set(true);
                clock.retryPendingLevel(at,false);check(attempts.get()==2+i,"exact level retry deadline");
                if(!succeed.get()){
                    check(clock.hasPendingLevel()&&!save.checkpointDrainedRescue(),"unresolved level retired journal");
                    long next=deadline(clock);check(next-at==delay[i]*1_000_000_000L,"native level backoff");at=next;
                    check(Arrays.equals(prior,Files.readAllBytes(f.world.resolve("level.dat"))),"retry moved failed primary");
                }
                independent(save,f,2+i);
            }
            finalRaw=latest(f);
            check(!clock.hasPendingLevel()&&Arrays.equals(finalRaw,Files.readAllBytes(f.world.resolve("level.dat")))&&
                    Arrays.equals(prior,Files.readAllBytes(f.world.resolve("level.dat_old"))),"exact latest primary/previous physical receipt");
            check(records(f).size()==3,"duplicate level journal record during unchanged reissues");
        }
        try(var cold=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            check(Arrays.equals(finalRaw,Files.readAllBytes(f.world.resolve("level.dat")))&&cold.metadata().time()==121,"cold latest ordinary level");
        }
        System.out.println("actual ordinary level pair: moved exact old backup/unchanged primary, newest durable before retry, 1/2/4/8/16/30/30, independent saves, exact latest primary/backup/cold");
    }
    private static void compacted(Fixture f)throws Exception{
        byte[] finalRaw;var attempts=new AtomicInteger();
        try(var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",1200L)){
            var o=bind(save);var clock=o.clock;byte[] prior=Files.readAllBytes(f.world.resolve("level.dat"));
            clock.observeLevelRetry(path->{if(path.getFileName().toString().equals("level.dat_old")&&attempts.incrementAndGet()<=1)
                throw new IOException("Resource temporarily unavailable");});
            clock.checkpoint(120,o.clocks,10_000,Difficulty.HARD);
            for(int i=0;i<12;i++)independent(save,f,i);
            check(!Files.exists(f.logs.resolve("journal-1.bin"))&&clock.hasPendingLevel(),"pending actual named journal did not compact");
            check(level(latest(f)).time()==120&&!save.checkpointDrainedRescue(),"compacted pending prior retired");
            clock.checkpoint(122,o.clocks,10_002,Difficulty.EASY);finalRaw=latest(f);
            check(level(finalRaw).time()==122&&attempts.get()==1&&Arrays.equals(prior,Files.readAllBytes(f.world.resolve("level.dat"))),"newest named compacted level moved early");
            clock.retryPendingLevel(deadline(clock),false);
            check(!clock.hasPendingLevel()&&attempts.get()==2&&Arrays.equals(finalRaw,Files.readAllBytes(f.world.resolve("level.dat")))&&
                    Arrays.equals(prior,Files.readAllBytes(f.world.resolve("level.dat_old"))),"compacted level exact primary/backup receipt");
        }
        try(var cold=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            check(cold.metadata().time()==122&&Arrays.equals(finalRaw,Files.readAllBytes(f.world.resolve("level.dat"))),"compacted exact cold level");
        }
        System.out.println("actual named compaction while level pending, latest new exact record, same physical primary/backup receipt and cold");
    }
    private static void latestCold(Fixture f)throws Exception{
        byte[] wanted,prior;
        var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20);
        try{
            var o=bind(save);var clock=o.clock;prior=Files.readAllBytes(f.world.resolve("level.dat"));
            var attempts=new AtomicInteger();clock.observeLevelRetry(path->{if(path.getFileName().toString().equals("level.dat_old")){attempts.incrementAndGet();throw new IOException("Resource temporarily unavailable");}});
            clock.checkpoint(120,o.clocks,10_000,Difficulty.HARD);
            clock.checkpoint(122,o.clocks,10_002,Difficulty.EASY);wanted=latest(f);
            check(attempts.get()==1&&clock.hasPendingLevel()&&level(wanted).time()==122&&Arrays.equals(prior,Files.readAllBytes(f.world.resolve("level.dat"))),"newest pending physical boundary");
        }finally{try{save.close();throw new AssertionError("pending level journal retired");}catch(IOException expected){}}
        try(var cold=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            check(cold.metadata().time()==122&&Arrays.equals(wanted,Files.readAllBytes(f.world.resolve("level.dat"))),"cold latest before any retry");
        }
        System.out.println("retained named journal restores latest actual level snapshot before any physical retry");
    }
    private static void refused(Fixture f,boolean moved)throws Exception{
        var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20);var attempted=new AtomicInteger();
        try{
            var o=bind(save);var clock=o.clock;byte[] prior=Files.readAllBytes(f.world.resolve("level.dat"));
            clock.observeLevelRetry(path->{
                if(path.getFileName().toString().equals(moved?"level.dat":"level.dat_old")){
                    attempted.incrementAndGet();throw new IOException("Resource temporarily unavailable");
                }
            });
            if(moved){
                try{clock.checkpoint(120,o.clocks,10_000,Difficulty.HARD);throw new AssertionError("moved-primary transient accepted as pending");}
                catch(SavedWorldStart.SaveWriteUncertain expected){}
                check(!clock.hasPendingLevel()&&level(Files.readAllBytes(f.world.resolve("level.dat"))).time()==120&&
                        Arrays.equals(prior,Files.readAllBytes(f.world.resolve("level.dat_old"))),"moved primary reissued or backup changed");
            }else{
                clock.checkpoint(120,o.clocks,10_000,Difficulty.HARD);
                var foreign=Files.createTempFile(f.world,"foreign-level-",".dat");Files.write(foreign,prior);Files.move(foreign,f.world.resolve("level.dat"),StandardCopyOption.REPLACE_EXISTING);
                try{clock.retryPendingLevel(deadline(clock),false);throw new AssertionError("same bytes foreign primary identity accepted");}
                catch(SavedWorldStart.SaveWriteUncertain expected){}
            }
            check(attempted.get()==1,"unsafe primary retried");
            try{independent(save,f,1);throw new AssertionError("existing sticky fence bypass");}catch(IOException expected){}
        }finally{try{save.close();throw new AssertionError("uncertain level lease closed healthy");}catch(IOException expected){}}
        System.out.println(moved?"completed primary remains fenced, never reissued and old backup preserved":"same-byte foreign primary inode refused before actual level retry");
    }
    private static RescueJournalFrames.Read physical(Path p)throws IOException{
        var read=RescueJournalFrames.read(Files.readAllBytes(p));
        check(read.header()!=null&&read.problem()==null&&read.torn()==0,"actual journal framing");
        return read;
    }
    private static void latestRows(Map<String,RescueJournalFrames.Record> rows,RescueJournalFrames.Read read){
        for(var batch:read.batches())for(var row:batch.records())rows.put(row.key(),row);
    }
    private static void sameRows(Map<String,RescueJournalFrames.Record> a,Map<String,RescueJournalFrames.Record> b){
        check(new ArrayList<>(a.keySet()).equals(new ArrayList<>(b.keySet())),"retained actual latest key order changed");
        for(var key:a.keySet()){
            var x=a.get(key);var y=b.get(key);
            check(x.tick()==y.tick()&&x.kind()==y.kind()&&Arrays.equals(x.payload(),y.payload()),"retained actual latest record differs "+key);
        }
    }
    /** A historical frame can have a valid CRC and exact size while being
     * different from the originally committed source. Never retire it on
     * the strength of the remaining latest record alone. */
    private static void changeHistory(Path path)throws IOException{
        var read=physical(path);var batch=read.batches().getFirst();var rows=new ArrayList<>(batch.records());
        var row=rows.getFirst();var payload=row.payload();payload[0]^=1;
        rows.set(0,new RescueJournalFrames.Record(row.kind(),row.tick(),row.key(),payload));
        byte[] frame=RescueJournalFrames.frame(new RescueJournalFrames.Batch(batch.sequence(),batch.tick(),rows));
        long pos=RescueJournalWriter.start(read.header()).length;
        try(var file=java.nio.channels.FileChannel.open(path,StandardOpenOption.WRITE)){
            var buf=java.nio.ByteBuffer.wrap(frame);
            while(buf.hasRemaining()){
                int n=file.write(buf,pos);if(n<=0)throw new IOException("test historical frame write stalled");pos+=n;
            }
            file.force(true);
        }
        physical(path);
    }
    private static void heldBase(Fixture f,String ending)throws Exception{
        var first=f.logs.resolve("journal-1.bin");var unnamed=f.logs.resolve("journal-3.bin");var named=f.logs.resolve("journal-5.bin");
        var attempts=new AtomicInteger();byte[] latest,prior;
        var expected=new LinkedHashMap<String,RescueJournalFrames.Record>();
        var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",24L<<20);
        try{
            var o=bind(save);var clock=o.clock;
            var storage=save.stockCommandStorage(f.world);
            // Real bounded ordinary command images, not journal padding.
            // A small latest alpha overwrites its older large history.
            for(int i=0;i<16&&Files.size(first)<=(8L<<20);i++){
                var bytes=new byte[900_000];new Random(i).nextBytes(bytes);save.rescueTick(30+i);
                storage.write("alpha","state",new CompoundTag(Map.of("payload",new ByteArrayTag(bytes))));
            }
            check(Files.size(first)>(8L<<20),"actual large held journal threshold absent");
            prior=Files.readAllBytes(f.world.resolve("level.dat"));
            clock.observeLevelRetry(path->{if(path.getFileName().toString().equals("level.dat_old")){
                int n=attempts.incrementAndGet();
                if(n==1||n==3&&ending.equals("accepted"))throw new IOException("Resource temporarily unavailable");
            }});
            save.rescueTick(100);clock.checkpoint(120,o.clocks,10_000,Difficulty.HARD);
            check(clock.hasPendingLevel()&&attempts.get()==1&&!save.checkpointDrainedRescue(),"large unnamed level refusal not retained");
            var old=physical(first);check(!old.header().levelHash().isEmpty()&&physical(unnamed).header().levelHash().isEmpty()&&
                    !Files.exists(named),"large base must retain exact prior and unnamed active");
            byte[] preserved=Files.readAllBytes(first);
            save.rescueTick(101);storage.write("alpha","state",new CompoundTag(Map.of("later",new IntTag(7))));
            save.rescueTick(102);clock.checkpoint(122,o.clocks,10_002,Difficulty.EASY);
            save.rescueTick(103);independent(save,f,13);
            check(Arrays.equals(preserved,Files.readAllBytes(first))&&Arrays.equals(prior,Files.readAllBytes(f.world.resolve("level.dat")))&&
                    attempts.get()==1&&!Files.exists(named),"newest actual pending capture crossed held physical base early");
            var later=physical(unnamed);check(later.header().levelHash().isEmpty()&&later.batches().size()==3,"unnamed active did not accept new actual level and independent files");
            latestRows(expected,old);latestRows(expected,later);latest=expected.get("level.dat").payload();
            check(level(latest).time()==122&&expected.get("data/alpha/command_storage.dat").tick()==101L,"exact newest held local records");
            if(ending.startsWith("tamper")){
                var target=ending.equals("tamper-old")?first:unnamed;
                long size=Files.size(target);changeHistory(target);check(Files.size(target)==size,"changed held source size");
                try{clock.retryPendingLevel(deadline(clock),false);throw new AssertionError("changed held committed chain accepted");}
                catch(SavedWorldStart.SaveWriteUncertain refused){check(refused.getCause().getMessage().contains("committed"),"actual source SHA refusal: "+refused.getCause());}
                check(attempts.get()==1&&Files.exists(first)&&Files.exists(unnamed)&&!Files.exists(named)&&
                        Arrays.equals(prior,Files.readAllBytes(f.world.resolve("level.dat"))),"changed held source caused physical publication or retirement");
                System.out.println("actual held "+ending+" valid-frame same-size history SHA drift refused before any retry");
                return;
            }
            if(ending.equals("accepted")){
                clock.retryPendingLevel(deadline(clock),false);
                check(!clock.hasPendingLevel()&&attempts.get()==2&&!Files.exists(first)&&!Files.exists(unnamed)&&Files.isRegularFile(named),
                        "exact held level acceptance failed to name/retire ordered union");
                var union=physical(named);
                check(union.header().levelHash().equals(SavedWorldWritePlan.digest(latest))&&Arrays.equals(latest,Files.readAllBytes(f.world.resolve("level.dat")))&&
                        Arrays.equals(prior,Files.readAllBytes(f.world.resolve("level.dat_old"))),"named newest physical source/backup differ");
                var actual=new LinkedHashMap<String,RescueJournalFrames.Record>();latestRows(actual,union);sameRows(expected,actual);
                byte[] accepted=latest;
                // A real later named receipt must retain a committed chain
                // after the streamed two-source successor.
                save.rescueTick(104);clock.checkpoint(124,o.clocks,10_004,Difficulty.HARD);
                check(clock.hasPendingLevel()&&attempts.get()==3&&Files.exists(named)&&Arrays.equals(accepted,Files.readAllBytes(f.world.resolve("level.dat"))),
                        "named successor lost exact committed pending-level proof");
                save.rescueTick(105);clock.checkpoint(125,o.clocks,10_005,Difficulty.NORMAL);
                latestRows(expected,physical(named));latest=expected.get("level.dat").payload();
                check(level(latest).time()==125&&attempts.get()==3,"named successor newest receipt");
                clock.retryPendingLevel(deadline(clock),false);
                check(!clock.hasPendingLevel()&&attempts.get()==4&&Arrays.equals(latest,Files.readAllBytes(f.world.resolve("level.dat")))&&
                        Arrays.equals(accepted,Files.readAllBytes(f.world.resolve("level.dat_old"))),"named successor later exact pair");
            }
        }finally{
            if(ending.equals("accepted"))save.close();
            else try{save.close();throw new AssertionError("held pending/uncertain journal retired");}catch(IOException expectedFailure){}
        }
        try(var cold=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",24L<<20)){
            check(cold.metadata().time()==(ending.equals("accepted")?125:122)&&Arrays.equals(latest,Files.readAllBytes(f.world.resolve("level.dat"))),"held exact newest cold level");
            for(var row:expected.values())check(Arrays.equals(row.payload(),Files.readAllBytes(f.world.resolve(row.key()))),"held exact cold file "+row.key());
        }
        System.out.println("actual >8 MiB pending level "+ending+": exact prior and unnamed latest level/independent files; "+(ending.equals("accepted")?"named ordered union and exact physical pair/cold":"retained before any successful retry and exact cold"));
    }
    private static void actualOnline(Fixture f,Path assets)throws Exception{
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var factory=LocatorStockWorldFixture.factory(assets,registry,new LiveBlockPublications(),new TickRate());
        try(var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20);var lane=Executors.newSingleThreadExecutor()){
            try(var owner=factory.open(save,lane)){
                owner.bindFunctionRunner(ignored->{});owner.stockGameRules().set("random_tick_speed",0);owner.stockGameRules().set("spawn_mobs",0);
                owner.handedMillis(1000);owner.checkpointLocalWorld();
                var field=SavedWorldStart.class.getDeclaredField("stockClockSave");field.setAccessible(true);
                var clock=(SavedWorldStart.StockClockSave)field.get(save);byte[] prior=Files.readAllBytes(f.world.resolve("level.dat"));
                var attempts=new AtomicInteger();
                clock.observeLevelRetry(path->{if(path.getFileName().toString().equals("level.dat_old")&&attempts.incrementAndGet()==1)
                    throw new IOException("Resource temporarily unavailable");});
                owner.changeDifficulty(Difficulty.HARD);owner.bringAutosaveForward(1);check(owner.completedTick(6000),"actual level-only autosave");
                lane.submit(()->{}).get(10,TimeUnit.SECONDS);
                check(clock.hasPendingLevel()&&attempts.get()==1&&!save.checkpointDrainedRescue(),"production level pending receipt absent");
                check(Arrays.equals(prior,Files.readAllBytes(f.world.resolve("level.dat"))),"production primary moved too early");
                independent(save,f,11);
                owner.changeDifficulty(Difficulty.EASY);owner.bringAutosaveForward(1);check(owner.completedTick(6000),"actual newer level-only autosave");
                lane.submit(()->{}).get(10,TimeUnit.SECONDS);
                check(attempts.get()==1&&level(latest(f)).difficulty().name().equals("easy"),"production newest not journaled during backoff");
                Thread.sleep(1120);owner.completedTick(6000);lane.submit(()->{}).get(10,TimeUnit.SECONDS);owner.completedTick(6000);
                check(!clock.hasPendingLevel()&&attempts.get()==2&&Arrays.equals(latest(f),Files.readAllBytes(f.world.resolve("level.dat")))&&Arrays.equals(prior,Files.readAllBytes(f.world.resolve("level.dat_old"))),"production actual later metadata-lane retry");
            }
        }
        try(var cold=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){check(cold.metadata().difficulty().name().equals("easy"),"production cold latest metadata");}
        System.out.println("actual OnlineWorldFactory level-only autosave, newest named journal during prior pending backoff, independent command save, later actual metadata lane exact pair and cold");
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-level-pending");
        try{
            cadence(fixture(root.resolve("cadence"),null));compacted(fixture(root.resolve("compacted"),null));latestCold(fixture(root.resolve("latest-cold"),null));
            refused(fixture(root.resolve("foreign"),null),false);refused(fixture(root.resolve("moved"),null),true);
            heldBase(fixture(root.resolve("held-accepted"),null),"accepted");heldBase(fixture(root.resolve("held-cold"),null),"cold");
            heldBase(fixture(root.resolve("held-old"),null),"tamper-old");heldBase(fixture(root.resolve("held-active"),null),"tamper-active");
            String assets=System.getenv("CALCITE_TEST_PLAY_ASSETS");
            if(assets!=null)actualOnline(fixture(root.resolve("actual"),Path.of(assets)),Path.of(assets));
            else calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
