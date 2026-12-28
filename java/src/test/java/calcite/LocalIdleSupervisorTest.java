package calcite;

import calcite.world.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.lang.management.ManagementFactory;

public final class LocalIdleSupervisorTest {
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static long parkedMatches(Path log)throws IOException{return Files.exists(log)?Files.readAllLines(log).stream().filter(s->s.contains("Local server asleep;")).count():0;}
    private static void await(Process holder,Path log,java.util.function.BooleanSupplier done)throws Exception{
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(100);
        while(!done.getAsBoolean()){
            if(!holder.isAlive()||System.nanoTime()>end)throw new AssertionError("holder failed or timed out: "+Files.readString(log));
            Thread.sleep(25);
        }
    }
    public static void main(String[] args)throws Exception{
        Path assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        Path tmp=Files.createTempDirectory("local-idle-real"),root=tmp.resolve("world"),log=tmp.resolve("log.txt");
        Process holder=null;
        try{
            StockWorldInitializer.createFlat(root,assets,123);
            int port;try(var reserve=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))){port=reserve.getLocalPort();}
            var cmd=new ArrayList<String>();cmd.add(Path.of(System.getProperty("java.home"),"bin","java").toString());
            cmd.addAll(ManagementFactory.getRuntimeMXBean().getInputArguments());
            Collections.addAll(cmd,"-cp",System.getProperty("java.class.path"),"calcite.ServerMain","--play-supervised",
                    "--world",root.toString(),"--assets",assets.toString(),"--host","127.0.0.1","--port",Integer.toString(port),"--local-idle-seconds","2");
            holder=new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(log.toFile()).start();
            Process proc=holder;
            await(proc,log,()->proc.children().findFirst().isPresent());
            long first=proc.children().findFirst().orElseThrow().pid();
            Socket pending=null;
            try {
                long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(30);
                while(pending==null&&System.nanoTime()<until)try{pending=new Socket("127.0.0.1",port);}catch(IOException wait){Thread.sleep(20);}
                check(pending!=null,"listener bound");
                Thread.sleep(2600);
                check(proc.children().anyMatch(p->p.pid()==first),"pending local handshake keeps owner alive");
            }finally{if(pending!=null)pending.close();}
            await(proc,log,()->{try{return parkedMatches(log)==1;}catch(IOException e){return false;}});
            check(!ProcessHandle.of(first).map(ProcessHandle::isAlive).orElse(false),"first JVM gone");
            long age;
            try(var save=SavedWorldStart.open(root)){age=save.metadata().time();check(age>0,"world saved before sleep");}
            try(var probe=new ServerSocket(port,1,InetAddress.getByName("127.0.0.1"))){check(probe.isBound(),"asleep listener really released");}
            try(var input=proc.getOutputStream()){
                input.write("wake\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII));input.flush();
                await(proc,log,()->proc.children().anyMatch(p->p.pid()!=first));
                long second=proc.children().findFirst().orElseThrow().pid();
                await(proc,log,()->{try{return parkedMatches(log)==2;}catch(IOException e){return false;}});
                check(!ProcessHandle.of(second).map(ProcessHandle::isAlive).orElse(false),"second JVM gone");
                try(var save=SavedWorldStart.open(root)){check(save.metadata().time()>age,"fresh cold owner advances durable age");}
                input.write("stop\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII));input.flush();
                check(proc.waitFor(15,TimeUnit.SECONDS)&&proc.exitValue()==0,"clean parked stop "+Files.readString(log));
            }
            System.out.println("local idle supervisor: pending socket prevents sleep, two clean independent process generations and cold saves; parked port released; local wake/stop");
        }finally{
            if(holder!=null&&holder.isAlive()){holder.destroy();holder.waitFor(40,TimeUnit.SECONDS);}
            try(var files=Files.walk(tmp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
        }
    }
}
