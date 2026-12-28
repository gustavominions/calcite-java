package calcite;

import calcite.runtime.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.*;
import java.io.*;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Real inherited local stdin -> trusted child holder -> exact command
 * queue -> actual held world owner -> physical save and cold reopen. */
public final class HeldStockHangingMoveTest {
    private static final String FIXTURE_HOLDER="--hanging-fixture-holder";
    public static void main(String[] args)throws Exception{
        if(args.length>0&&args[0].equals(FIXTURE_HOLDER)){
            int code=new LocalServerHolder(HeldStockHangingMoveTest.class,Arrays.copyOfRange(args,1,args.length)).hold();
            if(code!=0)System.exit(code);return;
        }
        if(args.length>0&&args[0].equals(LocalServerHolder.HELD)){
            int code=LocalServerHolder.runHeld(Arrays.copyOfRange(args,1,args.length),HeldStockHangingMoveTest::child);
            if(code!=0)System.exit(code);return;
        }
        String path=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(path==null){calcite.test.StandaloneSkip.missing("stock play assets");return;}
        Path temp=Files.createTempDirectory("held-hanging-move"),world=temp.resolve("world"),log=temp.resolve("child.log"),trace=temp.resolve("ready");
        try{
            StockWorldInitializer.createFlat(world,Path.of(path),42);StockLocalHangingMoveFixture.prepare(world);
            var launch=new ArrayList<String>();
            String java=System.getProperty("os.name","").toLowerCase(Locale.ROOT).startsWith("windows")?"java.exe":"java";
            launch.add(Path.of(System.getProperty("java.home"),"bin",java).toString());
            launch.addAll(ManagementFactory.getRuntimeMXBean().getInputArguments());
            Collections.addAll(launch,"-cp",System.getProperty("java.class.path"),HeldStockHangingMoveTest.class.getName(),FIXTURE_HOLDER,world.toString(),trace.toString());
            Process holder=new ProcessBuilder(launch).redirectErrorStream(true).redirectOutput(log.toFile()).start();
            try(var stdin=holder.getOutputStream()){
                for(int stage=0;stage<4;stage++){
                    await(holder,trace,stage,log);
                    if(stage==0)send(stdin,StockLocalHangingMoveFixture.invalidPath()+"\n");
                    send(stdin,StockLocalHangingMoveFixture.command(stage)+"\n");
                }
                if(!holder.waitFor(100,TimeUnit.SECONDS))throw new AssertionError("local held move timed out");
                if(holder.exitValue()!=0)throw new AssertionError(Files.readString(log));
                if(!Files.readString(log).contains("Local console line exceeds 64 bytes"))throw new AssertionError("arbitrary path was not refused");
            }finally{if(holder.isAlive()){holder.destroy();if(!holder.waitFor(15,TimeUnit.SECONDS))holder.destroyForcibly();}}
            try(var saved=SavedWorldStart.open(world)){StockLocalHangingMoveFixture.cold(world);}
            System.out.println("actual local held stdin: invalid path/far move refused; same UUID moved vertical then cross-column; native interval and actual painting move, physical cold target exact");
        }finally{try(var files=Files.walk(temp)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.delete(file);}}
    }
    private static void send(OutputStream out,String message)throws IOException{out.write(message.getBytes(StandardCharsets.US_ASCII));out.flush();}
    private static void await(Process child,Path trace,int stage,Path log)throws Exception{
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(100);
        while(System.nanoTime()<deadline){
            if(!child.isAlive())throw new AssertionError(Files.readString(log));
            if(Files.exists(trace)&&Files.readAllLines(trace).size()>stage)return;
            Thread.sleep(10);
        }
        throw new AssertionError("local held move stage "+stage+" not reached: "+Files.readString(log));
    }
    private static int child(String[] args,LocalServerHolder.ChildControl control){
        try{
            var assets=Path.of(System.getenv("CALCITE_TEST_PLAY_ASSETS"));var world=Path.of(args[0]);var trace=Path.of(args[1]);
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            control.openConsole(System.in,false,false,false,null,true);
            try(var save=SavedWorldStart.open(world)){
                var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(where,edit)->{},()->false,true,false,dim->501L);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(StockProductionHeadlessFrameFixture.allocator(),23456L);
                    owner.bindFunctionRunner(ignored->{});
                    StockLocalHangingMoveFixture.exercise(owner,save,stage->{
                        try{
                            Files.writeString(trace,stage+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);
                            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(60);
                            while(System.nanoTime()<deadline){
                                if(control.shouldStop())throw new IOException("local holder stopped");
                                String command=control.takeHangingMove();if(command!=null)return command;
                                Thread.sleep(5);
                            }
                            throw new IOException("no local move received");
                        }catch(IOException e){throw new UncheckedIOException(e);}catch(InterruptedException e){Thread.currentThread().interrupt();throw new IllegalStateException(e);}
                    });
                }
            }
            return 0;
        }catch(Exception|AssertionError e){e.printStackTrace();return 1;}
    }
}
