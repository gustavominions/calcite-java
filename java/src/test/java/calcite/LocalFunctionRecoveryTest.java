package calcite;

import calcite.runtime.*;
import calcite.world.*;
import calcite.wire.*;
import java.io.*;
import java.nio.file.*;
import java.net.*;
import java.util.*;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.lang.management.ManagementFactory;

/** Real holder, child, stock cohort, function dispatcher and cold saves. The fixture supplies
 * a local terminal exception in the command execution seam; no public crash command is exposed. */
public final class LocalFunctionRecoveryTest {
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static void put(Path base,String name,String body)throws Exception{var f=base.resolve(name);Files.createDirectories(f.getParent());Files.writeString(f,body);}
    public static void main(String[] args)throws Exception{
        if(args.length>0&&args[0].equals("--fixture-holder")){
            System.exit(new LocalServerHolder(LocalFunctionRecoveryTest.class,Arrays.copyOfRange(args,1,args.length)).hold());return;
        }
        if(args.length>0&&args[0].equals(LocalServerHolder.HELD)){
            System.exit(LocalServerHolder.runHeld(Arrays.copyOfRange(args,1,args.length),LocalFunctionRecoveryTest::child));return;
        }
        var assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        var tmp=Files.createTempDirectory("real-function-recovery");
        try{
            for(String mode:List.of("recover","io","drain","two"))exercise(tmp,assets,mode);
            System.out.println("real local function recovery: clean exact hold and one cold child restart; generic I/O and failed owner drain cannot publish or restart");
        }finally{try(var files=Files.walk(tmp)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
    private static void exercise(Path tmp,Path assets,String mode)throws Exception{
        var root=tmp.resolve(mode);var trace=tmp.resolve(mode+".trace");var log=tmp.resolve(mode+".log");
        StockWorldInitializer.createFlat(root,assets,21);
        var pack=root.resolve("datapacks/test");
        put(pack,"pack.mcmeta","{\"pack\":{\"description\":\"function panic fixture\",\"min_format\":[129,0],\"max_format\":[129,0]}}");
        put(pack,"data/minecraft/tags/function/load.json",mode.equals("two")?"{\"values\":[\"test:culprit\",\"test:second\"]}":"{\"values\":[\"test:culprit\"]}");
        if(mode.equals("two"))put(pack,"data/test/function/second.mcfunction","say second\n");
        put(pack,"data/test/function/culprit.mcfunction","say failure\n");
        var cmd=new ArrayList<String>();cmd.add(Path.of(System.getProperty("java.home"),"bin","java").toString());
        cmd.addAll(ManagementFactory.getRuntimeMXBean().getInputArguments());
        Collections.addAll(cmd,"-cp",System.getProperty("java.class.path"),LocalFunctionRecoveryTest.class.getName(),
                "--fixture-holder",root.toString(),assets.toString(),trace.toString(),mode,"--recover-function-crashes");
        var p=new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try{
            check(p.waitFor(120,TimeUnit.SECONDS),"holder hung "+mode+" "+Files.readString(log));
            var report=Files.readString(log);check(Files.exists(trace),report);var rows=Files.readAllLines(trace);
            boolean good=mode.equals("recover"),twice=mode.equals("two");
            check(p.exitValue()==(good?0:1),mode+" exit "+report);
            check(rows.size()==(good||twice?2:1),"process generation count "+rows+" "+report);
            for(String row:rows)check(!ProcessHandle.of(Long.parseLong(row.split(",")[0])).map(ProcessHandle::isAlive).orElse(false),"child survives");
            var file=root.resolve("calcite-java-function-holds.tsv");
            check(Files.exists(file)==(good||twice),"only proven recovery persisted "+mode+" "+report);
            if(good||twice){
                check(rows.getFirst().startsWith(rows.getLast().split(",")[0]+",")==false,"same child reused");
                check(report.contains("Local exact function held after clean drain; starting again once."),report);
                check(Files.readString(file).startsWith("test:culprit\t")&&!Files.readString(file).contains("test:second"),"only first exact culprit persisted");
                try(var reopened=SavedWorldStart.open(root)){
                    check(!good||reopened.metadata().time()>0,"cold final age");
                    if(good)check(reopened.prepareStockFunctionSchedule().events().ids().equals(Set.of("accepted")),
                            "actual holder restart kept fault-mutated unhanded schedule");
                }
            }
        }finally{if(p.isAlive()){p.destroy();p.waitFor(40,TimeUnit.SECONDS);}}
    }
    private static int child(String[] args,LocalServerHolder.ChildControl control){
        try{
            var root=Path.of(args[0]);var assets=Path.of(args[1]);var trace=Path.of(args[2]);String mode=args[3];
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            var rate=new TickRate();var publications=new LiveBlockPublications();
            var factory=new OnlineWorldFactory(assets,registry,publications,(dim,edit)->{},rate::runs,true);
            factory.recoverFunctionFaults(Arrays.asList(args).contains("--recover-function-crashes"));
            var policy=new PreparedCohortService.Policy("fixture",new UUID(51,7),32,true,rate,()->17L,2,1000,Duration.ofSeconds(8));
            try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,30000,2)){
                var result=PreparedCohortService.runWithTicketedWorld(listener,root,registry,(name,digest,ip)->Optional.empty(),policy,
                        (ack,placed)->{throw new AssertionError("no clients");},
                        new PreparedCohortService.AfterTick(){
                            @Override public void worldOpened(PreparedCohortService.TicketedWorld world)throws IOException{
                                Files.writeString(trace,ProcessHandle.current().pid()+","+world.gameTime()+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);
                                var commands=new StockFunctionCommands();
                                boolean accepted=mode.equals("recover")&&Arrays.asList(args).contains("--recover-function-crashes");
                                var events=world.scheduledFunctions().orElseThrow();
                                if(accepted){
                                    events.schedule("accepted",9000,new SavedScheduledFunctions.Callback(SavedScheduledFunctions.Kind.FUNCTION,"test:culprit"));
                                    world.checkpointLocalWorld();
                                }
                                world.bindFunctionRunner(callback->commands.scheduled(callback,world.functions().orElseThrow(),
                                        (line,permission)->{
                                            if(accepted){
                                                check(events.remove("accepted")==1,"fixture accepted event vanished");
                                                events.schedule("fault-only",9001,new SavedScheduledFunctions.Callback(SavedScheduledFunctions.Kind.FUNCTION,"test:culprit"));
                                            }
                                            if(mode.equals("io"))throw new IOException("unrelated disk refusal");
                                            throw new IllegalStateException("fixture terminal command-owner fault");
                                        }));
                            }
                            public boolean continuePlaying(long tick,List<PreparedCohortService.Player> players){return tick<3;}
                            @Override public void stopped()throws IOException{if(mode.equals("drain"))throw new IOException("fixture owner drain refused");}
                        },factory,publications);
                control.confirmCohortStopped(result);
            }
            return 0;
        }catch(Exception expected){expected.printStackTrace();return 1;}
    }
}
