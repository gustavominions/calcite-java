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
        boolean occupiedRecording=Arrays.asList(args).contains("--occupied-recording");
        try{
            StockWorldInitializer.createFlat(world,assets,123);
            Path first=tmp.resolve("captured.input"),second=tmp.resolve("captured.input.generation-2"),third=tmp.resolve("captured.input.generation-3");
            Path snapshot1=ReplayWorldSnapshot.beside(first),snapshot2=ReplayWorldSnapshot.beside(second);
            Path pidFile=tmp.resolve("holder.pid");
            byte[] initial=Files.readAllBytes(world.resolve("level.dat"));
            int port;try(var socket=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))){port=socket.getLocalPort();}
            String jvm=Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
            String cp=String.join(File.pathSeparator,Arrays.stream(System.getProperty("java.class.path").split(java.util.regex.Pattern.quote(File.pathSeparator))).map(p->Path.of(p).toAbsolutePath().normalize().toString()).toList());
            var launch=List.of(jvm,"-ea","-Xmx400m","-XX:ActiveProcessorCount=2","-cp",cp,"calcite.ServerMain","--play-supervised",
                    "--world",world.toString(),"--assets",assets.toString(),"--host","127.0.0.1","--port",Integer.toString(port),"--record-replay",first.toString(),"--pidFile="+pidFile);
            holder=new ProcessBuilder(launch).directory(tmp.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
            try(var console=holder.getOutputStream()){
                long pid1=ready(holder,log,first,1);
                String stablePid=Long.toString(holder.pid());
                check(!stablePid.equals(Long.toString(pid1))&&Files.readString(pidFile).equals(stablePid),"PID file belongs to the child, not holder");
                var pidModified=Files.getLastModifiedTime(pidFile);
                check(Arrays.equals(initial,Files.readAllBytes(snapshot1.resolve("level.dat"))),"initial snapshot differs before first generation");
                send(console,"restart");
                long pid2=ready(holder,log,second,2);
                check(Files.readString(pidFile).equals(stablePid)&&Files.getLastModifiedTime(pidFile).equals(pidModified),"child replaced stable holder PID");
                check(pid1!=pid2&&!ProcessHandle.of(pid1).map(ProcessHandle::isAlive).orElse(false),"old process still alive");
                long count1=ticks(first);byte[] closed1=Files.readAllBytes(first),cold1=Files.readAllBytes(snapshot1.resolve("level.dat"));
                long age1=LevelDatFile.readCurrent(snapshot1).time(),age2=LevelDatFile.readCurrent(snapshot2).time();
                check(age2>age1,"next recording not made from the saved predecessor");
                check(!Arrays.equals(initial,Files.readAllBytes(snapshot2.resolve("level.dat"))),"same stale startup snapshot reused");
                // Both actual branches preserve previously recorded bytes. The
                // default performs two successive restarts then an explicit stop.
                long lastAge=age2;int generations;long pidLast=pid2;
                if(occupiedRecording){
                    byte[] occupied={12,34,56};Files.write(third,occupied,StandardOpenOption.CREATE_NEW);
                    send(console,"restart");
                    check(holder.waitFor(60,TimeUnit.SECONDS)&&holder.exitValue()==1,"occupied recording generation not refused: "+Files.readString(log));
                    check(Files.readString(log).contains("recording generation destination already exists or is inaccessible"),"wrong holder refusal");
                    check(Arrays.equals(occupied,Files.readAllBytes(third))&&!Files.exists(ReplayWorldSnapshot.beside(third)),"existing recording or sibling altered");
                    generations=2;
                }else{
                    send(console,"restart");
                    pidLast=ready(holder,log,third,3);
                    check(pidLast!=pid1&&pidLast!=pid2&&!ProcessHandle.of(pid2).map(ProcessHandle::isAlive).orElse(false),"recurrent restart reused a child");
                    check(Files.readString(pidFile).equals(stablePid)&&Files.getLastModifiedTime(pidFile).equals(pidModified),"PID changed in third generation");
                    lastAge=LevelDatFile.readCurrent(ReplayWorldSnapshot.beside(third)).time();
                    check(lastAge>age2,"third recording does not start from second's saved world");
                    send(console,"stop");
                    check(holder.waitFor(60,TimeUnit.SECONDS)&&holder.exitValue()==0,"clean holder stop failed: "+Files.readString(log));
                    check(ticks(third)>=3,"third recording did not flush");
                    generations=3;
                    // A new holder cannot overwrite an existing local PID file,
                    // nor start recording or acquire the saved world first.
                    Path refused=tmp.resolve("refused.input"),refusedLog=tmp.resolve("refused.log");
                    var retry=new ArrayList<>(launch);
                    retry.set(retry.indexOf(first.toString()),refused.toString());
                    var occupiedHolder=new ProcessBuilder(retry).directory(tmp.toFile()).redirectErrorStream(true).redirectOutput(refusedLog.toFile()).start();
                    try{
                        check(occupiedHolder.waitFor(30,TimeUnit.SECONDS)&&occupiedHolder.exitValue()==1,"existing PID file not refused");
                        check(!Files.readString(refusedLog).contains("Online server listening on")&&!Files.exists(refused)
                                &&!Files.exists(ReplayWorldSnapshot.beside(refused)),"occupied PID file launched a recording child");
                    }finally{if(occupiedHolder.isAlive()){occupiedHolder.destroy();occupiedHolder.waitFor(45,TimeUnit.SECONDS);}}
                }
                check(!ProcessHandle.of(pidLast).map(ProcessHandle::isAlive).orElse(false),"last child process still alive");
                check(Files.readString(pidFile).equals(stablePid)&&Files.getLastModifiedTime(pidFile).equals(pidModified),"PID file changed during stop or refused start");
                check(Arrays.equals(closed1,Files.readAllBytes(first))&&Arrays.equals(cold1,Files.readAllBytes(snapshot1.resolve("level.dat"))),"first recording/snapshot altered by successor");
                check(ticks(second)>=3,"second recording empty");
                try(var save=SavedWorldStart.open(world)){check(save.metadata().time()>lastAge,"last generation did not save before holder exit");}
                check(Files.readAllLines(log).stream().filter(s->s.contains("Stopped after ")).count()==generations,"did not cleanly drain all actual children");
                System.out.println("ok: "+generations+" actual supervised recorded stock JVMs, independent snapshots age="+age1+"->"+age2+"->"+lastAge+", complete tapes ticks="+count1+"/"+ticks(second)+", stable holder PID, clean saves and "+(occupiedRecording?"occupied recording refusal":"explicit stop/occupied PID refusal"));
            }
        }finally{
            if(holder!=null&&holder.isAlive()){holder.destroy();holder.waitFor(45,TimeUnit.SECONDS);}
            try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
        }
    }
}
