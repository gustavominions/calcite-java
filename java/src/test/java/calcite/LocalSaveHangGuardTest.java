package calcite;

import calcite.runtime.*;
import calcite.world.*;
import calcite.wire.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.time.Duration;
import java.lang.management.ManagementFactory;

public final class LocalSaveHangGuardTest {
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    public static void main(String[] args)throws Exception{
        if(args.length>0&&args[0].equals("--fixture-holder")){
            System.exit(new LocalServerHolder(LocalSaveHangGuardTest.class,Arrays.copyOfRange(args,1,args.length)).hold());return;
        }
        if(args.length>0&&args[0].equals(LocalServerHolder.HELD)){
            System.exit(LocalServerHolder.runHeld(Arrays.copyOfRange(args,1,args.length),LocalSaveHangGuardTest::child));return;
        }
        var guard=new LocalSaveHangGuard(3);long sec=TimeUnit.SECONDS.toNanos(1);
        check(!guard.expired(999*sec),"unstarted");
        guard.observe(1,false,0);check(!guard.expired(2*sec)&&guard.expired(3*sec),"ordinary expiry");
        guard.observe(2,true,2*sec);check(!guard.expired(151*sec)&&guard.expired(152*sec),"native bounded grace");
        guard.observe(3,true,150*sec);check(guard.expired(152*sec),"busy cannot extend existing grace");
        guard.observe(4,false,10*sec);
        guard.observe(3,true,11*sec);check(!guard.expired(12*sec)&&guard.expired(13*sec),"fresh beat ends busy, stale marker ignored");
        var assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        var tmp=Files.createTempDirectory("real-save-guard");var root=tmp.resolve("world");var log=tmp.resolve("log");
        try{
            StockWorldInitializer.createFlat(root,assets,9);
            var cmd=new ArrayList<String>();cmd.add(Path.of(System.getProperty("java.home"),"bin","java").toString());
            cmd.addAll(ManagementFactory.getRuntimeMXBean().getInputArguments());
            Collections.addAll(cmd,"-cp",System.getProperty("java.class.path"),LocalSaveHangGuardTest.class.getName(),"--fixture-holder",
                    root.toString(),assets.toString(),"--local-hang-seconds","1");
            var p=new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(log.toFile()).start();
            try{
                check(p.waitFor(90,TimeUnit.SECONDS),"holder timed out "+Files.readString(log));
                var report=Files.readString(log);
                check(p.exitValue()==0&&report.contains("actual checkpoint returned")&&
                        report.contains("Local holder hang guard: owned heartbeat expired"),report);
                check(report.indexOf("actual checkpoint returned")<report.indexOf("Local holder hang guard"),"busy grace failed "+report);
                check(report.split("Local holder hang guard",-1).length==2,"one expired stall");
                try(var save=SavedWorldStart.open(root)){check(save.metadata().time()>0,"physical save and cold reopen");}
            }finally{if(p.isAlive()){p.destroy();p.waitFor(45,TimeUnit.SECONDS);}}
        }finally{try(var files=Files.walk(tmp)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println("local save guard: native 150s cap, no stale renewal, real delayed metadata worker checkpoint survives 1s external threshold, next nonbusy stall stops gracefully");
    }
    private static int child(String[] args,LocalServerHolder.ChildControl control){
        try{
            control.enableHangGuard();
            var root=Path.of(args[0]);var assets=Path.of(args[1]);
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            var rate=new TickRate();var publications=new LiveBlockPublications();
            var factory=new OnlineWorldFactory(assets,registry,publications,(dim,edit)->{},rate::runs,true);
            var policy=new PreparedCohortService.Policy("fixture",new UUID(53,7),32,true,rate,()->17L,2,1000,Duration.ofSeconds(8));
            // A real delayed storage lane: queue the actual sealed metadata receipt,
            // delay the physical worker, then perform its normal save.
            var lane=Executors.newSingleThreadExecutor(r->new Thread(r,"fixture-delayed-disk"));
            try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,30000,2);lane){
                var delayed=new AbstractExecutorService(){
                    public void shutdown(){lane.shutdown();}
                    public List<Runnable> shutdownNow(){return lane.shutdownNow();}
                    public boolean isShutdown(){return lane.isShutdown();}
                    public boolean isTerminated(){return lane.isTerminated();}
                    public boolean awaitTermination(long timeout,TimeUnit unit)throws InterruptedException{return lane.awaitTermination(timeout,unit);}
                    public void execute(Runnable task){lane.execute(()->{try{Thread.sleep(2300);}catch(InterruptedException e){Thread.currentThread().interrupt();}task.run();});}
                };
                var result=PreparedCohortService.runWithTicketedWorld(listener,root,registry,(name,digest,ip)->Optional.empty(),policy,
                        (ack,placed)->{throw new AssertionError("no clients");},
                        new PreparedCohortService.AfterTick(){
                            PreparedCohortService.TicketedWorld world;
                            public void worldOpened(PreparedCohortService.TicketedWorld opened){world=opened;opened.bindFunctionRunner(ignored->{});}
                            public boolean continuePlaying(long tick,List<PreparedCohortService.Player> players)throws IOException{
                                control.beat(true);
                                if(tick==1){
                                    control.waitingForDisk();world.checkpointLocalWorld();control.beat(true);
                                    System.out.println("actual checkpoint returned");
                                }
                                if(tick==2){
                                    long limit=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);
                                    try{while(!control.stopRequested()&&System.nanoTime()<limit)Thread.sleep(20);}
                                    catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException(e);}
                                    check(control.stopRequested(),"nonbusy stall did not report");
                                }
                                return !control.stopRequested();
                            }
                        },save->factory.open(save,delayed),publications);
                control.confirmCohortStopped(result);
            }
            return 0;
        }catch(Exception failed){failed.printStackTrace();return 1;}
    }
}
