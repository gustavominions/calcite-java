package calcite;

import calcite.world.*;
import calcite.wire.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.lang.management.ManagementFactory;

public final class LocalNetworkSleepSupervisorTest {
    private static final TcpFrameCodec FRAMES=TcpFrameCodec.uncompressed();
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static long parked(Path log)throws IOException{return Files.exists(log)?Files.readAllLines(log).stream().filter(s->s.contains("Local server asleep; local gate listening.")).count():0;}
    private static void await(Process holder,Path log,java.util.function.BooleanSupplier done)throws Exception{
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(100);
        while(!done.getAsBoolean()){
            if(!holder.isAlive()||System.nanoTime()>end)throw new AssertionError("holder failed/timed out "+Files.readString(log));
            Thread.sleep(25);
        }
    }
    private static Socket connect(int port)throws Exception{
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(30);
        for(;;)try{var s=new Socket("127.0.0.1",port);s.setSoTimeout(60000);return s;}
        catch(IOException waiting){if(System.nanoTime()>end)throw waiting;Thread.sleep(25);}
    }
    private static String status(int port)throws Exception{
        try(var s=connect(port)){
            FRAMES.write(s.getOutputStream(),new MinecraftProtocol.Handshake(779,"localhost",port,MinecraftProtocol.Intent.STATUS).encode());
            FRAMES.write(s.getOutputStream(),new PacketWriter().varInt(0).toByteArray());s.getOutputStream().flush();
            var response=new PacketReader(FRAMES.read(s.getInputStream()));
            check(response.varInt()==0,"status opcode");String json=response.string(32767);response.finish();
            long token=0x1020304050607080L;FRAMES.write(s.getOutputStream(),new PacketWriter().varInt(1).i64(token).toByteArray());s.getOutputStream().flush();
            var pong=new PacketReader(FRAMES.read(s.getInputStream()));check(pong.varInt()==1&&pong.i64()==token,"status pong");pong.finish();
            return json;
        }
    }
    private static void wrongChildProof()throws Exception{
        // An unrelated/wrong generation local process cannot receive the
        // original Minecraft handshake because the mutual gate proof fails.
        try(var listener=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"));
            var worker=java.util.concurrent.Executors.newSingleThreadExecutor()){
            var call=worker.submit(()->{
                try(var server=listener.accept()){
                    try{LocalDeepSleepGate.authenticateChild(server,"expected-child");throw new AssertionError("wrong gate proof accepted");}
                    catch(IOException expected){check(expected.getMessage().contains("proof"),expected.toString());}
                }return null;
            });
            try(var client=new Socket("127.0.0.1",listener.getLocalPort())){
                client.setSoTimeout(5000);
                try{LocalDeepSleepGate.authenticateClient(client,"other-generation");throw new AssertionError("untrusted local child accepted");}
                catch(IOException expected){}
            }
            call.get(8,TimeUnit.SECONDS);
        }
    }
    private static void propertySettings(){
        var base=new String[]{"--world","fixture-world","--assets","fixture-assets"};
        var empty=calcite.config.OrderedProperties.parse("");
        java.util.function.BiFunction<String,String[],String[]> parse=(raw,argv)->OnlineServer.deepSleepArgs(argv,
                calcite.config.OrderedProperties.parse(raw),empty,true);
        check(Arrays.equals(parse.apply("",base),base),"native default off");
        for(var entry:Map.of("deep-sleep=TrUe",60,"deep-sleep=true\ndeep-sleep-after-seconds=-99",1,
                "deep-sleep=true\ndeep-sleep-after-seconds=+7",7,"deep-sleep=true\ndeep-sleep-after-seconds=invalid",60).entrySet()){
            var actual=parse.apply(entry.getKey(),base);
            check(actual.length==base.length+3&&actual[base.length].equals("--local-idle-seconds")
                    &&actual[base.length+1].equals(entry.getValue().toString())&&actual[base.length+2].equals("--local-network-sleep"),"native seconds setting");
        }
        for(var key:List.of("crash-guard=false","crash-keep-players=false","record-inputs=true","velocity-forwarding=true"))
            check(Arrays.equals(parse.apply("deep-sleep=true\n"+key,base),base),"native incompatible gate "+key);
        var enabled=calcite.config.OrderedProperties.parse("deep-sleep=true");
        for(var key:List.of("enable-rcon","enable-query","management-server-enabled"))
            check(Arrays.equals(OnlineServer.deepSleepArgs(base,enabled,calcite.config.OrderedProperties.parse(key+"=true"),true),base),"native listener gate "+key);
        check(Arrays.equals(OnlineServer.deepSleepArgs(base,enabled,empty,false),base),"unsupported platform remains awake");
        for(var pair:List.of(new String[]{"--host","0.0.0.0"},new String[]{"--host","::1"},new String[]{"--port","0"},
                new String[]{"--trusted-plugin","x=fixture.jar"},new String[]{"--chat-keys","fixture-chat"},new String[]{"--record-replay","fixture-record"},
                new String[]{"--create-seed","1"},new String[]{"--local-idle-seconds","2"})){
            var argv=Arrays.copyOf(base,base.length+2);System.arraycopy(pair,0,argv,base.length,2);
            check(Arrays.equals(parse.apply("deep-sleep=true",argv),argv),"preserved explicit/local gate "+pair[0]);
        }
    }
    public static void main(String[] args)throws Exception{
        wrongChildProof();
        boolean properties=args.length==1&&args[0].equals("properties");
        if(properties)propertySettings();
        Path assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS"))).toAbsolutePath();
        Path tmp=Files.createTempDirectory("local-network-sleep"),world=tmp.resolve("world"),log=tmp.resolve("server.log");Process holder=null;
        try{
            StockWorldInitializer.createFlat(world,assets,123);
            int port;try(var reserve=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))){port=reserve.getLocalPort();}
            var cmd=new ArrayList<String>();cmd.add(Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").toLowerCase(Locale.ROOT).startsWith("windows")?"java.exe":"java").toString());
            cmd.addAll(ManagementFactory.getRuntimeMXBean().getInputArguments());
            // Make the test independent of any ambient server.properties.
            String cp=Arrays.stream(System.getProperty("java.class.path").split(java.util.regex.Pattern.quote(File.pathSeparator)))
                    .map(s->Path.of(s).toAbsolutePath().toString()).reduce((a,b)->a+File.pathSeparator+b).orElseThrow();
            Collections.addAll(cmd,"-cp",cp,"calcite.ServerMain","--play-supervised","--world",world.toString(),"--assets",assets.toString(),
                    "--host","127.0.0.1","--port",Integer.toString(port));
            if(properties)Files.writeString(tmp.resolve("calcite.properties"),"deep-sleep=TrUe\ndeep-sleep-after-seconds=2\n");
            else Collections.addAll(cmd,"--local-idle-seconds","2","--local-network-sleep");
            holder=new ProcessBuilder(cmd).directory(tmp.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
            Process proc=holder;
            await(proc,log,()->proc.children().findFirst().isPresent());
            long first=proc.children().findFirst().orElseThrow().pid();
            String awake=status(port);check(awake.contains("\"protocol\":779"),"real ready status");
            await(proc,log,()->{try{return parked(log)==1;}catch(IOException e){return false;}});
            check(!ProcessHandle.of(first).map(ProcessHandle::isAlive).orElse(false),"old JVM really exited");
            long before;try(var opened=SavedWorldStart.open(world)){before=opened.metadata().time();check(before>0,"cold durable save");}
            // Parked gate retains the actual port and replies without waking world.
            try(var wrong=new ServerSocket(port,1,InetAddress.getByName("127.0.0.1"))){throw new AssertionError("gate released its port");}
            catch(BindException expected){}
            check(status(port).equals(awake),"parked status exactly equals the actual stock empty roster");
            try(var invalid=connect(port)){
                FRAMES.write(invalid.getOutputStream(),new MinecraftProtocol.Handshake(778,"localhost",port,MinecraftProtocol.Intent.LOGIN).encode());
                invalid.getOutputStream().flush();check(invalid.getInputStream().read()==-1,"invalid login does not wake");
            }
            check(proc.children().findFirst().isEmpty(),"status and incompatible login leave child parked");
            // One real client waits across the child launch, then receives the real
            // child's usual online-mode challenge, not a gate-generated login.
            try(var client=connect(port)){
                FRAMES.write(client.getOutputStream(),new MinecraftProtocol.Handshake(779,"localhost",port,MinecraftProtocol.Intent.LOGIN).encode());
                FRAMES.write(client.getOutputStream(),LoginPackets.writeHello(new LoginPackets.Hello("SleepFixture",new UUID(1743,19))));
                client.getOutputStream().flush();
                var key=LoginPackets.readServerKey(FRAMES.read(client.getInputStream()));
                check(key.shouldAuthenticate()&&key.publicKey().length>0,"usual online verifier challenge");
                await(proc,log,()->proc.children().anyMatch(child->child.pid()!=first));
                long second=proc.children().findFirst().orElseThrow().pid();
                Thread.sleep(2600);
                check(proc.children().anyMatch(child->child.pid()==second),"pending verified login prevents idle");
                // No real player credential or remote authentication is sent.
            }
            await(proc,log,()->{try{return parked(log)==2;}catch(IOException e){return false;}});
            try(var opened=SavedWorldStart.open(world)){check(opened.metadata().time()>before,"second real child cold saved age");}
            check(status(port).equals(awake)&&proc.children().findFirst().isEmpty(),"second parked status without wake");
            // Native D2663 considers a transferred client joining even when
            // the server disables transfers. Preserve the ordinary refusal:
            // the gate must not accept credentials or enable transfer admission.
            try(var transfer=connect(port)){
                FRAMES.write(transfer.getOutputStream(),new MinecraftProtocol.Handshake(779,"localhost",port,MinecraftProtocol.Intent.TRANSFER).encode());
                transfer.getOutputStream().flush();
                byte[] refusal=FRAMES.read(transfer.getInputStream());
                check(Arrays.equals(refusal,LoginPackets.writeTranslatedDisconnect("multiplayer.disconnect.transfers_disabled")),"wrong real child transfer policy");
            }
            await(proc,log,()->{try{return parked(log)==3;}catch(IOException e){return false;}});
            check(proc.children().findFirst().isEmpty()&&status(port).equals(awake),"third generation did not park");
            // An old ping or a bare TCP health check must not wake the world.
            try(var legacy=connect(port)){legacy.getOutputStream().write(0xfe);legacy.getOutputStream().flush();}
            try(var bare=connect(port)){}
            check(proc.children().findFirst().isEmpty(),"old ping/health probe woke the world");
            // Send only the start of an existing local read-only command. The
            // holder must wake without consuming it, then the ordinary child
            // console must see the complete line when the remainder arrives.
            var console=proc.getOutputStream();
            console.write("update ch".getBytes(java.nio.charset.StandardCharsets.US_ASCII));console.flush();
            await(proc,log,()->proc.children().findFirst().isPresent());
            console.write("annel\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII));console.flush();
            await(proc,log,()->{try{return Files.readString(log).contains("Local release channel:");}catch(IOException e){return false;}});
            await(proc,log,()->{try{return parked(log)==4;}catch(IOException e){return false;}});
            check(Files.readString(log).lines().filter(s->s.startsWith("Local release channel:")).count()==1,"console command consumed or repeated");
            check(status(port).equals(awake)&&proc.children().findFirst().isEmpty(),"fourth parked status differs");
            console.write("stop\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII));console.flush();
            check(proc.waitFor(60,TimeUnit.SECONDS)&&proc.exitValue()==0,"parked console stop "+Files.readString(log));
            try(var freed=new ServerSocket(port,1,InetAddress.getByName("127.0.0.1"))){check(freed.isBound(),"port released on stop");}
            System.out.println("actual held network sleep: persistent loopback status, incompatible/legacy/health probes do not wake, retained valid login challenge and actual transfer refusal, pending login prevents sleep, split console command delivered exactly once through fourth generation, clean stop");
        }finally{
            if(holder!=null&&holder.isAlive()){holder.destroy();holder.waitFor(40,TimeUnit.SECONDS);}
            try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
        }
    }
}
