package calcite.world;

import calcite.LocatorStockWorldFixture;
import calcite.runtime.LiveBlockPublications;
import calcite.runtime.TickRate;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayJoinPackets.Difficulty;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.zip.CRC32C;

/** The one real ordinary canonical RNG pending file; independent actual
 * savers continue, exact journal retained, bounded native retry cadence. */
public final class StockRandomSequencePendingRetryTest {
    private static final String KEY="data/minecraft/random_sequences.dat",NAME="minecraft:quest";
    private record Fixture(Path world,Path logs,Path target,byte[] prior){}
    private static Fixture fixture(Path folder,Path assets)throws Exception{
        var world=folder.resolve("world");var logs=Files.createDirectories(folder.resolve("rescue"));
        if(assets==null)SavedWorldStartTest.setUp(Files.createDirectory(world));else StockWorldInitializer.createFlat(world,assets,42);
        try(var owner=SavedWorldStart.open(world)){var saver=owner.prepareStockRandomSequences();saver.values().draw(NAME,1000);saver.checkpoint();}
        var target=world.resolve(KEY);return new Fixture(world,logs,target,Files.readAllBytes(target));
    }
    private static List<Path> logs(Fixture f)throws IOException{
        try(var p=Files.list(f.logs)){return p.filter(k->k.getFileName().toString().matches("journal-[0-9]+\\.bin")).sorted(Comparator.comparingLong(k->Long.parseLong(k.getFileName().toString().replace("journal-","").replace(".bin","")))).toList();}
    }
    private static List<byte[]> records(Fixture f)throws IOException{
        var out=new ArrayList<byte[]>();for(Path p:logs(f)){
            var read=RescueJournalFrames.read(Files.readAllBytes(p));check(read.problem()==null&&read.torn()==0,"pending actual source journal framing changed");
            for(var row:read.batches())for(var record:row.records())if(record.key().equals(KEY))out.add(record.payload());
        }return out;
    }
    private static void latest(Fixture f,byte[] raw)throws IOException{check(Arrays.equals(records(f).getLast(),raw),"latest pending actual journal bytes differ");}
    private static void independent(SavedWorldStart owner,Fixture f,int n)throws IOException{
        var value=new CompoundTag(Map.of("v",new IntTag(n)));var commands=owner.stockCommandStorage(f.world);commands.write("minecraft","peer",value);
        check(commands.read("minecraft","peer").equals(value),"independent actual save did not proceed while RNG pending");
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-rng-pending-native-retry");
        try{
            cadence(fixture(root.resolve("move"),null),false);cadence(fixture(root.resolve("sync"),null),true);
            compacted(fixture(root.resolve("compacted"),null));
            heldMetadata(fixture(root.resolve("held-metadata"),null));
            for(var mode:List.of("journal-edited","target-edited","refresh-target","forced-close"))refused(fixture(root.resolve(mode),null),mode);
            String assets=System.getenv("CALCITE_TEST_PLAY_ASSETS");
            if(assets!=null){actualTick(fixture(root.resolve("actual-tick"),Path.of(assets)),Path.of(assets),false);actualTick(fixture(root.resolve("actual-close"),Path.of(assets)),Path.of(assets),true);}
            else calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");
            System.out.println("StockRandomSequencePendingRetryTest: exact 1/2/4/8/16/30/30 cadence, unchanged and fresh-newer raw journal, actual independent writes/compaction/held metadata union, actual online tick/early-close where assets available, exact cold and four refusal controls");
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    private static void cadence(Fixture f,boolean moved)throws Exception{
        var attempts=new AtomicInteger();var intended=new AtomicReference<byte[]>();var succeed=new AtomicBoolean();CompoundTag latestState;
        long start=10_000L;
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            var stale=owner.prepareStockRandomSequences();stale.values().draw(NAME,1000);
            var saver=owner.prepareStockRandomSequences();check(saver.enableOrdinaryPeriodicRetry(),"ordinary pending lane not bound");var data=saver.values();data.draw(NAME,1000);
            saver.observeReissue(new WorldTimeFiles.RandomSequenceReissueWitness(){
                public void beforeMove(int attempt,Path temporary,Path target,byte[] raw)throws IOException{
                    intended.set(raw);latest(f,raw);check(data.dirty(),"pending RNG acknowledged too early");
                    if(!moved){attempts.incrementAndGet();if(!succeed.get())throw new IOException("Resource temporarily unavailable");}
                }
                public void beforeDirectorySync(int attempt,Path temporary,Path target,byte[] raw)throws IOException{
                    if(moved){attempts.incrementAndGet();check(Files.notExists(temporary)&&Arrays.equals(raw,Files.readAllBytes(target)),"pending exact moved inode not present");if(!succeed.get())throw new IOException("Resource temporarily unavailable");}
                }
            });
            saver.checkpointPeriodic(start);check(attempts.get()==2&&data.dirty()&&records(f).size()==1,"initial two exact failures did not become one pending receipt");
            check(Arrays.equals(moved?intended.get():f.prior,Files.readAllBytes(f.target)),"pending physical before-image differs");
            check(!owner.checkpointDrainedRescue(),"pending visible or old file allowed early journal retirement");
            independent(owner,f,1);
            try{stale.checkpoint();throw new AssertionError("stale duplicate RNG saver published against pending owner");}catch(IOException expected){}
            check(records(f).size()==1,"stale duplicate RNG saver changed journal");
            byte[] original=intended.get();long deadline=start;long[] delays={1,2,4,8,16,30,30};
            for(int i=0;i<delays.length;i++){
                deadline+=delays[i]*1_000_000_000L;
                saver.retryDue(deadline-1);saver.checkpointPeriodic(deadline-1);check(attempts.get()==2+i,"pending native backoff retried early");
                // An actual checkpoint during backoff must hand the
                // newest state durably to the journal before trying the disk.
                if(i==1){
                    data.draw(NAME,1000);saver.checkpointPeriodic(deadline-1);
                    check(attempts.get()==2+i&&records(f).size()==2,"new actual RNG save did not journal during backoff");
                }
                if(i==delays.length-1){
                    data.draw(NAME,1000); // unhanded live successor
                    succeed.set(true);
                }
                saver.retryDue(deadline);
                check(attempts.get()==3+i,"pending retry did not fire once at exact native deadline "+i);
                check(records(f).size()==(i==0?1:2),"duplicate or missing fresh newer pending RNG frame");
                if(i==0)check(Arrays.equals(original,intended.get()),"unchanged retry re-encoded different bytes");
                if(i==1)check(!Arrays.equals(original,intended.get()),"newer draw did not get fresh journal raw");
                if(!succeed.get())check(data.dirty()&&!owner.checkpointDrainedRescue(),"failed pending retry published success/pruned source");
                independent(owner,f,2+i);
            }
            check(data.dirty()&&records(f).size()==2&&Arrays.equals(intended.get(),Files.readAllBytes(f.target)),"younger unhanded RNG was acknowledged by retry");
            saver.checkpointPeriodic(deadline+1);latestState=data.packed();
            check(!data.dirty()&&records(f).size()==3&&Arrays.equals(intended.get(),Files.readAllBytes(f.target)),"next actual newest RNG save differs");
        }
        Files.delete(f.target);try(var cold=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            var saver=cold.prepareStockRandomSequences();check(saver.values().packed().equals(latestState)&&!saver.values().dirty(),"cold newest exact RNG state differs");
        }
    }
    private static void compacted(Fixture f)throws Exception{
        var attempts=new AtomicInteger();var exact=new AtomicReference<byte[]>();
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",1200L)){
            var saver=owner.prepareStockRandomSequences();check(saver.enableOrdinaryPeriodicRetry(),"no compaction pending owner");saver.values().draw(NAME,1000);
            saver.observeReissue((attempt,temp,target,raw)->{latest(f,raw);exact.set(raw);if(attempts.incrementAndGet()<=2)throw new IOException("Resource temporarily unavailable");});
            saver.checkpointPeriodic(0);for(int i=0;i<14;i++)independent(owner,f,i+1);
            check(!logs(f).getFirst().getFileName().toString().equals("journal-1.bin"),"actual ordinary compaction not exercised");latest(f,exact.get());check(!owner.checkpointDrainedRescue(),"compacted pending journal pruned");
            saver.retryDue(1_000_000_000L);check(attempts.get()==3&&!saver.values().dirty()&&Arrays.equals(exact.get(),Files.readAllBytes(f.target)),"compacted exact pending receipt failed");
        }
    }
    private static void heldMetadata(Fixture f)throws Exception{
        var attempts=new AtomicInteger();var exact=new AtomicReference<byte[]>();CompoundTag expected;
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",24L<<20)){
            var saver=owner.prepareStockRandomSequences();check(saver.enableOrdinaryPeriodicRetry(),"no held metadata pending owner");var data=saver.values();data.draw(NAME,1000);
            saver.observeReissue((attempt,temp,target,raw)->{latest(f,raw);exact.set(raw);if(attempts.incrementAndGet()<=2)throw new IOException("Resource temporarily unavailable");});
            saver.checkpointPeriodic(0);var saved=exact.get();
            var storage=owner.stockCommandStorage(f.world);var log=f.logs.resolve("journal-1.bin");
            for(int i=0;i<16&&Files.size(log)<=(8L<<20);i++){
                byte[] noise=new byte[900_000];new Random(i).nextBytes(noise);
                storage.write("alpha","state",new CompoundTag(Map.of("payload",new ByteArrayTag(noise))));
            }
            check(Files.size(log)>(8L<<20),"actual large base threshold absent");
            var clock=owner.prepareStockClockSave();var start=clock.start();
            try(var held=clock.stageCheckpoint(start.metadata().time()+1,start.clocks().tick(true,true),50_000,Difficulty.HARD,null,null)){
                check(logs(f).size()==2&&RescueJournalFrames.read(Files.readAllBytes(logs(f).getLast())).header().levelHash().isEmpty(),"actual unnamed held base absent");
                saver.retryDue(1_000_000_000L);check(attempts.get()==2&&data.dirty(),"pending retry read across unnamed held base");
                data.draw(NAME,1000);
                saver.checkpointPeriodic(1_000_000_000L); // actual newest cut, held until the base is named
                independent(owner,f,5);check(!owner.checkpointDrainedRescue(),"held pending world pruned");
                held.publish();
            }
            check(logs(f).size()==1&&logs(f).getFirst().getFileName().toString().equals("journal-5.bin"),"named union not published");latest(f,saved);
            saver.retryDue(1_000_000_000L);expected=data.packed();
            check(attempts.get()==3&&!data.dirty()&&!Arrays.equals(saved,exact.get())&&Arrays.equals(exact.get(),Files.readAllBytes(f.target)),"held base resume did not journal newest actual draw");
        }
        Files.delete(f.target);try(var cold=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",24L<<20)){
            check(cold.prepareStockRandomSequences().values().packed().equals(expected),"held base union cold RNG state differs");
        }
        System.out.println("actual >8MiB held metadata-base union retained exact pending RNG and resumed newest handed draw");
    }

    private static void refused(Fixture f,String mode)throws Exception{
        var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20);var attempts=new AtomicInteger();var exact=new AtomicReference<byte[]>();CompoundTag expected;
        try{
            var saver=owner.prepareStockRandomSequences();check(saver.enableOrdinaryPeriodicRetry(),"no pending lane");var data=saver.values();data.draw(NAME,1000);expected=data.packed();
            saver.observeReissue((attempt,temp,target,raw)->{attempts.incrementAndGet();exact.set(raw);throw new IOException("Resource temporarily unavailable");});
            saver.checkpointPeriodic(0);check(attempts.get()==2&&data.dirty(),"safe initial pending not retained");
            if(mode.equals("journal-edited")){
                Path active=logs(f).getLast();byte[] raw=Files.readAllBytes(active);var read=RescueJournalFrames.read(raw);int start=RescueJournalWriter.start(read.header()).length;
                var b=ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);int size=b.getInt(start);raw[start+8+size-1]^=1;var crc=new CRC32C();crc.update(raw,start+8,size);b.putInt(start+4,(int)crc.getValue());
                Files.write(active,raw,StandardOpenOption.TRUNCATE_EXISTING);
            }else if(mode.equals("target-edited")){
                var raw=f.prior.clone();raw[raw.length-1]^=1;Files.write(f.target,raw,StandardOpenOption.TRUNCATE_EXISTING);
            }else if(mode.equals("refresh-target")){
                Path foreign=Files.createTempFile(f.target.getParent(),"foreign-",".dat");
                Files.write(foreign,f.prior);Files.move(foreign,f.target,StandardCopyOption.REPLACE_EXISTING);
                data.draw(NAME,1000);expected=data.packed();
            }
            try{
                if(mode.equals("forced-close"))saver.checkpoint();
                else if(mode.equals("refresh-target"))saver.checkpointPeriodic(500_000_000L);
                else saver.retryDue(1_000_000_000L);
                throw new AssertionError("uncertain/failed forced pending save accepted");
            }catch(IOException refused){}
            check(attempts.get()==(mode.equals("forced-close")?3:2)&&data.dirty()&&data.packed().equals(expected),"pending invalid proof attempted or early state receipt");
            if(mode.equals("refresh-target"))check(records(f).size()==1&&Arrays.equals(f.prior,Files.readAllBytes(f.target)),"foreign inode refresh changed target/journal");
            if(mode.equals("forced-close"))check(!owner.checkpointDrainedRescue(),"still pending explicit save allowed checkpoint");
            else try{independent(owner,f,77);throw new AssertionError("invalid pending proof did not fence owner");}catch(IOException fenced){}
        }finally{try{owner.close();throw new AssertionError("unresolved pending owner closed healthy");}catch(IOException refused){}}
        if(mode.equals("forced-close"))try(var cold=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            check(cold.prepareStockRandomSequences().values().packed().equals(expected)&&Arrays.equals(exact.get(),Files.readAllBytes(f.target)),"forced close retained journal did not cold restore pending newest");
        }
    }
    private static void actualTick(Fixture f,Path assets,boolean closeImmediately)throws Exception{
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));var factory=LocatorStockWorldFixture.factory(assets,registry,new LiveBlockPublications(),new TickRate());
        var attempts=new AtomicInteger();var exact=new AtomicReference<byte[]>();CompoundTag expected;
        try(var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20);var lane=Executors.newSingleThreadExecutor()){
            var owner=factory.open(save,lane);owner.bindFunctionRunner(ignored->{});owner.stockGameRules().set("random_tick_speed",0);
            var field=SavedWorldStart.class.getDeclaredField("ordinaryRandomSequenceOwner");field.setAccessible(true);var saver=(SavedWorldStart.StockRandomSequenceSave)field.get(save);check(saver!=null,"production ordinary periodic RNG lane not bound");
            var data=owner.randomSequences().orElseThrow();check(data==saver.values(),"production RNG not actual deferred owner");data.draw(NAME,1000);expected=data.packed();
            saver.observeReissue((attempt,temp,target,raw)->{latest(f,raw);exact.set(raw);if(attempts.incrementAndGet()<=2)throw new IOException("Resource temporarily unavailable");});
            try{
                owner.changeDifficulty(Difficulty.HARD);owner.bringAutosaveForward(1);check(owner.completedTick(6000),"actual periodic autosave not fired");
                check(attempts.get()==2&&data.dirty()&&!save.checkpointDrainedRescue(),"actual tick did not retain pending RNG");
                lane.submit(()->{}).get(10,TimeUnit.SECONDS);
                check(LevelDatFile.readCurrent(f.world).difficulty().name().equalsIgnoreCase("HARD"),"actual unrelated metadata saver did not proceed");
                independent(save,f,1);
                if(!closeImmediately){
                    Thread.sleep(1100);owner.completedTick(6000);check(attempts.get()==3&&!data.dirty(),"actual later tick did not issue pending save");
                }
            }finally{owner.close();}
            check(attempts.get()==3&&!data.dirty()&&Arrays.equals(exact.get(),Files.readAllBytes(f.target)),"actual close/tick exact pending owner receipt differs");
        }
        try(var cold=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            check(cold.prepareStockRandomSequences().values().packed().equals(expected),"actual online pending cold RNG state differs");
        }
        System.out.println("actual online "+(closeImmediately?"immediate close":"later tick")+" retry and independent metadata/command saves verified");
    }
    private static void check(boolean yes,String reason){if(!yes)throw new AssertionError(reason);}
}
