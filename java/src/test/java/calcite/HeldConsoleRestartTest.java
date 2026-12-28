package calcite;

import calcite.runtime.PreparedCohortService;
import calcite.runtime.TickRate;
import calcite.runtime.TicketedStockLevel;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PreparedCohortListener;
import calcite.world.LevelDatFile;
import calcite.world.SavedWorldStart;
import calcite.world.SavedWorldStartTest;
import java.io.*;
import java.lang.management.ManagementFactory;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Real stdin pipe -> holder -> child console -> tick owner -> physical save -> fresh child. */
public final class HeldConsoleRestartTest {
    private static final String FIXTURE_HOLDER="--test-holder";

    public static void main(String[] args)throws Exception{
        if(args.length>0&&args[0].equals(FIXTURE_HOLDER)){
            int code=new LocalServerHolder(HeldConsoleRestartTest.class,Arrays.copyOfRange(args,1,args.length)).hold();
            if(code!=0)System.exit(code);
            return;
        }
        if(args.length>0&&args[0].equals(LocalServerHolder.HELD)){
            int code=LocalServerHolder.runHeld(Arrays.copyOfRange(args,1,args.length),HeldConsoleRestartTest::child);
            if(code!=0)System.exit(code);
            return;
        }
        if(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT")==null){
            calcite.test.StandaloneSkip.missing("registry snapshot for real held console owner");return;
        }
        var root=Files.createTempDirectory("calcite-console-restart");
        try{
            if(args.length==1&&args[0].equals("registry-wait")){exercise(root,"registry-wait",2);return;}
            exercise(root,"registry-wait",2);
            exercise(root,"restart",2);
            exercise(root,"blocked",1);
            exercise(root,"cancel",1);
            exercise(root,"eof",1);
        }finally{
            try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
        System.out.println("held console: real inherited stdin, bounded commands, clean restart and stop, one-shot refusal, stop wins during blocked save, incomplete EOF ignored");
    }

    private static void exercise(Path root,String mode,int expected)throws Exception{
        var world=Files.createDirectory(root.resolve(mode));
        var trace=root.resolve(mode+".children");
        var cut=root.resolve(mode+".stopping");
        var log=root.resolve(mode+".log");
        SavedWorldStartTest.setUp(world);
        var original=Files.readAllBytes(world.resolve("level.dat"));
        var launch=new ArrayList<String>();
        boolean windows=System.getProperty("os.name","").toLowerCase(Locale.ROOT).startsWith("windows");
        launch.add(Path.of(System.getProperty("java.home"),"bin",windows?"java.exe":"java").toString());
        launch.addAll(ManagementFactory.getRuntimeMXBean().getInputArguments());
        Collections.addAll(launch,"-cp",System.getProperty("java.class.path"),HeldConsoleRestartTest.class.getName(),
                FIXTURE_HOLDER,world.toString(),trace.toString(),cut.toString(),mode);
        var holder=new ProcessBuilder(launch).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try(var input=holder.getOutputStream()){
            await(holder,()->rows(trace).size()==1);
            if(mode.equals("restart")){
                send(input,"x".repeat(90)+"restart\n");
                await(holder,()->content(log).contains("Local console line exceeds 64 bytes"));
                eq(rows(trace).size(),1);
                send(input,"not restart\n");
                await(holder,()->content(log).contains("Only stop and restart are supported"));
                eq(rows(trace).size(),1);
                send(input,"restart\r\n");
                await(holder,()->rows(trace).size()==2);
                long first=Long.parseLong(rows(trace).getFirst().split(",")[0]);
                check(!ProcessHandle.of(first).map(ProcessHandle::isAlive).orElse(false),"old JVM survives restart");
                eq(LevelDatFile.readCurrent(world).time(),12346L);
                // Stop must be read by the new child, not the departed reader.
                send(input,"stop\n");
            }else if(mode.equals("registry-wait")){
                // The real holder accepts a console restart, but the owner has a
                // pending registry roster. It must not consume the request yet.
                send(input,"restart\n");
                await(holder,()->content(log).contains("Local restart waiting for registry configuration."));
                eq(rows(trace).size(),1);
                try(var ignored=SavedWorldStart.open(world)){throw new AssertionError("registry wait released the world");}
                catch(IOException held){check(held.getMessage().contains("already held"),held.toString());}
                Files.writeString(cut,"registry roster drained",StandardOpenOption.CREATE_NEW);
                await(holder,()->rows(trace).size()==2);
                eq(LevelDatFile.readCurrent(world).time(),12346L);
                send(input,"stop\n");
            }else if(mode.equals("eof")){
                // An incomplete line from closed stdin must not request a restart.
                send(input,"restart");
                input.close();
            }else if(mode.equals("blocked")){
                send(input,"restart\n");
                await(holder,()->content(log).contains("Local restart unavailable with one-shot"));
                eq(rows(trace).size(),1);
                send(input,"stop\n");
            }else{
                send(input,"restart\n");
                await(holder,()->Files.exists(cut));
                try(var ignored=SavedWorldStart.open(world)){throw new AssertionError("stop released the owner early");}
                catch(IOException held){check(held.getMessage().contains("already held"),held.toString());}
                check(Arrays.equals(original,Files.readAllBytes(world.resolve("level.dat"))),"published while owner blocked");
                send(input,"stop\n");
            }
            check(holder.waitFor(35,TimeUnit.SECONDS),"holder did not stop");
            eq(holder.exitValue(),0);
            var children=rows(trace);
            eq(children.size(),expected);
            Set<Long> pids=new HashSet<>();
            for(int i=0;i<expected;i++){
                var parts=children.get(i).split(",");
                long pid=Long.parseLong(parts[0]);
                check(pids.add(pid),"same child reused");
                check(!ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false),"child remains");
                eq(Long.parseLong(parts[1]),12345L+i);
            }
            eq(LevelDatFile.readCurrent(world).time(),12345L+expected);
            if(expected==1)check(Arrays.equals(original,Files.readAllBytes(world.resolve("level.dat_old"))),"original backup changed");
            try(var reopened=SavedWorldStart.open(world)){eq(reopened.metadata().time(),12345L+expected);}
            System.out.println(mode+": "+children.size()+" distinct child JVM(s), cold reopen time "+(12345L+expected)+", exit "+holder.exitValue());
        }finally{
            if(holder.isAlive()){
                // Explicit graceful test-fixture parent interrupt only. No other process.
                holder.destroy();holder.waitFor(40,TimeUnit.SECONDS);
            }
        }
    }

    private static int child(String[] args,LocalServerHolder.ChildControl control){
        try{
            var world=Path.of(args[0]);var trace=Path.of(args[1]);var cut=Path.of(args[2]);String mode=args[3];
            control.openConsole(System.in,!mode.equals("blocked"));
            var registry=PinnedVanillaRegistrySnapshot.load(Path.of(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT")));
            var policy=new PreparedCohortService.Policy("console",new UUID(58,1),32,true,new TickRate(),()->17L,2,1000,Duration.ofSeconds(5));
            try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,1000,2)){
                PreparedCohortService.runWithTicketedWorld(listener,world,registry,(name,digest,ip)->Optional.empty(),policy,
                        (ack,placed)->{throw new AssertionError("no clients");},
                        new PreparedCohortService.AfterTick(){
                            public boolean continuePlaying(long tick,List<PreparedCohortService.Player> players){return !control.acceptConsole(mode.equals("registry-wait")&&!Files.exists(cut))&&tick<(mode.equals("eof")?20:600);}
                            public void stopped()throws IOException{
                                if(!mode.equals("cancel"))return;
                                Files.writeString(cut,"holding actual world close",StandardOpenOption.CREATE_NEW);
                                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
                                try{
                                    while(!control.stopRequested()&&System.nanoTime()<deadline)Thread.sleep(5);
                                }catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new IOException(interrupted);}
                                if(!control.stopRequested())throw new IOException("console stop was not read during restart");
                            }
                        },save->{
                            long time=save.metadata().time();
                            Files.writeString(trace,ProcessHandle.current().pid()+","+time+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);
                            var clock=save.prepareStockClockSave();
                            return new PreparedCohortService.TicketedWorld(){
                                public TicketedStockLevel level(){throw new AssertionError("no terrain work");}
                                public void settleBeforeGlobalPhase(){}
                                public void tick(){}
                                public void close()throws IOException{
                                    clock.flush(time+1,clock.start().clocks(),25000+time,calcite.wire.PlayJoinPackets.Difficulty.HARD);
                                }
                            };
                        });
            }
            return 0;
        }catch(Exception failure){failure.printStackTrace();return 3;}
    }

    private static List<String> rows(Path file)throws IOException{return Files.exists(file)?Files.readAllLines(file):List.of();}
    private static String content(Path file)throws IOException{return Files.exists(file)?Files.readString(file):"";}
    private static void send(OutputStream out,String command)throws IOException{out.write(command.getBytes(StandardCharsets.US_ASCII));out.flush();}
    @FunctionalInterface private interface Check { boolean met()throws IOException; }
    private static void await(Process holder,Check condition)throws Exception{
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(25);
        while(!condition.met()){
            if(!holder.isAlive())throw new AssertionError("holder exited early: "+holder.exitValue());
            if(System.nanoTime()>=deadline)throw new AssertionError("fixture condition timed out");
            Thread.sleep(10);
        }
    }
    private static void eq(Object actual,Object expected){if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);}
    private static void check(boolean yes,String message){if(!yes)throw new AssertionError(message);}
}
