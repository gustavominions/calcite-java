package calcite;

import calcite.pack.ServerFunctions;
import calcite.runtime.*;
import calcite.wire.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Actual ordinary stock world factory, held physical metadata lane and
 * exact existing function dispatcher fault; no new public fault operation. */
public final class LocalPreparedFunctionFaultDrainTest {
    private static final SavedScheduledFunctions.Callback ACCEPTED=new SavedScheduledFunctions.Callback(SavedScheduledFunctions.Kind.FUNCTION,"fixture:accepted"),
            FAULT=new SavedScheduledFunctions.Callback(SavedScheduledFunctions.Kind.FUNCTION,"fixture:culprit");
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static void put(Path base,String name,String body)throws IOException{
        var file=base.resolve(name);Files.createDirectories(file.getParent());Files.writeString(file,body);
    }
    private static void refused(Checked action)throws Exception{
        try{action.run();throw new AssertionError("fault receipt accepted");}catch(IOException expected){}
    }
    @FunctionalInterface interface Checked {void run()throws Exception;}
    private static StockFunctionCommands.FunctionSite fault(PreparedCohortService.TicketedWorld world)throws IOException{
        var commands=new StockFunctionCommands();
        try{
            commands.scheduled(FAULT,world.functions().orElseThrow(),(line,permission)->{
                var events=world.scheduledFunctions().orElseThrow();
                check(events.remove("accepted")==1,"missing earlier accepted event");
                events.schedule("fault-only",9001,FAULT);
                throw new IllegalStateException("fixture exact terminal function fault");
            });
            throw new AssertionError("fixture function did not fault");
        }catch(IllegalStateException failure){return world.functionRecovery(failure).orElseThrow();}
    }
    private static void setup(Path root,Path assets)throws IOException{
        StockWorldInitializer.createFlat(root,assets,1234);
        var pack=root.resolve("datapacks/fixture");
        put(pack,"pack.mcmeta","{\"pack\":{\"description\":\"local fault fixture\",\"min_format\":[129,0],\"max_format\":[129,0]}}");
        put(pack,"data/fixture/function/culprit.mcfunction","say failure\n");
        put(pack,"data/fixture/function/accepted.mcfunction","say kept\n");
    }
    private static Set<String> cold(Path root,long time)throws Exception{
        try(var owner=SavedWorldStart.open(root)){
            check(owner.metadata().time()==time,"cold accepted time "+owner.metadata().time()+" != "+time);
            return owner.prepareStockFunctionSchedule().events().ids();
        }
    }
    private static void exercise(Path root,Path assets,boolean stale,boolean interrupt)throws Exception{
        setup(root,assets);
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(d,e)->{},()->true,true);
        factory.recoverFunctionFaults(true);
        var release=new CountDownLatch(1);
        byte[] beforeLevel=Files.readAllBytes(root.resolve("level.dat"));
        Path backup=root.resolve("level.dat_old"),hold=root.resolve("calcite-java-function-holds.tsv");
        byte[] beforeBackup=Files.exists(backup)?Files.readAllBytes(backup):null;
        Path schedule=root.resolve("data/minecraft/scheduled_events.dat");
        byte[] acceptedSchedule;
        try(var owner=SavedWorldStart.openForStockStartup(root,null,"fixture",0);
            var lane=Executors.newSingleThreadExecutor()){
            owner.enableTicketedBootstrap();owner.registry(registry);
            var world=factory.open(owner,lane);
            boolean frozen=false;
            try{
                world.bindFunctionRunner(callback->{});
                check(owner.canDrainHandedFunctionFault(),"actual no-rescue function-only source gate");
                for(int i=0;i<7;i++)world.tick();
                check(world.gameTime()==7,"native accepted clock");
                world.scheduledFunctions().orElseThrow().schedule("accepted",9000,ACCEPTED);
                var entered=new CountDownLatch(1);
                lane.execute(()->{entered.countDown();try{release.await();}catch(InterruptedException stop){Thread.currentThread().interrupt();}});
                check(entered.await(5,TimeUnit.SECONDS),"physical metadata lane not held");
                world.bringAutosaveForward(1);
                check(world.completedTick(6000),"actual accepted metadata checkpoint");
                acceptedSchedule=Files.readAllBytes(schedule);
                check(Arrays.equals(beforeLevel,Files.readAllBytes(root.resolve("level.dat"))),"metadata write retired before cut");
                world.tick();check(world.gameTime()==8,"live mutation after accepted time");
                // The exact fault cut may not wait on an I/O monitor
                // already owned by a slow accepted writer. Keep the real
                // metadata lane held, and independently hold that monitor.
                var monitorEntered=new CountDownLatch(1);var monitorRelease=new CountDownLatch(1);
                var monitorDone=new CountDownLatch(1);
                var monitor=Thread.ofPlatform().start(()->{
                    synchronized(owner){
                        monitorEntered.countDown();
                        try{monitorRelease.await(5,TimeUnit.SECONDS);}
                        catch(InterruptedException stop){Thread.currentThread().interrupt();}
                        finally{monitorDone.countDown();}
                    }
                });
                StockFunctionCommands.FunctionSite site;
                try{
                    check(monitorEntered.await(5,TimeUnit.SECONDS),"I/O monitor not held");
                    site=fault(world);
                    check(site.id().equals("fixture:culprit")&&world.scheduledFunctions().orElseThrow().ids().equals(Set.of("fault-only")),"exact live function mutation");
                    world.beginRecoveredFunction();frozen=true;
                    check(monitorDone.getCount()==1,"fault cut waited on saved-world I/O monitor");
                }finally{monitorRelease.countDown();monitor.join();}
                refused(()->SavedWorldStart.open(root).close());
                if(stale)Files.write(backup,new byte[]{77,19,3});
                if(interrupt){
                    var checked=new CountDownLatch(1);
                    Thread.ofPlatform().start(()->{
                        try{
                            Thread.sleep(100);
                            check(Arrays.equals(beforeLevel,Files.readAllBytes(root.resolve("level.dat"))),"held cut published before release");
                            try(var wrong=SavedWorldStart.open(root)){throw new AssertionError("lease escaped accepted metadata worker");}
                            catch(IOException expected){}
                            checked.countDown();
                        }catch(Exception failure){throw new RuntimeException(failure);}
                        finally{release.countDown();}
                    });
                    Thread.currentThread().interrupt();
                    world.closeRecoveredFunction();
                    check(Thread.interrupted()&&checked.getCount()==0,"interrupted keeper abandoned accepted worker");
                }else{
                    release.countDown();
                    if(stale)refused(world::closeRecoveredFunction);else world.closeRecoveredFunction();
                }
                check(Arrays.equals(acceptedSchedule,Files.readAllBytes(schedule)),"fault-mutated schedule was recaptured");
                if(stale){
                    refused(()->world.persistFunctionRecovery(site));
                    check(!Files.exists(hold)&&Arrays.equals(beforeLevel,Files.readAllBytes(root.resolve("level.dat")))
                            &&Arrays.equals(new byte[]{77,19,3},Files.readAllBytes(backup)),"sticky failed writer changed prior durable source");
                }else{
                    world.persistFunctionRecovery(site);
                    check(Files.exists(hold)&&Files.readString(hold).startsWith("fixture:culprit\t"),"exact drained function hold");
                    check(Arrays.equals(beforeLevel,Files.readAllBytes(backup)),"accepted metadata former primary differs");
                }
            }finally{
                release.countDown();
                if(!frozen)world.close();
            }
        }
        if(stale){if(beforeBackup==null)Files.delete(backup);else Files.write(backup,beforeBackup);}
        var names=cold(root,stale?0:7);
        check(names.equals(Set.of("accepted"))&&Arrays.equals(acceptedSchedule,Files.readAllBytes(schedule)),"cold accepted schedule differs");
        if(!stale)try(var owner=SavedWorldStart.openForStockStartup(root,null,"fixture",0)){
            var later=owner.prepareFunctionHolds(ServerFunctions.load(owner.dataPacks()),null,false);
            check(later.resolve("fixture:culprit").orElseThrow().stream().allMatch(later::held),"cold exact fault hold not retained");
            check(later.resolve("fixture:accepted").orElseThrow().stream().noneMatch(later::held),"unrelated function held");
        }
    }
    public static void main(String... args)throws Exception{
        var assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        var tmp=Files.createTempDirectory("stock-handed-function-fault");
        try{
            exercise(tmp.resolve("ordinary"),assets,false,false);
            exercise(tmp.resolve("interrupted"),assets,false,true);
            exercise(tmp.resolve("stale"),assets,true,false);
            try(var in=new BufferedReader(new InputStreamReader(Objects.requireNonNull(LocalPreparedFunctionFaultDrainTest.class
                    .getResourceAsStream("/calcite/world/prepared-function-fault-native.tsv"))))){
                check(in.lines().toList().equals(List.of("7 accepted","0 fault-only")),"native accepted-state reference");
            }
            System.out.println("actual no-rescue function fault: held native accepted time7 + scheduled event, fault-mutated time8/event discarded; interrupt waits, stale writer sticky, two exact cold holds");
        }finally{try(var files=Files.walk(tmp)){for(var at:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(at);}}
    }
}
