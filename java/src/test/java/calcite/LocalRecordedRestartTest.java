package calcite;

import calcite.runtime.CalciteInputLog;
import calcite.runtime.ReplayInputTape;
import calcite.runtime.ReplayWorldSnapshot;
import calcite.world.LevelDatFile;
import calcite.world.SavedWorldStart;
import calcite.world.StockWorldInitializer;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** D2655: actual held stock recording closes before a fresh cold process/tape. */
public final class LocalRecordedRestartTest {
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static long ticks(Path path)throws IOException{
        var log=CalciteInputLog.decode(Files.readAllBytes(path));
        check(log.torn()==0,"recording tail torn");
        return log.records().stream().filter(r->r.tag()==ReplayInputTape.TICK).count();
    }
    private static long ready(Process owner,Path log,Path tape,int generation)throws Exception{
        long limit=System.nanoTime()+TimeUnit.SECONDS.toNanos(100);
        while(owner.isAlive()&&System.nanoTime()<limit){
            if(Files.exists(log)&&Files.exists(tape)&&Files.readAllLines(log).stream().filter(s->s.contains("Online server listening on")).count()==generation){
                var children=owner.children().filter(ProcessHandle::isAlive).toList();
                if(children.size()==1)try{if(ticks(tape)>=3)return children.getFirst().pid();}
                catch(IOException|AssertionError growing){} // writer may be between two frames while live
            }
            Thread.sleep(50);
        }
        throw new AssertionError("recorded owner did not start: "+Files.readString(log));
    }
    private static void send(OutputStream console,String command)throws IOException{
        console.write((command+"\n").getBytes(StandardCharsets.US_ASCII));console.flush();
    }
    public static void main(String[] args)throws Exception{
        Path assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS"))).toAbsolutePath();
        Path tmp=Files.createTempDirectory("recorded-restart-real"),world=tmp.resolve("world"),log=tmp.resolve("holder.log");
        Process holder=null;
        try{
            StockWorldInitializer.createFlat(world,assets,123);
            Path first=tmp.resolve("captured.input"),second=tmp.resolve("captured.input.generation-2"),third=tmp.resolve("captured.input.generation-3");
            Path snapshot1=ReplayWorldSnapshot.beside(first),snapshot2=ReplayWorldSnapshot.beside(second);
            byte[] initial=Files.readAllBytes(world.resolve("level.dat"));
            int port;try(var socket=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))){port=socket.getLocalPort();}
            String jvm=Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
            String cp=String.join(File.pathSeparator,Arrays.stream(System.getProperty("java.class.path").split(java.util.regex.Pattern.quote(File.pathSeparator))).map(p->Path.of(p).toAbsolutePath().normalize().toString()).toList());
            var launch=List.of(jvm,"-ea","-Xmx400m","-XX:ActiveProcessorCount=2","-cp",cp,"calcite.ServerMain","--play-supervised",
                    "--world",world.toString(),"--assets",assets.toString(),"--host","127.0.0.1","--port",Integer.toString(port),"--record-replay",first.toString());
            holder=new ProcessBuilder(launch).directory(tmp.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
            try(var console=holder.getOutputStream()){
                long pid1=ready(holder,log,first,1);
                check(Arrays.equals(initial,Files.readAllBytes(snapshot1.resolve("level.dat"))),"initial snapshot differs before first generation");
                send(console,"restart");
                long pid2=ready(holder,log,second,2);
                check(pid1!=pid2&&!ProcessHandle.of(pid1).map(ProcessHandle::isAlive).orElse(false),"old process still alive");
                long count1=ticks(first);byte[] closed1=Files.readAllBytes(first),cold1=Files.readAllBytes(snapshot1.resolve("level.dat"));
                long age1=LevelDatFile.readCurrent(snapshot1).time(),age2=LevelDatFile.readCurrent(snapshot2).time();
                check(age2>age1,"next recording not made from the saved predecessor");
                check(!Arrays.equals(initial,Files.readAllBytes(snapshot2.resolve("level.dat"))),"same stale startup snapshot reused");
                // The third path already belongs to an existing local recording; do not start a child that could alter it.
                byte[] occupied={12,34,56};Files.write(third,occupied,StandardOpenOption.CREATE_NEW);
                send(console,"restart");
                check(holder.waitFor(60,TimeUnit.SECONDS)&&holder.exitValue()==1,"occupied recording generation not refused: "+Files.readString(log));
                check(Files.readString(log).contains("recording generation destination already exists or is inaccessible"),"wrong holder refusal");
                check(!ProcessHandle.of(pid2).map(ProcessHandle::isAlive).orElse(false),"second process still alive");
                check(Arrays.equals(occupied,Files.readAllBytes(third))&&!Files.exists(ReplayWorldSnapshot.beside(third)),"existing recording or sibling altered");
                check(Arrays.equals(closed1,Files.readAllBytes(first))&&Arrays.equals(cold1,Files.readAllBytes(snapshot1.resolve("level.dat"))),"first recording/snapshot altered by successor");
                check(ticks(second)>=3,"second recording empty");
                try(var save=SavedWorldStart.open(world)){check(save.metadata().time()>age2,"second generation did not save before holder refusal");}
                check(Files.readAllLines(log).stream().filter(s->s.contains("Stopped after ")).count()==2,"did not cleanly drain both actual children");
                System.out.println("ok: two actual supervised recorded stock JVMs, independent immutable startup snapshots age="+age1+"->"+age2+", clean tapes ticks="+count1+"/"+ticks(second)+", occupied third generation preserved; both saved");
            }
        }finally{
            if(holder!=null&&holder.isAlive()){holder.destroy();holder.waitFor(45,TimeUnit.SECONDS);}
            try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
        }
    }
}
