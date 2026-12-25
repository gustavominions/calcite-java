package calcite;

import calcite.runtime.PreparedCohortService;
import calcite.runtime.TickRate;
import calcite.runtime.TicketedStockLevel;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PreparedCohortListener;
import calcite.world.LevelDatFile;
import calcite.world.SavedWorldStart;
import calcite.world.SavedWorldStartTest;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

/** Actual child cohort and physical save, not a simulated Process or lease. */
public final class LocalServerHolderTest {
    public static void main(String[] args)throws Exception{
        if(args.length>0&&args[0].equals(LocalServerHolder.HELD)){
            int code=LocalServerHolder.runHeld(Arrays.copyOfRange(args,1,args.length),LocalServerHolderTest::child);
            if(code!=0)System.exit(code);
            return;
        }
        // The production command goes through a real new JVM and retains an invalid
        // play option exit status, rather than interpreting child failure as restart.
        eq(ServerMain.run(new String[]{LocalServerHolder.SUPERVISED,"--bad","value"}),2);
        final String registry=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(registry==null){calcite.test.StandaloneSkip.missing("registry snapshot for held world");return;}
        var scratch=Files.createTempDirectory("calcite-held-world-test");
        try{
            exercise(scratch,"restart",2,0);
            exercise(scratch,"normal",1,0);
            exercise(scratch,"failed",1,7);
            exercise(scratch,"crash",1,13);
            exercise(scratch,"cancel",1,0);
        }finally{
            try(var files=Files.walk(scratch)){for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}
        }
        System.out.println("local holder: actual child JVM restart only after save/exit, ordinary stop, refused restart on failure/crash, parent stop wins");
    }

    private static void exercise(Path scratch,String mode,int expectedStarts,int expectedCode)throws Exception{
        var world=Files.createDirectory(scratch.resolve(mode));
        SavedWorldStartTest.setUp(world);
        byte[] original=Files.readAllBytes(world.resolve("level.dat"));
        var trace=scratch.resolve(mode+".children");
        var entered=scratch.resolve(mode+".stopping");
        var holder=new LocalServerHolder(LocalServerHolderTest.class,new String[]{world.toString(),trace.toString(),entered.toString(),mode});
        int code;
        if(mode.equals("cancel")){
            try(var executor=Executors.newSingleThreadExecutor()){
                var future=executor.submit(holder::hold);
                try{
                    long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(30);
                    while(!Files.exists(entered)&&System.nanoTime()<deadline){
                        if(future.isDone())throw new AssertionError("holder left before stop cut: "+future.get());
                        Thread.sleep(10);
                    }
                    check(Files.exists(entered),"child did not reach stop cut");
                    try(var ignored=SavedWorldStart.open(world)){throw new AssertionError("lease released before parent stop");}
                    catch(IOException held){check(held.getMessage().contains("already held"),held.toString());}
                }finally{holder.stopAndWait();}
                code=future.get(40,TimeUnit.SECONDS);
            }
        }else code=holder.hold();
        eq(code,expectedCode);
        var children=Files.readAllLines(trace);
        eq(children.size(),expectedStarts);
        var pids=new HashSet<Long>();
        for(int i=0;i<children.size();i++){
            var split=children.get(i).split(",");
            long pid=Long.parseLong(split[0]);
            check(pids.add(pid),"a restart reused the same child");
            check(ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false)==false,"child still running after holder");
            eq(Long.parseLong(split[1]),12345L+i);
        }
        long savedTime=12345L+(mode.equals("crash")?0:expectedStarts);
        eq(LevelDatFile.readCurrent(world).time(),savedTime);
        if(mode.equals("crash"))
            check(Arrays.equals(original,Files.readAllBytes(world.resolve("level.dat"))),"crash did not publish a partially saved world");
        else if(expectedStarts==1)check(Arrays.equals(original,Files.readAllBytes(world.resolve("level.dat_old"))),"stable original backup");
        // This open is another real acquisition of the session lock after the
        // last child exited; it could not hide an overlapping save owner.
        try(var reopened=SavedWorldStart.open(world)){eq(reopened.metadata().time(),savedTime);}
    }

    private static int child(String[] args,LocalServerHolder.ChildControl control){
        try{
            var world=Path.of(args[0]);var trace=Path.of(args[1]);var entered=Path.of(args[2]);String mode=args[3];
            List<String> before=Files.exists(trace)?Files.readAllLines(trace):List.of();
            if(!before.isEmpty()){
                long previous=Long.parseLong(before.getLast().split(",")[0]);
                check(!ProcessHandle.of(previous).map(ProcessHandle::isAlive).orElse(false),"previous child not gone");
            }
            final boolean first=before.isEmpty();
            var registry=PinnedVanillaRegistrySnapshot.load(Path.of(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT")));
            var policy=new PreparedCohortService.Policy("holder",new UUID(57,1),32,true,new TickRate(),()->17L,2,20,Duration.ofSeconds(5));
            try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,1000,2)){
                PreparedCohortService.runWithTicketedWorld(listener,world,registry,(name,digest,ip)->Optional.empty(),policy,
                        (ack,placed)->{throw new AssertionError("no clients");},
                        new PreparedCohortService.AfterTick(){
                            public boolean continuePlaying(long tick,List<PreparedCohortService.Player> players){
                                if(first&&!mode.equals("normal"))check(control.requestRestart(),"owner's restart request refused");
                                // Deliberate crash of only this disposable fixture child,
                                // after request but before save/close. The parent must stop.
                                if(mode.equals("crash"))Runtime.getRuntime().halt(13);
                                return !control.shouldStop()&&tick<2;
                            }
                            public void stopped()throws IOException{
                                if(!mode.equals("cancel"))return;
                                Files.writeString(entered,"held",StandardOpenOption.CREATE_NEW);
                                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(30);
                                try{
                                    while(!control.stopRequested()&&System.nanoTime()<deadline)Thread.sleep(5);
                                }catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new IOException(interrupted);}
                                if(!control.stopRequested())throw new IOException("fixture did not receive holder stop");
                            }
                        },save->{
                            long time=save.metadata().time();
                            Files.writeString(trace,ProcessHandle.current().pid()+","+time+"\n",
                                    StandardOpenOption.CREATE,StandardOpenOption.APPEND);
                            var clock=save.prepareStockClockSave();
                            return new PreparedCohortService.TicketedWorld(){
                                public TicketedStockLevel level(){throw new AssertionError("no terrain work");}
                                public void settleBeforeGlobalPhase(){}
                                public void tick(){}
                                public void close()throws IOException{
                                    try(var ignored=SavedWorldStart.open(world)){throw new AssertionError("concurrent lock accepted");}
                                    catch(IOException held){check(held.getMessage().contains("already held"),held.toString());}
                                    clock.flush(time+1,clock.start().clocks(),25000+time,
                                            calcite.wire.PlayJoinPackets.Difficulty.HARD);
                                }
                            };
                        });
            }
            // The actual cohort closed the listener, world and metadata saver.
            return mode.equals("failed")?7:0;
        }catch(Exception failure){failure.printStackTrace();return 3;}
    }

    private static void eq(Object actual,Object expected){
        if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);
    }
    private static void check(boolean yes,String what){if(!yes)throw new AssertionError(what);}
}
