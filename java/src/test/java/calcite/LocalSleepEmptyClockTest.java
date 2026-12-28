package calcite;

import calcite.wire.*;
import calcite.world.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** D2663: actual transport/console/pregen owners keep sleep safe without
 * incorrectly resetting the native empty clock for a status probe. */
public final class LocalSleepEmptyClockTest {
    private static final TcpFrameCodec FRAMES=TcpFrameCodec.uncompressed();
    private static final int AFTER=4;
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static long count(Path log,String text)throws IOException{
        return Files.exists(log)?Files.readAllLines(log).stream().filter(s->s.contains(text)).count():0;
    }
    private static void await(Process owner,Path log,String text,int times)throws Exception{
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(100);
        while(owner.isAlive()&&System.nanoTime()<end){if(count(log,text)>=times)return;Thread.sleep(25);}
        throw new AssertionError("timed out waiting for "+text+": "+Files.readString(log));
    }
    private static long pid(Process holder)throws Exception{
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(30);
        while(holder.isAlive()&&System.nanoTime()<end){var child=holder.children().filter(ProcessHandle::isAlive).findFirst();if(child.isPresent())return child.orElseThrow().pid();Thread.sleep(25);}
        throw new AssertionError("no child");
    }
    private static void send(OutputStream console,String text)throws IOException{
        console.write(text.getBytes(StandardCharsets.US_ASCII));console.flush();
    }
    private static Socket status(int port)throws Exception{
        var socket=new Socket("127.0.0.1",port);socket.setSoTimeout(60000);
        try{
            FRAMES.write(socket.getOutputStream(),new MinecraftProtocol.Handshake(779,"localhost",port,MinecraftProtocol.Intent.STATUS).encode());
            FRAMES.write(socket.getOutputStream(),new PacketWriter().varInt(0).toByteArray());socket.getOutputStream().flush();
            var response=new PacketReader(FRAMES.read(socket.getInputStream()));check(response.varInt()==0,"status response opcode");
            check(response.string(32767).contains("\"protocol\":779"),"real pinned status");response.finish();return socket;
        }catch(Exception failure){socket.close();throw failure;}
    }
    private static void finishStatus(Socket socket)throws Exception{
        FRAMES.write(socket.getOutputStream(),new PacketWriter().varInt(1).i64(77).toByteArray());socket.getOutputStream().flush();
        var response=new PacketReader(FRAMES.read(socket.getInputStream()));check(response.varInt()==1&&response.i64()==77,"status pong");response.finish();
    }
    public static void main(String[] args)throws Exception{
        Path assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS"))).toAbsolutePath();
        Path temp=Files.createTempDirectory("sleep-native-clock"),world=temp.resolve("world"),log=temp.resolve("holder.log");Process holder=null;
        String going="Local server going to sleep",parked="Local server asleep; local gate listening.";
        try{
            StockWorldInitializer.createFlat(world,assets,212);
            int port;try(var reserve=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))){port=reserve.getLocalPort();}
            String jvm=Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
            String cp=String.join(File.pathSeparator,Arrays.stream(System.getProperty("java.class.path").split(java.util.regex.Pattern.quote(File.pathSeparator)))
                    .map(p->Path.of(p).toAbsolutePath().normalize().toString()).toList());
            Files.writeString(temp.resolve("calcite.properties"),"deep-sleep=true\ndeep-sleep-after-seconds="+AFTER+"\n");
            holder=new ProcessBuilder(jvm,"-ea","-Xmx380m","-XX:ActiveProcessorCount=2","-cp",cp,"calcite.ServerMain","--play-supervised",
                    "--world",world.toString(),"--assets",assets.toString(),"--host","127.0.0.1","--port",Integer.toString(port))
                    .directory(temp.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
            long first=pid(holder);await(holder,log,"Online server listening on",1);
            long closedAt;
            try(var held=status(port)){
                Thread.sleep(TimeUnit.SECONDS.toMillis(AFTER+1));
                check(holder.children().anyMatch(c->c.pid()==first)&&count(log,going)==0,"status connection failed to prevent actual sleep cut");
                closedAt=System.nanoTime();finishStatus(held);
            }
            await(holder,log,going,1);
            long afterStatus=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-closedAt);
            check(afterStatus<TimeUnit.SECONDS.toMillis(AFTER-1),"status reset native clock, wait="+afterStatus+"ms");
            await(holder,log,parked,1);
            long firstAge;try(var save=SavedWorldStart.open(world)){firstAge=save.metadata().time();check(firstAge>0,"first actual world did not save");}
            var console=holder.getOutputStream();send(console,"pregen center ");
            long second=pid(holder);check(second!=first,"waking reused child");await(holder,log,"Online server listening on",2);
            // The raw inherited console has a real partial command. It must not
            // be consumed in one generation and finished/discarded in another.
            try(var request=status(port)){finishStatus(request);}
            Thread.sleep(TimeUnit.SECONDS.toMillis(AFTER+1));
            check(holder.children().anyMatch(c->c.pid()==second)&&count(log,going)==1,"partial console line was lost at idle cut");
            send(console,"8 8\npregen radius 512\npregen start\npregen pause\n");
            await(holder,log,"Pregenerating ",1);await(holder,log,"Paused pregen in ",1);
            Path descriptor=world.resolve("data/calcite/pregen.dat");
            var payload=OnlineStockPregenTaskTest.read(descriptor);
            var rows=((NbtCodec.ListTag)payload.children().get("tasks")).elements();check(rows.size()==1,"actual PREGEN descriptor missing");
            check(((NbtCodec.CompoundTag)rows.getFirst()).children().get("paused").equals(new NbtCodec.ByteTag((byte)1)),"descriptor not physically paused");
            Thread.sleep(TimeUnit.SECONDS.toMillis(AFTER+1));
            check(holder.children().anyMatch(c->c.pid()==second)&&count(log,going)==1,"paused real PREGEN failed to keep world awake: "+Files.readString(log));
            send(console,"pregen cancel\n");await(holder,log,"Cancelled pregen in ",1);
            long canceled=System.nanoTime();await(holder,log,going,2);
            long afterCancel=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-canceled);
            check(afterCancel>=TimeUnit.SECONDS.toMillis(AFTER-1),"PREGEN did not restart native empty clock: "+afterCancel+"ms");
            await(holder,log,parked,2);
            try(var save=SavedWorldStart.open(world)){check(save.metadata().time()>firstAge,"second world not durably saved");}
            check(((NbtCodec.ListTag)OnlineStockPregenTaskTest.read(descriptor).children().get("tasks")).elements().isEmpty(),"canceled descriptor resurrected");
            send(console,"stop\n");check(holder.waitFor(60,TimeUnit.SECONDS)&&holder.exitValue()==0,"parked stop failed "+Files.readString(log));
            System.out.println("ok: live status held cut but no clock reset ("+afterStatus+"ms to sleep on close), partial raw command preserved, paused physical PREGEN prevents sleep, cancel resets clock ("+afterCancel+"ms), two actual cold durable saves and clean stop");
        }finally{
            if(holder!=null&&holder.isAlive()){holder.destroy();holder.waitFor(45,TimeUnit.SECONDS);}
            try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
        }
    }
}
